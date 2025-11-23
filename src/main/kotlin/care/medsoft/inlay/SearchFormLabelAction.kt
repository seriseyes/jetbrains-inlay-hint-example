package care.medsoft.inlay

import com.intellij.lang.javascript.psi.JSCallExpression
import com.intellij.lang.javascript.psi.JSLiteralExpression
import com.intellij.lang.javascript.psi.JSReferenceExpression
import com.intellij.lang.javascript.psi.JSVariable
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.ui.Messages
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiRecursiveElementVisitor
import com.intellij.psi.util.PsiTreeUtil

class SearchFormLabelAction : AnAction("Medsoft Find Label") {
    private val log = Logger.getInstance("MedsoftAction")

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val file = e.getData(CommonDataKeys.PSI_FILE) ?: return

        val searchText = Messages.showInputDialog(
            project,
            "Form-н монгол гарчгийг оруулах:",
            "Монгол Label Хайх",
            null
        ) ?: return

        val matches = findLabelUsages(file, searchText)
        if (matches.isEmpty()) {
            Messages.showInfoMessage(project, "Хайсан утгаар олдсонгүй", "Монгол Label Хайх")
            return
        }

        val match = matches.first()

        editor.caretModel.moveToOffset(match.startOffset)
        editor.scrollingModel.scrollToCaret(ScrollType.CENTER)

        val colors = EditorColorsManager.getInstance().globalScheme
            .getAttributes(EditorColors.SEARCH_RESULT_ATTRIBUTES)
        val markup = editor.markupModel
        markup.addRangeHighlighter(
            match.startOffset,
            match.endOffset,
            HighlighterLayer.SELECTION - 1,
            colors,
            HighlighterTargetArea.EXACT_RANGE
        )
    }


    private fun findLabelUsages(
        file: PsiFile,
        searchText: String
    ): List<LabelMatch> {
        val result = mutableListOf<LabelMatch>()

        val bindings = findUseFormBindings(file)
        if (bindings.isEmpty()) return result

        val bindingByVar = bindings.associateBy { it.varName }

        file.accept(object : PsiRecursiveElementVisitor() {
            override fun visitElement(element: PsiElement) {
                super.visitElement(element)

                val ref = element as? JSReferenceExpression ?: return
                val path = qualifiedNameParts(ref)
                if (path.size < 4) return
                if (path[1] != "questions" || path[3] != "label") return

                val varName = path[0]
                val fieldId = path[2]

                val binding = bindingByVar[varName] ?: return
                val formId = binding.formId

                // cache-only; may return null if not loaded yet
                val form = ApiStore.getField(file, formId, fieldId)
                if (form.label == "Утга байхгүй" && form.options == "Утга байхгүй") return

                if (form.label.contains(searchText, ignoreCase = true) || form.options.contains(searchText, ignoreCase = true)) {
                    result += LabelMatch(ref.textRange.startOffset, ref.textRange.endOffset)
                }
            }
        })
        return result
    }


    private fun qualifiedNameParts(ref: JSReferenceExpression): List<String> {
        val names = mutableListOf<String>()
        var current: JSReferenceExpression? = ref

        while (current != null) {
            current.referenceName?.let { names.add(it) }
            current = current.qualifier as? JSReferenceExpression
        }

        names.reverse()
        return names
    }

    private data class FormBinding(
        val varName: String,
        val formId: String
    )

    private fun findUseFormBindings(file: PsiFile): List<FormBinding> {
        val result = mutableListOf<FormBinding>()

        file.accept(object : PsiRecursiveElementVisitor() {
            override fun visitElement(element: PsiElement) {
                super.visitElement(element)

                val call = element as? JSCallExpression ?: return
                val calleeText = call.methodExpression?.text ?: return
                if (calleeText != "useForm") return

                val args = call.arguments
                if (args.isEmpty()) return

                val firstArg = args[0] as? JSLiteralExpression ?: return
                val formId = firstArg.stringValue ?: return

                // Find nearest JSVariable up the tree: `const form = useForm(...)`
                val varDecl = PsiTreeUtil.getParentOfType(call, JSVariable::class.java)
                    ?: run {
                        log.info("No JSVariable parent for useForm call: ${call.text}")
                        return
                    }

                val varName = varDecl.name
                    ?: run {
                        log.info("JSVariable has no name for useForm call: ${call.text}")
                        return
                    }

                log.info("Binding useForm: varName=$varName formId=$formId")

                result += FormBinding(varName, formId)
            }
        })

        return result
    }
}


// simple container
data class LabelMatch(val startOffset: Int, val endOffset: Int)