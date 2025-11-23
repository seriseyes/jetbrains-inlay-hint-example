package care.medsoft.inlay

import com.intellij.codeInsight.hints.*
import com.intellij.lang.Language
import com.intellij.lang.javascript.JavascriptLanguage
import com.intellij.lang.javascript.psi.*
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiRecursiveElementVisitor
import com.intellij.psi.util.PsiTreeUtil
import javax.swing.JComponent
import javax.swing.JPanel

@Suppress("UnstableApiUsage")
class OptionsInlayHintsProvider : InlayHintsProvider<NoSettings> {
    private val log = Logger.getInstance("MedsoftOptionsInlay")

    override val key = SettingsKey<NoSettings>("medsoft.form.options.inlay")
    override val name = "medsoft useForm options inlay"
    override val previewText = """
        const form = useForm<?>("?");
        form.questions.example.options
        """.trimIndent()

    override fun createSettings() = NoSettings()

    override fun createConfigurable(settings: NoSettings): ImmediateConfigurable =
        object : ImmediateConfigurable {
            override fun createComponent(listener: ChangeListener): JComponent = JPanel()
        }

    override fun isLanguageSupported(language: Language) =
        language.isKindOf(JavascriptLanguage.INSTANCE)

    override fun getCollectorFor(
        file: PsiFile,
        editor: Editor,
        settings: NoSettings,
        sink: InlayHintsSink
    ): InlayHintsCollector? {
        if (file !is JSFile) return null

        val bindings = findUseFormBindings(file)
        if (bindings.isEmpty()) return null

        val bindingByVar = bindings.associateBy { it.varName }

        return object : FactoryInlayHintsCollector(editor) {
            override fun collect(element: PsiElement, editor: Editor, sink: InlayHintsSink): Boolean {
                log.info("WTF")
                val ref = element as? JSReferenceExpression ?: return true
                val path = qualifiedNameParts(ref)
                if (path.size < 4) return true
                if (path[1] != "questions" || path[3] != "options") return true


                val varName = path[0]
                val fieldId = path[2]
                val binding = bindingByVar[varName] ?: return true
                val formId = binding.formId

                // Safe, non-blocking label lookup
                val label = ApiStore.getField(file, formId, fieldId)

                val offset = ref.textRange.endOffset
                val base = factory.text(" ${label.options} ")
                val rounded = factory.roundWithBackground(base)

                sink.addInlineElement(
                    offset,
                    relatesToPrecedingText = true,
                    presentation = rounded,
                    placeAtTheEndOfLine = false
                )
                return true
            }
        }
    }

    private data class FormBinding(val varName: String, val formId: String)

    private fun findUseFormBindings(file: PsiFile): List<FormBinding> {
        val result = mutableListOf<FormBinding>()
        file.accept(object : PsiRecursiveElementVisitor() {
            override fun visitElement(element: PsiElement) {
                super.visitElement(element)
                val call = element as? JSCallExpression ?: return
                val calleeText = call.methodExpression?.text ?: return
                if (calleeText != "useForm") return

                val firstArg = call.arguments.firstOrNull() as? JSLiteralExpression ?: return
                val formId = firstArg.stringValue ?: return

                val varDecl = PsiTreeUtil.getParentOfType(call, JSVariable::class.java) ?: return
                val varName = varDecl.name ?: return

                result += FormBinding(varName, formId)
            }
        })
        return result
    }

    private fun qualifiedNameParts(ref: JSReferenceExpression): List<String> {
        val parts = mutableListOf<String>()
        var current: JSReferenceExpression? = ref
        while (current != null) {
            current.referenceName?.let(parts::add)
            current = current.qualifier as? JSReferenceExpression
        }
        return parts.asReversed()
    }
}
