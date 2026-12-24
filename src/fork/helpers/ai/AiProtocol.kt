package desu.inugram.helpers.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.util.concurrent.Executors

internal object AiProtocol {
    val worker = Executors.newFixedThreadPool(2) { r -> Thread(r, "inu-ai").apply { isDaemon = true } }

    fun options(body: JSONObject, url: String, temperature: Float, effort: String?, answerOnly: Boolean) {
        val host = URL(url).host.lowercase()
        val model = body.getString("model").lowercase()
        val openAI = host == "api.openai.com"
        val reasoning = model.startsWith("gpt-6") || model.startsWith("gpt-5") || model.substringBefore('-') in setOf("o1", "o3", "o4")
        if (temperature.isFinite() && temperature != 1f && !(openAI && reasoning)) {
            body.put("temperature", temperature.coerceIn(0f, 2f).toDouble())
        }
        if (effort.isNullOrBlank()) {
            if (openAI && model == "gpt-6-luna") body.put("reasoning_effort", "none")
            return
        }
        when {
            host == "generativelanguage.googleapis.com" -> {
                val id = model.removePrefix("models/")
                val supported = when (effort) {
                    "none" -> !id.startsWith("gemini-3") && !id.startsWith("gemini-4") && id != "gemini-helium"
                    "minimal" -> !id.startsWith("gemini-4")
                    "xhigh" -> id in setOf("gemini-helium", "gemini-4-neon", "gemini-4-hydrogen")
                    else -> effort in setOf("low", "medium", "high")
                }
                if (supported) body.put("reasoning_effort", effort)
            }
            openAI && model == "gpt-6-luna" && effort == "minimal" -> body.put("reasoning_effort", "low")
            host == "openrouter.ai" -> body.put("reasoning", JSONObject().put("effort", effort).put("exclude", answerOnly))
            openAI && (!reasoning || model.contains("-chat") || model.startsWith("o1-mini") || model.startsWith("o1-preview")) -> return
            else -> body.put("reasoning_effort", effort)
        }
    }

    private fun text(value: Any?): String = when (value) {
        is String -> value
        is JSONArray -> buildString {
            for (i in 0 until value.length()) {
                val part = value.optJSONObject(i) ?: continue
                if (part.optString("type", "text") in listOf("text", "output_text")) {
                    append(part.opt("text") as? String ?: "")
                }
            }
        }
        else -> ""
    }.trim()

    fun answer(response: String, answerOnly: Boolean): String {
        val choice = JSONObject(response).optJSONArray("choices")?.optJSONObject(0)
            ?: throw IOException("Missing AI response")
        when (choice.optString("finish_reason")) {
            "length" -> throw IOException("AI output limit reached")
            "content_filter" -> throw IOException("AI response filtered")
        }
        val message = choice.optJSONObject("message") ?: throw IOException("Missing AI message")
        if (text(message.opt("refusal")).isNotEmpty()) throw IOException("AI request declined")
        val content = text(message.opt("content"))
        if (content.isBlank()) throw IOException("Empty AI response")
        if (answerOnly) return content
        val details = text(message.opt("reasoning_content")).ifBlank { text(message.opt("reasoning")) }
        return if (details.isEmpty()) content else "💭 $details\n\n$content"
    }

    fun voiceModel(id: String): Boolean = id.startsWith("whisper-") ||
        (id.startsWith("gpt-") && ("transcribe" in id.split('-')) && !id.contains("realtime") && !id.contains("-live-"))
}
