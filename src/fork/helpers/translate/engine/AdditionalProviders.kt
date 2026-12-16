package desu.inugram.helpers.translate.engine

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import desu.inugram.InuConfig
import desu.inugram.helpers.ai.AiComposeHelper
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.LanguageDetector
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object LibreProvider : TranslationProvider {
    override val id = TranslationProviders.PROVIDER_LIBRE
    override val nameRes = R.string.InuTranslateLibre

    private fun base() = InuConfig.TRANSLATE_LIBRE_URL.value.trim().trimEnd('/').removeSuffix("/translate")
    override fun isConfigured() = AiComposeHelper.isEndpointSecure(base())

    fun languages(): List<String> {
        if (!isConfigured()) throw ProviderConfigException(LocaleController.getString(R.string.InuAiEndpointUrl))
        val result = JSONArray(httpJson(base() + "/languages"))
        return List(result.length()) { result.getJSONObject(it).getString("code") }
    }

    override fun translate(text: String, toLang: String): String {
        val url = base() + "/translate"
        if (!AiComposeHelper.isEndpointSecure(url)) throw ProviderConfigException(LocaleController.getString(R.string.InuAiEndpointUrl))
        val body = JSONObject().put("q", text).put("source", "auto").put("target", toLang).put("format", "text")
        InuConfig.TRANSLATE_LIBRE_KEY.value.trim().takeIf { it.isNotEmpty() }?.let { body.put("api_key", it) }
        return JSONObject(httpJson(url, "POST", body.toString(), "application/json")).getString("translatedText")
    }
}

object CloudProvider : TranslationProvider {
    override val id = TranslationProviders.PROVIDER_CLOUD
    override val nameRes = R.string.InuTranslateCloud
    override val supportsBatch = true
    override fun isConfigured() = InuConfig.TRANSLATE_CLOUD_KEY.value.isNotBlank()
    override fun translate(text: String, toLang: String) = batch(listOf(text), toLang).single()

    override fun batch(texts: List<String>, toLang: String): List<String> {
        val body = JSONObject().put("q", JSONArray(texts)).put("target", toLang).put("format", "text")
        val response = httpJson("https://translation.googleapis.com/language/translate/v2", "POST",
            body.toString(), "application/json", mapOf("X-Goog-Api-Key" to InuConfig.TRANSLATE_CLOUD_KEY.value.trim()))
        val values = JSONObject(response).getJSONObject("data").getJSONArray("translations")
        return List(values.length()) { values.getJSONObject(it).getString("translatedText") }
    }
}

object OfflineProvider : TranslationProvider {
    override val id = TranslationProviders.PROVIDER_LOCAL
    override val nameRes = R.string.InuTranslateOffline
    override fun isConfigured() = LanguageDetector.hasSupport()

    override fun translate(text: String, toLang: String): String {
        fun unavailable(): Nothing = throw ProviderConfigException(LocaleController.getString(R.string.InuTranslateOfflineMissing))
        if (!isConfigured()) unavailable()
        val target = TranslateLanguage.fromLanguageTag(toLang) ?: unavailable()
        val latch = CountDownLatch(1)
        var detected: String? = null
        val sample = EntityKeeper.MARKER_PATTERN.replace(text, " ")
        if (sample.isBlank()) return text
        LanguageDetector.detectLanguage(sample, {
            detected = it
            latch.countDown()
        }, { latch.countDown() })
        if (!latch.await(10, TimeUnit.SECONDS)) unavailable()
        val source = TranslateLanguage.fromLanguageTag(detected.orEmpty()) ?: unavailable()
        if (source == target) return text
        val manager = RemoteModelManager.getInstance()
        for (language in listOf(source, target)) {
            if (language == TranslateLanguage.ENGLISH) continue
            val model = TranslateRemoteModel.Builder(language).build()
            if (!Tasks.await(manager.isModelDownloaded(model), 10, TimeUnit.SECONDS)) unavailable()
        }
        val options = TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build()
        val client = Translation.getClient(options)
        try {
            val output = StringBuilder()
            fun appendPart(part: String) {
                val body = part.trim()
                if (body.isEmpty()) {
                    output.append(part)
                    return
                }
                val start = part.indexOf(body)
                output.append(part, 0, start)
                output.append(Tasks.await(client.translate(body), 30, TimeUnit.SECONDS))
                output.append(part, start + body.length, part.length)
            }
            var offset = 0
            for (marker in EntityKeeper.MARKER_PATTERN.findAll(text)) {
                appendPart(text.substring(offset, marker.range.first))
                output.append(marker.value)
                offset = marker.range.last + 1
            }
            appendPart(text.substring(offset))
            return output.toString()
        } finally {
            client.close()
        }
    }
}
