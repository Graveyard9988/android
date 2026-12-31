package desu.inugram.helpers.ai

import desu.inugram.InuConfig
import desu.inugram.helpers.Http
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import java.net.URLEncoder
import java.io.IOException

object AiModelsHelper {

    internal class InsecureEndpointException(url: String) :
        IOException("plain HTTP is not allowed: ${AiComposeHelper.host(url)}")

    @JvmStatic
    fun fetchGeminiModels(apiKey: String, callback: (Result<List<String>>) -> Unit) =
        geminiModels(apiKey, false, callback)

    private fun geminiModels(apiKey: String, voice: Boolean, callback: (Result<List<String>>) -> Unit) {
        AiProtocol.worker.execute {
            val result = runCatching {
                val headers = mapOf("x-goog-api-key" to apiKey.trim())
                val names = sortedSetOf<String>()
                val seen = mutableSetOf<String>()
                var token = ""
                do {
                    val page = if (token.isEmpty()) "" else "&pageToken=" + URLEncoder.encode(token, "UTF-8")
                    val url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200$page"
                    val (code, resp) = Http.request(url, headers = headers, connectTimeout = 15_000, readTimeout = 15_000)
                    if (code !in 200..299) throw IOException("Gemini models API error ($code)")
                    val data = JSONObject(resp)
                    val models = data.getJSONArray("models")
                    for (i in 0 until models.length()) {
                        val m = models.optJSONObject(i) ?: continue
                        val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                        if ((0 until methods.length()).none { methods.optString(it) == "generateContent" }) continue
                        val id = (m.opt("name") as? String)?.removePrefix("models/") ?: continue
                        if (id.isNotBlank() && AiModelCatalog.supports(InuConfig.TRANSCRIBE_PROVIDER_GEMINI, voice, id, m)) names.add(id)
                    }
                    token = data.opt("nextPageToken") as? String ?: ""
                    if (token.isNotEmpty() && (!seen.add(token) || seen.size >= 20)) {
                        throw IOException("Invalid Gemini pagination")
                    }
                } while (token.isNotEmpty())
                names.toList()
            }
            AndroidUtilities.runOnUIThread { callback(result) }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun fetchOpenAiCompatModels(baseUrl: String, apiKey: String, filterSubstring: String? = null, callback: (Result<List<String>>) -> Unit) =
        compatibleModels(baseUrl, apiKey, filterSubstring, null, false, callback)

    private fun compatibleModels(baseUrl: String, apiKey: String, filterSubstring: String?, kind: Int?,
                                 voice: Boolean, callback: (Result<List<String>>) -> Unit) {
        AiProtocol.worker.execute {
            val result = runCatching {
                val normalized = baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions")
                val url = if (normalized.endsWith("/models")) normalized else "$normalized/models"
                requireSecureEndpoint(url)
                val (code, resp) = Http.request(url, headers = bearer(apiKey), connectTimeout = 15_000, readTimeout = 15_000)
                if (code !in 200..299) {
                    val msg = try { JSONObject(resp).getJSONObject("error").optString("message", resp) } catch (_: Exception) { resp }
                    throw IOException("Models API error ($code): ${msg.take(300)}")
                }
                val root = JSONObject(resp)
                val data = root.optJSONArray("data") ?: root.optJSONArray("models")
                    ?: throw IOException("Missing model list")
                (0 until data.length()).mapNotNull { i ->
                    val item = data.optJSONObject(i)
                    val id = item?.opt("id") as? String ?: item?.opt("name") as? String ?: data.opt(i) as? String
                    id?.trim()?.removePrefix("models/")?.takeIf { it.isNotBlank() && (kind == null || AiModelCatalog.supports(kind, voice, it, item)) }
                }.distinct()
                    .filter { filterSubstring == null || it.contains(filterSubstring, ignoreCase = true) }
                    .sorted()
            }
            AndroidUtilities.runOnUIThread {
                if (result.isFailure) FileLog.e("AiModelsHelper fetch error", result.exceptionOrNull())
                callback(result)
            }
        }
    }

    @JvmStatic
    fun fetchProviderModels(p: AiProviderStore.Provider, voice: Boolean, callback: (Result<List<String>>) -> Unit) {
        when (p.kind) {
            InuConfig.TRANSCRIBE_PROVIDER_GEMINI -> geminiModels(p.key, voice, callback)
            InuConfig.TRANSCRIBE_PROVIDER_CF -> cloudflareModels(p, callback)
            else -> compatibleModels(AiProviderStore.baseUrl(p), p.key, null, p.kind, voice, callback)
        }
    }

    private fun cloudflareModels(p: AiProviderStore.Provider, callback: (Result<List<String>>) -> Unit) {
        AiProtocol.worker.execute {
            val result = runCatching {
                val account = p.accountId.trim()
                require(account.length == 32 && account.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) { "Invalid Cloudflare account ID" }
                val url = "https://api.cloudflare.com/client/v4/accounts/$account/ai/models/search?search=whisper&per_page=100"
                val (code, response) = Http.request(url, headers = bearer(p.key.trim()), connectTimeout = 15_000, readTimeout = 15_000)
                if (code !in 200..299) throw IOException("Cloudflare models API error ($code)")
                val data = JSONObject(response).getJSONArray("result")
                val supported = setOf("@cf/openai/whisper", "@cf/openai/whisper-tiny-en", "@cf/openai/whisper-large-v3-turbo")
                (0 until data.length()).mapNotNull { i ->
                    data.optJSONObject(i)?.optString("name")?.takeIf { it in supported }
                }.distinct().sorted()
            }
            AndroidUtilities.runOnUIThread { callback(result) }
        }
    }

    // entiny: probes common API roots and returns the first one whose /models answers like an OpenAI-compatible server
    @JvmStatic
    fun detectEndpoint(rawUrl: String, apiKey: String, callback: (Result<String>) -> Unit) {
        AiProtocol.worker.execute {
            val result = runCatching {
                var root = rawUrl.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/models").trimEnd('/')
                if (root.isEmpty()) throw IOException("empty url")
                if (!root.contains("://")) root = "https://$root"
                val found = linkedSetOf(root, "$root/v1", "$root/openai/v1", "$root/api/v1").firstOrNull { probeModels(it, apiKey) }
                found ?: throw IOException("no endpoint answered")
            }
            AndroidUtilities.runOnUIThread { callback(result) }
        }
    }

    private fun probeModels(base: String, apiKey: String): Boolean {
        val url = "$base/models"
        requireSecureEndpoint(url)
        return runCatching {
            val (code, resp) = Http.request(url, headers = bearer(apiKey), connectTimeout = 8_000, readTimeout = 8_000)
            code in 200..299 && JSONObject(resp).let { it.optJSONArray("data") != null || it.optJSONArray("models") != null }
        }.getOrDefault(false)
    }

    private fun requireSecureEndpoint(url: String) {
        if (!AiComposeHelper.isEndpointSecure(url)) throw InsecureEndpointException(url)
    }

    private fun bearer(apiKey: String): Map<String, String> =
        if (apiKey.isNotBlank()) mapOf("Authorization" to "Bearer $apiKey") else emptyMap()
}
