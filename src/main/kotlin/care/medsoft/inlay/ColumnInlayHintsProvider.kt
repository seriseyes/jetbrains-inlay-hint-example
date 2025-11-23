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
class ColumnsInlayHintsProvider : InlayHintsProvider<NoSettings> {

    private val log = Logger.getInstance("MedsoftColumnsInlay")

    override val key = SettingsKey<NoSettings>("medsoft.columns.inlay")
    override val name = "medsoft useColumns inlay"
    override val previewText = """const columns = useColumns<?>("?");"""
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

        val bindings = findUseColumnsBindings(file)
        if (bindings.isEmpty()) return null
        val bindingByVar = bindings.associateBy { it.varName }

        return object : FactoryInlayHintsCollector(editor) {
            override fun collect(element: PsiElement, editor: Editor, sink: InlayHintsSink): Boolean {
                val ref = element as? JSReferenceExpression ?: return true
                val path = qualifiedNameParts(ref)
                // expect: columns?.field or columns.field
                if (path.isEmpty()) return true

                val varName = path.first()
                if (!bindingByVar.containsKey(varName)) return true
                if (path.size < 2) return true // columns.name

                val field = path[1]
                val binding = bindingByVar[varName] ?: return true
                val entity = binding.entityName

                val label = ApiColumnsStore.getColumnLabel(file, entity, field)

                val offset = ref.textRange.endOffset
                val base = factory.text(" $label ")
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

    private data class ColumnsBinding(val varName: String, val entityName: String)

    private fun findUseColumnsBindings(file: PsiFile): List<ColumnsBinding> {
        val result = mutableListOf<ColumnsBinding>()
        file.accept(object : PsiRecursiveElementVisitor() {
            override fun visitElement(element: PsiElement) {
                super.visitElement(element)

                val call = element as? JSCallExpression ?: return
                val calleeText = call.methodExpression?.text ?: return
                if (calleeText != "useColumns") return

                val firstArg = call.arguments.firstOrNull() as? JSLiteralExpression ?: return
                val entityName = firstArg.stringValue ?: return

                val varDecl = PsiTreeUtil.getParentOfType(call, JSVariable::class.java) ?: return
                val varName = varDecl.name ?: return

                result += ColumnsBinding(varName, entityName)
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
