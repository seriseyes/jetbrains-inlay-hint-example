package care.medsoft.inlay

import com.google.gson.JsonParser
import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.codeInsight.daemon.impl.InlayHintsPassFactoryInternal
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.psi.PsiFile
import com.intellij.psi.SmartPointerManager
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.io.HttpRequests
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

object ApiStore {

    private val log = Logger.getInstance("MedsoftFormLabels.ApiLabelStore")
    private const val BASE_URL = "http://localhost:9191/api/admin/settings/form/name"

    private val cache = ConcurrentHashMap<String, Map<String, FormItem>>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * Non-blocking for inlay collector.
     * - If label present in cache -> return it.
     * - If not, schedule background fetch and return null.
     */
    fun getField(
        file: PsiFile,
        formName: String,
        fieldId: String,
        tenant: String = "localhost",
        language: String = "mn",
    ): FormItem {
        val project = file.project
        val cacheKey = formName

        val cached = cache[cacheKey]
        if (cached != null) {
            // already loaded from API
            return cached[fieldId] ?: FormItem("Утга байхгүй", "Утга байхгүй")
        }

        // schedule background fetch once per key
        if (inFlight.add(cacheKey)) {
            val filePtr = SmartPointerManager.createPointer(file)

            AppExecutorUtil.getAppExecutorService().submit {
                try {
                    log.info("Fetching labels for '$formName' from $BASE_URL")
                    val labels = fetchFormQuestionsBlocking(formName, tenant, language)
                    if (labels != null) {
                        cache[cacheKey] = labels
                        log.info("Loaded ${labels.size} labels for $cacheKey")

                        ApplicationManager.getApplication().invokeLater {
                            val resolvedFile = filePtr.element
                            if (resolvedFile != null && resolvedFile.isValid) {
                                // restart daemon and force hints refresh
                                DaemonCodeAnalyzer.getInstance(project).restart()
                                InlayHintsPassFactoryInternal.forceHintsUpdateOnNextPass()
                                log.info("Restarted daemon and forced hints update for $cacheKey")
                            }
                        }
                    } else {
                        log.warn("No labels returned for $cacheKey")
                    }
                } catch (e: Exception) {
                    log.warn("Error fetching labels for $cacheKey", e)
                } finally {
                    inFlight.remove(cacheKey)
                }
            }
        }

        return FormItem("...loading", "...loading")
    }

    /**
     * Blocking HTTP. Must only be called from background thread.
     */
    private fun fetchFormQuestionsBlocking(
        formName: String,
        tenant: String,
        language: String
    ): Map<String, FormItem>? {
        return try {
            val encoded = URLEncoder.encode(formName, StandardCharsets.UTF_8)
            val url = "$BASE_URL?name=$encoded"

            val json = HttpRequests
                .request(url)
                .tuner { conn ->
                    conn.addRequestProperty("X-Tenant", tenant)
                    conn.addRequestProperty("Language", language)
                }
                .readString(null)

            val root = JsonParser.parseString(json).asJsonObject
            val state = root["state"]?.asString
            if (state != "SUCCESS") {
                log.warn("Form API returned state=$state for '$formName'")
                return null
            }

            val questions = root["data"].asJsonObject["questions"].asJsonObject
            val result = mutableMapOf<String, FormItem>()
            for ((key, value) in questions.entrySet()) {
                val label = value.asJsonObject["label"]?.asString ?: continue
                val options = value.asJsonObject["options"]?.asJsonArray
                val joined = options?.joinToString(", ") { it.asJsonObject["value"].asString }

                result[key] = FormItem(label, joined ?: "Утга байхгүй")
            }
            result
        } catch (e: Exception) {
            log.warn("HTTP failed for '$formName'", e)
            null
        }
    }
}

data class FormItem(val label: String, val options: String)