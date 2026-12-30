package desu.inugram.helpers.translate.engine

import android.util.Log
import desu.inugram.InuConfig
import desu.inugram.helpers.ai.AiComposeHelper
import desu.inugram.helpers.ai.AiProtocol
import desu.inugram.helpers.ai.AiProviderStore
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.TranslateAlert2
import java.io.IOException
import java.net.CookieManager
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

interface TranslationProvider {

    val id: Int
    val nameRes: Int
    val supportsBatch: Boolean get() = false
    fun batch(texts: List<String>, toLang: String): List<String> = texts.map { translate(it, toLang) }

    fun displayName(): String = LocaleController.getString(nameRes)

    val pluginKey: String? get() = null

    fun isConfigured(): Boolean = true

    @Throws(Exception::class)
    fun translate(text: String, toLang: String): String

    @Throws(Exception::class)
    fun translate(text: String, toLang: String, context: List<String>): String = translate(text, toLang)
}

class ProviderRateLimitException(message: String, val delayMs: Long = 0) : IOException(message)

class ProviderConfigException(message: String) : IOException(message)

object TranslationProviders {

    const val PROVIDER_TELEGRAM = 0
    const val PROVIDER_GOOGLE = 1
    const val PROVIDER_DEEPL = 2
    const val PROVIDER_LLM = 3
    const val PROVIDER_MICROSOFT = 5
    const val PROVIDER_MYMEMORY = 6
    const val PROVIDER_BING = 9

    const val PROVIDER_LIBRE = 10
    const val PROVIDER_CLOUD = 11
    const val PROVIDER_LOCAL = 12
    const val PROVIDER_PLUGIN = 100

    val all: List<TranslationProvider> = listOf(
        GoogleWebProvider,
        DeepLProvider,
        LlmProvider,
        BingProvider,
        MicrosoftProvider,
        MyMemoryProvider,
        LibreProvider,
        CloudProvider,
        OfflineProvider,
    )

    fun plugins(): List<TranslationProvider> {
        // #if PLUGINS
        return desu.inugram.helpers.plugins.telegram.PluginTranslation.providers
            .filter { it.session.canDispatch() }
            .map { PluginTranslationProvider(it.key, it.name) }
        // #else
        return emptyList()
        // #endif
    }

    fun current(id: Int = InuConfig.TRANSLATE_PROVIDER.value): TranslationProvider? =
        if (id == PROVIDER_PLUGIN) plugins().firstOrNull { it.pluginKey == InuConfig.TRANSLATION_PROVIDER.value }
        else all.firstOrNull { it.id == id }

    fun missingConfiguration(provider: TranslationProvider): String {
        val field = if (provider.id == PROVIDER_LLM || provider.id == PROVIDER_LIBRE) R.string.InuAiEndpointUrl else R.string.InuAiApiKeyHint
        return "${provider.displayName()} • ${LocaleController.getString(field)}: ${LocaleController.getString(R.string.InuAiProviderNotSet)}"
    }

}

private fun encodeURIComponent(s: String): String =
    URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%7E", "~")

// entiny: strips HTML style blocks from Google abuse block error response
private fun errorSnippet(text: String): String {
    val trimmed = text.trim()
    if (trimmed.startsWith("<")) return "blocked by the service (HTML error page)"
    return trimmed.take(200)
}

private const val MAX_RESPONSE_CHARS = 2_000_000

internal fun httpJson(
    url: String,
    method: String = "GET",
    body: String? = null,
    contentType: String? = null,
    headers: Map<String, String> = emptyMap(),
    connectTimeout: Int = 10_000,
    readTimeout: Int = 15_000,
    followRedirects: Boolean = true,
    response: ((HttpURLConnection) -> Unit)? = null,
): String {
    val conn = URL(url).openConnection() as HttpURLConnection
    TranslationQueue.connect(conn)
    try {
        conn.apply {
            if (!followRedirects || headers.keys.any {
                    it.equals("Authorization", true) ||
                        it.equals("x-goog-api-key", true) ||
                        it.equals("Ocp-Apim-Subscription-Key", true)
                }
            ) {
                instanceFollowRedirects = false
            }
            requestMethod = method
            this.connectTimeout = connectTimeout
            this.readTimeout = readTimeout
            doOutput = body != null
            contentType?.let { setRequestProperty("Content-Type", it) }
            for ((k, v) in headers) setRequestProperty(k, v)
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                setFixedLengthStreamingMode(bytes.size)
                outputStream.use { it.write(bytes) }
            }
        }
        val code = conn.responseCode
        response?.invoke(conn)
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { r ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                while (true) {
                    val n = r.read(buf)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                    // entiny: providers are trusted-ish but a runaway body must not eat the heap
                    if (sb.length > MAX_RESPONSE_CHARS) throw IOException("provider response too large")
                }
                sb.toString()
            } ?: ""
        return when {
            code == 429 -> throw ProviderRateLimitException("HTTP 429", retryDelay(conn))
            code in 200..299 -> text
            code in 400..499 -> throw ProviderConfigException("HTTP $code: ${errorSnippet(text)}")
            else -> throw IOException("HTTP $code: ${errorSnippet(text)}")
        }
    } finally {
        TranslationQueue.disconnect(conn)
        conn.disconnect()
    }
}

private fun retryDelay(conn: HttpURLConnection): Long {
    val seconds = conn.getHeaderField("Retry-After")?.toLongOrNull()
    if (seconds != null) return seconds.coerceIn(0, 3600) * 1000
    return (conn.getHeaderFieldDate("Retry-After", 0) - System.currentTimeMillis()).coerceIn(0, 3_600_000)

}

object GoogleWebProvider : TranslationProvider {

    override val id: Int = TranslationProviders.PROVIDER_GOOGLE
    override val nameRes: Int = R.string.InuTranslateProviderGoogle

    private const val TAG = "EntinyTranslate"
    private const val BLOCK_COOLDOWN_MS = 10 * 60 * 1000L
    private const val MAX_FALLBACK_CHARS = 1800
    private const val MAX_APP_CHARS = 3500
    private const val NEW_API_KEY = "AIzaSyDLEeFI5OtFBwYBIoK_jj5m32rZK5CkCXA"
    private const val FAST_CONNECT_TIMEOUT_MS = 5_000
    private const val FAST_READ_TIMEOUT_MS = 7_000

    @Volatile
    private var blockedUntil = 0L

    // entiny: engine runs 8 workers; unthrottled bursts on chat open trip Google's 429 block
    private val gate = java.util.concurrent.Semaphore(2)

    override fun translate(text: String, toLang: String): String {
        if (text.length <= MAX_FALLBACK_CHARS) return translateChunk(text, toLang)
        return buildString(text.length) {
            for ((chunk, separator) in splitForProvider(text, MAX_FALLBACK_CHARS)) {
                append(if (chunk.isBlank()) chunk else translateChunk(chunk, toLang))
                append(separator)
            }
        }
    }

    private fun translateChunk(text: String, toLang: String): String {
        gate.acquire()
        try {
            return translateGated(text, toLang)
        } finally {
            gate.release()
        }
    }

    fun probe(text: String, toLang: String) = translateGated(text, toLang, false)

    private fun translateGated(text: String, toLang: String, allowFallback: Boolean = true): String {
        val tl = normalizeToLang(toLang)
        if (System.currentTimeMillis() < blockedUntil) {
            return translateViaApp(text, tl)
                ?: translateViaDictionary(text, tl)
                ?: try {
                    translateViaGtx(text, tl)
                } catch (e: ProviderRateLimitException) {
                    blockedFallback(text, toLang, allowFallback)
                }
        }
        if (InuConfig.TRANSLATE_NEW_GOOGLE.value) translateViaNew(text, tl)?.let { return it }
        return try {
            translateViaGtx(text, tl)
        } catch (e: ProviderRateLimitException) {
            // entiny: only a real 429 trips the cooldown, plain network errors must not read as "Google blocked"
            blockedUntil = System.currentTimeMillis() + BLOCK_COOLDOWN_MS
            translateViaApp(text, tl)
                ?: translateViaDictionary(text, tl)
                ?: blockedFallback(text, toLang, allowFallback)
        }
    }

    private fun blockedFallback(text: String, toLang: String, allowFallback: Boolean): String {
        if (allowFallback && InuConfig.TRANSLATE_AUTO_FALLBACK.value) {
            for (provider in listOf(BingProvider, MyMemoryProvider)) {
                if (provider.id.toString() in InuConfig.TRANSLATE_FALLBACK_EXCLUDED.value) continue
                try {
                    return provider.translate(text, toLang)
                } catch (e: Exception) {
                    Log.d(TAG, "blocked fallback ${provider.id} failed: ${e.message}")
                }
            }
        }
        throw ProviderRateLimitException(LocaleController.getString(R.string.InuTranslateGoogleBlocked))
    }

    // entiny: ported from exteraless (NagramX) "Use New Google Translate"
    private fun translateViaNew(text: String, tl: String): String? {
        if (text.length > MAX_APP_CHARS) return null
        return try {
            val resp = httpJson(
                "https://translate-pa.googleapis.com/v1/translate?params.client=gtx" +
                    "&query.source_language=auto&query.target_language=" + encodeURIComponent(tl) +
                    "&query.display_language=en-US&data_types=TRANSLATION" +
                    "&key=" + NEW_API_KEY +
                    "&query.text=" + encodeURIComponent(text),
                headers = mapOf("User-Agent" to USER_AGENT),
                connectTimeout = FAST_CONNECT_TIMEOUT_MS,
                readTimeout = FAST_READ_TIMEOUT_MS,
            )
            JSONObject(resp).optString("translation", "").ifBlank { null }
        } catch (e: Exception) {
            Log.d(TAG, "translateViaNew failed: ${e.message}")
            null
        }
    }

    private fun translateViaGtx(text: String, tl: String): String {
        val body = "client=gtx&sl=auto&dt=t" +
            "&tl=" + encodeURIComponent(tl) +
            "&q=" + encodeURIComponent(text)
        val resp = httpJson(
            "https://translate.googleapis.com/translate_a/single",
            method = "POST",
            body = body,
            contentType = "application/x-www-form-urlencoded",
            headers = mapOf("User-Agent" to USER_AGENT),
            connectTimeout = FAST_CONNECT_TIMEOUT_MS,
            readTimeout = FAST_READ_TIMEOUT_MS,
        )
        val sentences = JSONArray(resp).optJSONArray(0) ?: JSONArray()
        val sb = StringBuilder(text.length)
        for (i in 0 until sentences.length()) {
            sb.append(sentences.getJSONArray(i).optString(0, ""))
        }
        if (sb.isEmpty()) throw IOException("Google Translate returned an empty result")
        return sb.toString()
    }

    private fun translateViaApp(text: String, tl: String): String? {
        if (text.length > MAX_APP_CHARS) return null
        return try {
            val resp = httpJson(
                "https://translate.google.com/translate_a/single?dj=1" +
                    "&sl=auto&tl=" + encodeURIComponent(tl) +
                    "&ie=UTF-8&oe=UTF-8&client=at&dt=t&otf=2" +
                    "&q=" + encodeURIComponent(text),
                headers = mapOf("User-Agent" to APP_USER_AGENT),
                connectTimeout = FAST_CONNECT_TIMEOUT_MS,
                readTimeout = FAST_READ_TIMEOUT_MS,
            )
            val sentences = JSONObject(resp).optJSONArray("sentences") ?: JSONArray()
            val sb = StringBuilder(text.length)
            for (i in 0 until sentences.length()) {
                sb.append(sentences.getJSONObject(i).optString("trans", ""))
            }
            sb.toString().ifBlank { null }
        } catch (e: Exception) {
            Log.d(TAG, "translateViaApp failed: ${e.message}")
            null
        }
    }

    private fun translateViaDictionary(text: String, tl: String): String? {
        if (text.length > MAX_FALLBACK_CHARS) return null
        return try {
            val resp = httpJson(
                "https://clients5.google.com/translate_a/t" +
                    "?client=dict-chrome-ex&sl=auto" +
                    "&tl=" + encodeURIComponent(tl) +
                    "&q=" + encodeURIComponent(text),
                headers = mapOf("User-Agent" to USER_AGENT),
                connectTimeout = FAST_CONNECT_TIMEOUT_MS,
                readTimeout = FAST_READ_TIMEOUT_MS,
            )
            val root = JSONArray(resp)
            val sb = StringBuilder(text.length)
            for (i in 0 until root.length()) {
                when (val item = root.opt(i)) {
                    is JSONArray -> sb.append(item.optString(0, ""))
                    is String -> sb.append(item)
                }
            }
            sb.toString().ifBlank { null }
        } catch (e: Exception) {
            Log.d(TAG, "translateViaDictionary failed: ${e.message}")
            null
        }
    }

    private fun normalizeToLang(code: String): String {
        if (code.equals("nb", ignoreCase = true)) return "no"
        val dash = code.indexOf('-')
        if (dash > 0) {
            return code.substring(0, dash).lowercase() + "-" + code.substring(dash + 1).uppercase()
        }
        return code.lowercase()
    }
}

internal fun splitForProvider(text: String, maxChars: Int, utf8: Boolean = false): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    var start = 0
    var marker = EntityKeeper.MARKER_PATTERN.find(text)
    while (start < text.length) {
        var limit = minOf(start + maxChars, text.length)
        if (utf8) {
            var bytes = 0
            limit = start
            while (limit < text.length) {
                val cp = text.codePointAt(limit)
                bytes += when {
                    cp <= 0x7f -> 1
                    cp <= 0x7ff -> 2
                    cp <= 0xffff -> 3
                    else -> 4
                }
                if (bytes > maxChars) break
                limit += Character.charCount(cp)
            }
        }
        if (limit == text.length) break
        val preferredStart = (start + limit) / 2
        var end = text.lastIndexOf('\n', limit).takeIf { it >= preferredStart }
            ?: text.lastIndexOf(' ', limit).takeIf { it > start }
            ?: limit
        while (marker != null && marker.range.last < end) marker = marker.next()
        if (marker != null && marker.range.first in (start + 1) until end) {
            end = marker.range.first
        }
        if (Character.isSurrogatePair(text[end - 1], text[end])) end--

        var next = end
        if (text[end].isWhitespace()) {
            while (end > start && text[end - 1].isWhitespace()) end--
            while (next < text.length && text[next].isWhitespace()) next++
        }
        out.add(text.substring(start, end) to text.substring(end, next))
        start = next
    }
    if (start < text.length) out.add(text.substring(start) to "")
    return out
}

private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36"
private const val APP_USER_AGENT = "GoogleTranslate/6.14.0.04.343003216 (Linux; U; Android 10; Redmi K20 Pro)"

object DeepLProvider : TranslationProvider {

    override val id: Int = TranslationProviders.PROVIDER_DEEPL
    override val nameRes: Int = R.string.InuTranslateProviderDeepL

    override fun isConfigured(): Boolean = InuConfig.TRANSLATE_DEEPL_KEY.value.trim().isNotEmpty()

    fun remaining(): Long? {
        val key = InuConfig.TRANSLATE_DEEPL_KEY.value.trim()
        val host = if (key.endsWith(":fx")) "https://api-free.deepl.com" else "https://api.deepl.com"
        val usage = JSONObject(httpJson("$host/v2/usage", headers = mapOf("Authorization" to "DeepL-Auth-Key $key")))
        val limit = usage.optLong("character_limit", -1)
        if (limit !in 0L until 1_000_000_000_000L || !usage.has("character_count")) return null
        return (limit - usage.getLong("character_count")).coerceAtLeast(0)
    }

    override val supportsBatch = true
    override fun translate(text: String, toLang: String) = batch(listOf(text), toLang).single()

    override fun batch(texts: List<String>, toLang: String): List<String> {
        val key = InuConfig.TRANSLATE_DEEPL_KEY.value.trim()
        val host = if (key.endsWith(":fx")) "https://api-free.deepl.com" else "https://api.deepl.com"
        val body = JSONObject()
            .put("text", JSONArray(texts.map { escapeXmlKeepingMarkers(it) }))
            .put("target_lang", normalizeToLang(toLang))
            .put("tag_handling", "xml")
        val resp = httpJson("$host/v2/translate", "POST", body.toString(), "application/json",
            mapOf("Authorization" to "DeepL-Auth-Key $key"))
        val results = JSONObject(resp).getJSONArray("translations")
        return List(results.length()) {
            results.getJSONObject(it).getString("text").replace(Regex("<(inux[0-9]+)\\s*/>"), "<$1>")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        }
    }

    private fun escapeXmlKeepingMarkers(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text.length + 16)
        var last = 0
        for (m in EntityKeeper.MARKER_PATTERN.findAll(text)) {
            appendXmlEscaped(sb, text, last, m.range.first)
            if (m.value.startsWith("<inux")) sb.append(m.value.dropLast(1)).append("/>")
            else sb.append(m.value)
            last = m.range.last + 1
        }
        appendXmlEscaped(sb, text, last, text.length)
        return sb.toString()
    }

    private fun appendXmlEscaped(sb: StringBuilder, text: String, start: Int, end: Int) {
        for (i in start until end) {
            when (val c = text[i]) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                else -> sb.append(c)
            }
        }
    }

    private fun normalizeToLang(code: String): String = when (code.lowercase()) {
        "zh-cn", "zh-hans" -> "ZH-HANS"
        "zh-tw", "zh-hant" -> "ZH-HANT"
        "nb", "no" -> "NB"
        else -> code.uppercase()
    }
}

object LlmProvider : TranslationProvider {

    override val id: Int = TranslationProviders.PROVIDER_LLM
    override val nameRes: Int = R.string.InuTranslateProviderLlm

    fun profile() = AiProviderStore.get(InuConfig.TRANSLATE_AI_ID.value)?.takeIf { AiProviderStore.canChat(it.kind) }

    override fun isConfigured(): Boolean = if (InuConfig.TRANSLATE_AI_ID.value.isEmpty()) {
        InuConfig.TRANSLATE_LLM_URL.value.isNotBlank()
    } else profile()?.let(AiProviderStore::isReady) == true

    override fun translate(text: String, toLang: String): String = translate(text, toLang, emptyList())

    override fun translate(text: String, toLang: String, context: List<String>): String {
        val profile = profile()
        if (!isConfigured()) throw ProviderConfigException(LocaleController.getString(R.string.InuTranslateProviderNotConfigured))
        val endpoint = AiComposeHelper.completionsUrl(profile?.let(AiProviderStore::baseUrl) ?: InuConfig.TRANSLATE_LLM_URL.value)
        if (!AiComposeHelper.isEndpointSecure(endpoint)) throw ProviderConfigException(LocaleController.getString(R.string.InuAiEndpointUrl))
        val key = (profile?.key ?: InuConfig.TRANSLATE_LLM_KEY.value).trim()
        val model = AiComposeHelper.chatModel(endpoint, if (profile == null) InuConfig.TRANSLATE_LLM_MODEL.value
            else InuConfig.TRANSLATE_AI_MODEL.value.ifBlank { profile.chatModel })
        val style = when (InuConfig.TRANSLATE_STYLE.value) {
            1 -> "Use natural, idiomatic language."
            2 -> "Translate literally, preserving the original sentence structure."
            3 -> "Use formal business language."
            4 -> "Use conversational language and preserve slang."
            5 -> "Use technical terminology and leave code intact."
            6 -> InuConfig.TRANSLATE_LLM_PROMPT.value.trim()
            else -> ""
        }
        val system = if (InuConfig.TRANSLATE_STYLE.value == 0) InuConfig.TRANSLATE_LLM_PROMPT.value.trim().ifBlank { DEFAULT_SYSTEM_PROMPT } else DEFAULT_SYSTEM_PROMPT + "\n" + style
        val langName = TranslateAlert2.languageName(toLang) ?: toLang

        // entiny: conversation context goes as separate user turn so model does not translate the context itself
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        if (context.isNotEmpty()) {
            messages.put(
                JSONObject().put("role", "user").put(
                    "content",
                    "Earlier messages in this conversation, for context only. " +
                        "Do not translate, quote or mention them:\n" +
                        context.joinToString("\n") { "- $it" },
                ),
            )
            messages.put(
                JSONObject().put("role", "assistant")
                    .put("content", "Understood. I will output only the translation of the next message."),
            )
        }
        messages.put(JSONObject().put("role", "user").put("content", "Translate to $langName:\n$text"))

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
        AiProtocol.options(payload, endpoint, InuConfig.TRANSLATE_LLM_TEMPERATURE.value.coerceIn(0f, 2f), null, true)

        val headers = if (key.isNotEmpty()) mapOf("Authorization" to "Bearer $key") else emptyMap()
        val resp = httpJson(
            endpoint,
            method = "POST",
            body = payload.toString(),
            contentType = "application/json",
            headers = headers,
        )
        return AiProtocol.answer(resp, true)
    }

    private val DEFAULT_SYSTEM_PROMPT = """
        You are a translation engine. Translate the user's text into the requested language.

        Rules:
        1. Output ONLY the translation. No explanations, no notes, no quotes.
        2. Preserve markup tags such as <inue0>, <inue1> and their closing tags exactly as they appear.
        3. Tags like <inux0> stand for a url, @mention or hashtag. Reproduce them exactly, never translate or reword them, and keep each one exactly once.
        4. Preserve markdown formatting (bold, italic, strikethrough, inline code, code blocks, headings, lists, links) exactly as in the source.
        5. Preserve line breaks and code blocks.
    """.trimIndent()
}

object MicrosoftProvider : TranslationProvider {

    override val id: Int = TranslationProviders.PROVIDER_MICROSOFT
    override val nameRes: Int = R.string.InuTranslateProviderMicrosoftAzure

    override fun isConfigured(): Boolean = InuConfig.TRANSLATE_MICROSOFT_KEY.value.trim().isNotEmpty()

    override val supportsBatch = true
    override fun translate(text: String, toLang: String) = batch(listOf(text), toLang).single()

    override fun batch(texts: List<String>, toLang: String): List<String> {
        val key = InuConfig.TRANSLATE_MICROSOFT_KEY.value.trim()
        val region = InuConfig.TRANSLATE_MICROSOFT_REGION.value.trim()
        val headers = mutableMapOf("Ocp-Apim-Subscription-Key" to key)
        if (region.isNotEmpty()) headers["Ocp-Apim-Subscription-Region"] = region
        val url = "https://api.cognitive.microsofttranslator.com/translate?api-version=3.0" +
            "&to=" + encodeURIComponent(normalizeToLang(toLang))
        val resp = httpJson(
            url,
            method = "POST",
            body = JSONArray(texts.map { JSONObject().put("Text", it) }).toString(),
            contentType = "application/json",
            headers = headers,
        )
        val translations = JSONArray(resp)
        return List(translations.length()) { translations.getJSONObject(it).getJSONArray("translations").getJSONObject(0).getString("text") }
    }

    private fun normalizeToLang(code: String): String = when (code.lowercase()) {
        "zh-cn", "zh-hans" -> "zh-Hans"
        "zh-hant", "zh-tw" -> "zh-Hant"
        "no" -> "nb"
        else -> code.lowercase()
    }
}

object MyMemoryProvider : TranslationProvider {

    override val id: Int = TranslationProviders.PROVIDER_MYMEMORY
    override val nameRes: Int = R.string.InuTranslateProviderMyMemory

    override fun translate(text: String, toLang: String): String {
        val lang = normalizeToLang(toLang)
        val chunks = splitForProvider(text, 500, utf8 = true)
        val sb = StringBuilder(text.length + 32)
        var foreignSource = false
        for ((chunk, tail) in chunks) {
            val (translated, detected) = translateChunk(chunk, lang)
            if (detected.isNotBlank() && detected != "und" &&
                !detected.substringBefore('-').equals(lang.substringBefore('-'), ignoreCase = true)) {
                foreignSource = true
            }
            sb.append(translated).append(tail)
        }
        val result = sb.toString()
        if (foreignSource && result.trim() == text.trim() && text.any { it.isLetter() }) {
            throw IOException("MyMemory returned the source text unchanged")
        }
        return result
    }

    private fun translateChunk(text: String, lang: String): Pair<String, String> {
        if (text.isBlank()) return text to ""
        val url = "https://api.mymemory.translated.net/get?q=" + encodeURIComponent(text) +
            "&langpair=autodetect%7C" + encodeURIComponent(lang)
        val resp = httpJson(url)
        val json = JSONObject(resp)
        val status = json.optInt("responseStatus", 500)
        if (status != 200) {
            throw ProviderConfigException("MyMemory status $status: " + json.optString("responseDetails"))
        }
        val data = json.optJSONObject("responseData")
        val translated = data?.optString("translatedText", "").orEmpty()
        if (translated.isBlank()) throw IOException("MyMemory returned an empty result")
        return translated to data?.optString("detectedLanguage").orEmpty()
    }

    private fun normalizeToLang(code: String): String = when (code.lowercase()) {
        "zh-cn", "zh-hans" -> "zh-CN"
        "zh-hant", "zh-tw" -> "zh-TW"
        "no" -> "nb"
        else -> code.lowercase()
    }
}

object BingProvider : TranslationProvider {

    override val id: Int = TranslationProviders.PROVIDER_BING
    override val nameRes: Int = R.string.InuTranslateProviderMicrosoft

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/160.0.0.0 Safari/537.36 Edg/160.0.0.0"

    private const val MAX_CHUNK_CHARS = 2500
    private const val DENIAL_COOLDOWN_NS = 30_000_000_000L

    private class BingConfig(
        val origin: String,
        val cookies: CookieManager,
        val ig: String,
        val iid: String,
        val key: String,
        val token: String,
        val expiresAt: Long,
    ) {
        val sequence = AtomicInteger()
        val endpoint = URI.create("$origin/ttranslatev3")

        fun headers(): Map<String, String> {
            val result = mutableMapOf("User-Agent" to USER_AGENT, "Referer" to "$origin/translator", "Origin" to origin)
            val cookie = cookies.get(endpoint, emptyMap())["Cookie"]?.joinToString("; ")
            if (!cookie.isNullOrBlank()) result["Cookie"] = cookie
            return result
        }
    }

    private class SessionRejected(val status: Int) : IOException()

    private var config: BingConfig? = null
    private var deniedUntil: Long? = null

    override fun translate(text: String, toLang: String): String {
        if (text.length <= MAX_CHUNK_CHARS) return translateChunk(text, toLang)
        val sb = StringBuilder(text.length + 32)
        for ((chunk, tail) in splitForProvider(text, MAX_CHUNK_CHARS)) {
            sb.append(translateChunk(chunk, toLang)).append(tail)
        }
        return sb.toString()
    }

    private fun translateChunk(text: String, toLang: String): String {
        if (text.isBlank()) return text
        var attempt = 0
        while (true) {
            val cfg = ensureConfig()
            val body = "fromLang=auto-detect" +
                "&to=" + encodeURIComponent(normalizeToLang(toLang)) +
                "&text=" + encodeURIComponent(text) +
                "&token=" + encodeURIComponent(cfg.token) +
                "&key=" + encodeURIComponent(cfg.key) +
                "&tryFetchingGenderDebiasedTranslations=true"
            var genderView = false
            var rejection = 0
            fun request(form: String): String = httpJson(
                cfg.endpoint.toString() + "?isVertical=1&IG=" + encodeURIComponent(cfg.ig) +
                    "&IID=" + encodeURIComponent(cfg.iid) + "&SFX=" + cfg.sequence.incrementAndGet() +
                    "&ref=TThis&edgepdftranslator=1",
                method = "POST",
                body = form,
                contentType = "application/x-www-form-urlencoded",
                headers = cfg.headers(),
                followRedirects = false,
                response = { conn ->
                    val status = conn.responseCode
                    if (status == 401 || status == 403) {
                        throw SessionRejected(status)
                    } else if (status !in 200..299 && status != 429) {
                        throw IOException("Bing HTTP $status")
                    }
                    if (status in 200..299) cfg.cookies.put(cfg.endpoint, conn.headerFields)
                    genderView = conn.getHeaderField("isgenderdebiasedtranslation") != null &&
                        conn.contentType?.startsWith("application/json", true) != true
                },
            )
            val root = try {
                val first = request(body)
                val result = if (genderView) request("$body&isGenderDebiasViewPresent=true") else first
                JSONTokener(result).nextValue()
            } catch (e: SessionRejected) {
                rejection = e.status
                null
            } catch (e: JSONException) {
                throw IOException("Bing returned an unreadable response")
            }
            val code = (root as? JSONObject)?.optInt("statusCode", 0) ?: rejection
            if (code == 429) throw ProviderRateLimitException("Bing: too many requests")
            if (root != null && code != 401 && code != 403 && code != 400) {
                val translated = when (root) {
                    is JSONArray -> root.optJSONObject(0)?.optJSONArray("translations")?.optJSONObject(0)?.opt("text")
                    is JSONObject -> root.opt("masculineTranslation")
                    else -> null
                }
                return (translated as? String)?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Bing returned no translation")
            }
            val exhausted = ++attempt > 1
            invalidateConfig(cfg, exhausted && code == 403)
            if (exhausted) throw ProviderConfigException("Bing session rejected ($code)")
        }
    }

    @Synchronized
    private fun invalidateConfig(stale: BingConfig, denied: Boolean) {
        if (config !== stale) return
        config = null
        if (denied) deniedUntil = System.nanoTime() + DENIAL_COOLDOWN_NS
    }

    private val IG_RE = Regex("IG:\\s*\"([^\"]+)\"")
    private val IID_RE = Regex("data-iid=\"([^\"]+)\"")
    private val PARAMS_RE = Regex("params_AbusePreventionHelper\\s*=\\s*(\\[[^\\]]+\\])")

    @Synchronized
    private fun ensureConfig(): BingConfig {
        deniedUntil?.let {
            if (System.nanoTime() < it) throw ProviderConfigException("Bing HTTP 403")
            deniedUntil = null
        }
        config?.let { if (System.nanoTime() < it.expiresAt) return it }
        val cookies = CookieManager()
        var origin = "https://www.bing.com"
        val html = httpJson(
            "$origin/translator",
            headers = mapOf("User-Agent" to USER_AGENT, "Cache-Control" to "no-cache"),
            response = { conn ->
                val url = conn.url
                val host = url.host.lowercase()
                if (url.protocol != "https" || url.port !in listOf(-1, 443) ||
                    (host != "bing.com" && !host.endsWith(".bing.com"))
                ) throw IOException("Unexpected Bing origin")
                if (conn.responseCode == 403) {
                    deniedUntil = System.nanoTime() + DENIAL_COOLDOWN_NS
                    throw ProviderConfigException("Bing HTTP 403")
                }
                if (conn.responseCode !in 200..299 && conn.responseCode != 429) throw IOException("Bing HTTP ${conn.responseCode}")
                origin = "https://$host"
                cookies.put(URI.create("$origin/translator"), conn.headerFields)
            },
        )
        val ig = IG_RE.find(html)?.groupValues?.get(1)
        val iid = IID_RE.find(html)?.groupValues?.get(1)
        val params = try {
            PARAMS_RE.find(html)?.let { JSONArray(it.groupValues[1]) }
        } catch (_: JSONException) {
            null
        }
        val key = params?.optLong(0) ?: 0L
        val token = params?.opt(1) as? String
        val ttl = params?.optLong(2) ?: 0L
        if (ig == null || iid == null || key <= 0 || token.isNullOrBlank() || ttl <= 0) {
            throw IOException("Bing config parse failed")
        }
        val expiry = System.nanoTime() + ttl.coerceAtMost(3_600_000L) * 1_000_000L
        return BingConfig(origin, cookies, ig, iid, key.toString(), token, expiry).also { config = it }
    }

    private fun normalizeToLang(code: String): String = when (code.lowercase()) {
        "zh", "zh-cn", "zh-hans" -> "zh-Hans"
        "zh-hant", "zh-tw" -> "zh-Hant"
        "no" -> "nb"
        else -> code.lowercase()
    }
}

// #if PLUGINS
// entiny: blocks until the plugin answers, the engine calls providers off the main thread
data class PluginTranslationProvider(val key: String, private val name: String) : TranslationProvider {
    override val id: Int = TranslationProviders.PROVIDER_PLUGIN
    override val pluginKey: String get() = key
    override val nameRes: Int = 0

    override fun displayName(): String = name

    override fun translate(text: String, toLang: String): String {
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: String? = null
        val item = org.telegram.tgnet.TLRPC.TL_textWithEntities().apply {
            this.text = text
            entities = ArrayList()
        }
        desu.inugram.helpers.plugins.EngineDispatch.scheduler.postRunnable {
            desu.inugram.helpers.plugins.telegram.PluginTranslation.translate(key, listOf(item), listOf(null), toLang, null) { texts ->
                result = texts?.firstOrNull()?.text
                latch.countDown()
            }
        }
        if (!latch.await(35, java.util.concurrent.TimeUnit.SECONDS)) throw IOException("The translation plugin did not answer in time")
        return result ?: throw IOException("The translation plugin failed, its log says why")
    }
}
// #endif
