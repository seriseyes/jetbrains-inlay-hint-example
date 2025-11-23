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

object ApiColumnsStore {

    private val log = Logger.getInstance("MedsoftColumnLabels.ApiColumnsStore")
    private const val BASE_URL = "http://localhost:9191/api/admin/settings/form/column/name"

    // cacheKey = "tenant|lang|formName"
    private val cache = ConcurrentHashMap<String, Map<String, String>>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * Non-blocking for inlay collector.
     * - If label present in cache -> return it.
     * - If not, schedule background fetch and return null.
     */
    fun getColumnLabel(
        file: PsiFile,
        formName: String,
        fieldId: String,
        tenant: String = "localhost",
        language: String = "mn"
    ): String {
        val project = file.project
        val cacheKey = formName

        val cached = cache[cacheKey]
        if (cached != null) {
            // already loaded from API
            return cached[fieldId] ?: "Утга байхгүй"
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

        return "...loading"
    }

    /**
     * Blocking HTTP. Must only be called from background thread.
     */
    private fun fetchFormQuestionsBlocking(
        formName: String,
        tenant: String,
        language: String
    ): Map<String, String>? {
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

            val data = root["data"].asJsonObject
            val map = mutableMapOf<String, String>()
            for ((key, value) in data.entrySet()) {
                map[key] = value.asString
            }
            map
        } catch (e: Exception) {
            log.warn("HTTP failed for '$formName'", e)
            null
        }
    }
}
