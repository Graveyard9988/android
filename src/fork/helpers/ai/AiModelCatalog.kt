package desu.inugram.helpers.ai

import desu.inugram.InuConfig
import org.json.JSONArray
import org.json.JSONObject

internal object AiModelCatalog {
    private val nonChat = Regex("(^|[-/_.])(embed(ding|dings)?|tts|realtime|transcribe|whisper|moderation|image|imagen|veo|sora|audio|rerank|guard|safeguard|orpheus|live|robotics|deep-research)([-/_.]|$)")
    private val oSeriesModel = Regex("o[0-9]+(-.*)?")

    private fun JSONArray.hasValue(value: String) = (0 until length()).any { optString(it) == value }

    fun supports(kind: Int, voice: Boolean, name: String, data: JSONObject?): Boolean {
        if (kind == InuConfig.TRANSCRIBE_PROVIDER_CUSTOM) return true
        val id = name.lowercase()
        if (data?.optBoolean("active", true) == false) return false
        val arch = data?.optJSONObject("architecture")
        val inputs = arch?.optJSONArray("input_modalities") ?: data?.optJSONArray("inputModalities")
        val outputs = arch?.optJSONArray("output_modalities") ?: data?.optJSONArray("outputModalities")
        if (outputs != null && !outputs.hasValue("text") && !outputs.hasValue("TEXT")) return false
        val input = if (voice) "audio" else "text"
        if (inputs != null && !inputs.hasValue(input) && !inputs.hasValue(input.uppercase())) return false
        if (kind == InuConfig.TRANSCRIBE_PROVIDER_GEMINI) {
            if (nonChat.containsMatchIn(id)) return false
            return !voice || inputs != null || id == "gemini-helium" ||
                id.startsWith("gemini-4") || id.startsWith("gemini-3") || id.startsWith("gemini-2")
        }
        if (voice) return when (kind) {
            InuConfig.TRANSCRIBE_PROVIDER_OPENAI -> AiProtocol.voiceModel(id)
            InuConfig.TRANSCRIBE_PROVIDER_GROQ -> id.startsWith("whisper-")
            else -> false
        }
        if (kind == InuConfig.AI_PROVIDER_OPENROUTER && inputs != null && outputs != null) return true
        if (nonChat.containsMatchIn(id)) return false
        return kind != InuConfig.TRANSCRIBE_PROVIDER_OPENAI ||
            id.startsWith("gpt-") || id.startsWith("ft:") || oSeriesModel.matches(id)
    }

    fun suggestions(kind: Int, voice: Boolean): Pair<List<String>, List<String>> {
        val standard = if (voice) AiProviderStore.defaultVoiceModel(kind) else AiProviderStore.defaultChatModel(kind)
        val higher = when (kind) {
            InuConfig.TRANSCRIBE_PROVIDER_GEMINI -> listOf("gemini-4-neon", "gemini-4-carbon")
            InuConfig.TRANSCRIBE_PROVIDER_OPENAI -> if (voice) emptyList() else listOf("gpt-6.2-sol", "gpt-6.3-astra")
            InuConfig.TRANSCRIBE_PROVIDER_GROQ -> listOf(if (voice) "whisper-large-v3" else "openai/gpt-oss-120b")
            InuConfig.AI_PROVIDER_OPENROUTER -> listOf("openai/gpt-6.3-astra")
            else -> emptyList()
        }
        val efficient = if (voice && kind == InuConfig.TRANSCRIBE_PROVIDER_GEMINI) {
            listOf(standard, "gemini-3.5-flash-lite")
        } else listOf(standard).filter(String::isNotBlank)
        return efficient to higher
    }
}
