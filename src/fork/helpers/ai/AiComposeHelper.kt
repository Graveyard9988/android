package desu.inugram.helpers.ai

import android.content.Context
import desu.inugram.InuConfig
import desu.inugram.helpers.Http
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.tgnet.RequestDelegate
import org.telegram.tgnet.RequestDelegateTimestamp
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AiAlways
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.iv.RichMessageConvert
import java.io.IOException
import java.net.URL
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import org.telegram.tlgen.*

object AiComposeHelper {

    // entiny: accepts host, /v1 or a full /chat/completions URL
    @JvmStatic
    fun normalizeBase(raw: String): String {
        var url = raw.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/models").removeSuffix("/audio/transcriptions").trimEnd('/')
        if (url.isEmpty()) return ""
        if (!url.contains("://")) url = "https://$url"
        // entiny: a bare host is never the API root on OpenAI-compatible routers
        if (runCatching { URL(url).path.isEmpty() }.getOrDefault(false)) url += "/v1"
        return url
    }

    @JvmStatic
    fun completionsUrl(base: String): String = normalizeBase(base).let { if (it.isEmpty()) "" else "$it/chat/completions" }

    // entiny: plain http is allowed only for loopback runtimes unless the user opts in
    @JvmStatic
    fun isEndpointSecure(url: String): Boolean = runCatching {
        val u = URL(url)
        if (u.host.isBlank() || u.userInfo != null) return@runCatching false
        if (u.protocol == "https") return@runCatching true
        if (u.protocol != "http") return@runCatching false
        if (InuConfig.AI_ALLOW_INSECURE.value) return@runCatching true
        val h = u.host.lowercase()
        h == "localhost" || h == "::1" || h == "[::1]" || (h.startsWith("127.") && h.split('.').let { parts ->
            parts.size == 4 && parts.all { it.length in 1..3 && it.all { c -> c in '0'..'9' } && it.toInt() <= 255 }
        })
    }.getOrDefault(false)

    enum class Feature { EDITOR, SUMMARY }

    fun providerFor(feature: Feature): AiProviderStore.Provider? = when (feature) {
        Feature.EDITOR -> AiProviderStore.featureProvider(InuConfig.AI_EDITOR_PROVIDER_ID.value, InuConfig.AI_EDITOR_MODEL.value)
        Feature.SUMMARY -> AiProviderStore.featureProvider(InuConfig.AI_SUMMARY_PROVIDER_ID.value, InuConfig.AI_SUMMARY_MODEL.value)
    }

    @JvmStatic
    fun endpointFor(feature: Feature): AiEndpoint? {
        val p = providerFor(feature) ?: return null
        val url = completionsUrl(AiProviderStore.baseUrl(p))
        if (url.isBlank() || (AiProviderStore.needsKey(p.kind) && p.key.isBlank())) return null
        return AiEndpoint(id = p.id, name = p.name, url = url, apiKey = p.key, model = p.chatModel)
    }

    @JvmStatic
    fun activeEndpoint(): AiEndpoint? = endpointFor(Feature.EDITOR)

    @JvmStatic
    fun useOwnEditor(): Boolean = endpointFor(Feature.EDITOR) != null

    fun temperatureFor(feature: Feature): Float = when (feature) {
        Feature.EDITOR -> InuConfig.AI_TEMPERATURE.value
        Feature.SUMMARY -> InuConfig.AI_SUMMARY_TEMPERATURE.value.takeIf { it >= 0f } ?: InuConfig.AI_TEMPERATURE.value
    }

    internal fun chatModel(url: String, selected: String): String = selected.trim().ifBlank {
        when (host(url).lowercase()) {
            "api.openai.com" -> AiProviderStore.defaultChatModel(InuConfig.TRANSCRIBE_PROVIDER_OPENAI)
            "openrouter.ai" -> AiProviderStore.defaultChatModel(InuConfig.AI_PROVIDER_OPENROUTER)
            "generativelanguage.googleapis.com" -> AiProviderStore.defaultChatModel(InuConfig.TRANSCRIBE_PROVIDER_GEMINI)
            "api.groq.com" -> AiProviderStore.defaultChatModel(InuConfig.TRANSCRIBE_PROVIDER_GROQ)
            else -> "gpt-4o-mini"
        }
    }

    @JvmStatic
    fun host(url: String): String = try {
        URL(url).host ?: ""
    } catch (_: Exception) {
        ""
    }

    @JvmStatic
    fun showEditor(context: Context, text: CharSequence, onUse: Utilities.Callback<CharSequence>) {
        if (showProviderSetup(context, providerFor(Feature.EDITOR))) return
        org.telegram.ui.Components.AIEditorAlert(context, null)
            .setText(text)
            .setOnUse(onUse)
            .show()
    }

    fun showProviderSetup(context: Context, provider: AiProviderStore.Provider?): Boolean {
        if (provider == null || AiProviderStore.isReady(provider)) return false
        org.telegram.ui.ActionBar.AlertDialog.Builder(context)
            .setTitle(provider.name)
            .setMessage(desu.inugram.ui.settings.AiFeatureSupport.providerName(provider))
            .setPositiveButton(LocaleController.getString(R.string.InuAiOpenSettings)) { _, _ ->
                org.telegram.ui.LaunchActivity.instance?.presentFragment(desu.inugram.ui.settings.AiProviderEditActivity.forExisting(provider.id))
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null as org.telegram.ui.ActionBar.AlertDialog.OnButtonClickListener?)
            .show()
        return true
    }

    private fun withRole(systemPrompt: String): String {
        val role = AiRolesHelper.activeRole()
        val customPrompt = role?.prompt?.trim().orEmpty()
        val name = role?.text?.trim().orEmpty()
        return when {
            customPrompt.isNotEmpty() -> "$customPrompt $systemPrompt"
            name.isNotEmpty() -> "You are $name. $systemPrompt"
            else -> systemPrompt
        }
    }

    // entiny: some routers return content as a list of {type,text} parts
    @JvmStatic
    fun request(
        endpoint: AiEndpoint,
        systemPrompt: String,
        userText: String,
        answerOnly: Boolean = InuConfig.AI_ONLY_ANSWER.value,
        temperature: Float = InuConfig.AI_TEMPERATURE.value,
        onResult: (result: String?, error: String?) -> Unit,
    ) {
        requestInternal(endpoint, systemPrompt, userText, answerOnly, temperature, null, onResult)
    }

    private fun requestInternal(
        endpoint: AiEndpoint,
        systemPrompt: String,
        userText: String,
        answerOnly: Boolean,
        temperature: Float,
        cancellation: Http.Cancellation?,
        onResult: (String?, String?) -> Unit,
    ) {
        val prompt = withRole(systemPrompt)
        AiProtocol.worker.execute {
            if (cancellation?.cancelled == true) return@execute
            var result: String? = null
            var error: String? = null
            try {
                if (!isEndpointSecure(endpoint.url)) throw IOException("plain HTTP is not allowed: ${host(endpoint.url)}")
                val json = JSONObject()
                    .put("model", chatModel(endpoint.url, endpoint.model))
                    .put(
                        "messages",
                        JSONArray()
                            .put(JSONObject().put("role", "system").put("content", prompt))
                            .put(JSONObject().put("role", "user").put("content", userText))
                    )

                AiProtocol.options(json, endpoint.url, temperature,
                    InuConfig.AI_REASONING_EFFORT.value.takeIf { InuConfig.AI_REASONING_ENABLED.value }, answerOnly)
                val body = json.toString()
                val headers = LinkedHashMap<String, String>()
                headers["Content-Type"] = "application/json"
                if (endpoint.apiKey.isNotBlank()) headers["Authorization"] = "Bearer ${endpoint.apiKey}"
                val (code, resp) = Http.request(
                    endpoint.url, "POST", headers, body.toByteArray(Charsets.UTF_8),
                    connectTimeout = 20_000, readTimeout = 60_000, cancellation = cancellation,
                )
                if (code !in 200..299) throw IOException("HTTP $code: ${resp.take(300)}")
                result = AiProtocol.answer(resp, answerOnly)
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
            val r = result
            val err = error
            AndroidUtilities.runOnUIThread { onResult(r, err) }
        }
    }

    private const val SEGMENTS_SUFFIX = " The text comes as numbered <s id=N> segments of one message. Return every segment with the same id, keeping the <gN> and <xN/> tags around the matching words. Return only the segments."
    private const val WRITE_PROMPT = "Write a chat post following the user's instructions. Return only the post as plain text."
    private const val TRANSLATE_PROMPT = "Translate the following text into %s, preserving meaning and tone. Return only the translated text."
    private const val FIX_PROMPT = "Fix grammar, spelling and punctuation in the following text. Do not change the meaning. Return only the corrected text."
    private const val EMOJIFY_PROMPT = "Weave relevant emojis into the following text where appropriate. Return only the rewritten text."
    private const val EMOJIFY_SUFFIX = " Additionally, weave relevant emojis into the text where appropriate."
    private const val STYLE_PROMPT = "Rewrite the following text in the style \"%s\". Return only the rewritten text."

    @JvmStatic
    fun showAutoRewriteError(fragment: ChatActivity?, setting: AiAlways.Setting, error: TLRPC.TL_error?, refresh: Runnable) {
        if (fragment == null) return
        val account = fragment.currentAccount
        val dialogId = fragment.dialogId
        val onDisable = Runnable {
            if (fragment.currentAccount != account || fragment.dialogId != dialogId || !AiAlways.same(setting, AiAlways.get(account, dialogId))) return@Runnable
            AiAlways.set(account, dialogId, null)
            refresh.run()
        }
        val errText = error?.text?.trim().orEmpty()
        val limit = errText.equals("SUMMARY_FLOOD_PREMIUM", true) || errText.equals("AICOMPOSE_FLOOD_PREMIUM", true)
        val failed = LocaleController.getString(R.string.InuAutoRewriteFailed)
        val turnOff = LocaleController.getString(R.string.NotificationsTurnOff)
        val factory = BulletinFactory.of(fragment)
        val bulletin = when {
            limit -> factory.createSimpleBulletin(R.raw.star_premium_2, LocaleController.getString(R.string.AIEditorLimitTitle), failed, turnOff, onDisable)
            errText.isNotEmpty() -> factory.createSimpleBulletin(R.raw.error, failed, errText, turnOff, onDisable)
            else -> factory.createSimpleBulletin(R.raw.error, failed, turnOff, Bulletin.DURATION_PROLONG, onDisable)
        }
        bulletin.show()
    }

    private val HTTP_STATUS = Regex("HTTP (\\d{3})")

    private val composeRequests = ConcurrentHashMap<Long, Http.Cancellation>()

    // entiny: the request carries media as bare ids, the answer needs the originals
    private val richSources = Collections.synchronizedMap(WeakHashMap<TLObject, TLGen_RichMessage>())

    @JvmStatic
    fun rememberRichSource(request: TLObject, source: TLGen_RichMessage?) {
        if (source != null) richSources[request] = source
    }

    /** answers the stock AI editor request with the user's own endpoint, false lets Telegram handle it */
    @JvmStatic
    fun maybeCompose(account: Int, token: Int, tlRequest: TLObject, onComplete: RequestDelegate?, onCompleteTimestamp: RequestDelegateTimestamp?): Boolean {
        if (tlRequest !is TLMethod_messages_composeMessageWithAI && tlRequest !is TLMethod_messages_composeRichMessageWithAI) return false
        val endpoint = activeEndpoint() ?: return false
        val entry = Http.Cancellation()
        val key = (account.toLong() shl 32) or (token.toLong() and 0xffffffffL)
        composeRequests[key] = entry

        fun respond(response: TLObject?, error: TLRPC.TL_error?) {
            Utilities.stageQueue.postRunnable {
                if (!composeRequests.remove(key, entry) || entry.cancelled) return@postRunnable
                onComplete?.run(response, error)
                onCompleteTimestamp?.run(response, error, 0)
            }
        }

        fun fail(message: String) = respond(null, TLRPC.TL_error().apply {
            code = 400
            text = message
        })

        fun failRequest(error: String?) {
            val err = error.orEmpty()
            val status = HTTP_STATUS.find(err)?.groupValues?.get(1)
            val e = TLRPC.TL_error()
            e.code = status?.toIntOrNull() ?: 400
            e.text = LocaleController.getString(R.string.InuAiEditorTitle) + ": " + when {
                status == "429" || err.contains("quota", ignoreCase = true) -> LocaleController.formatString(R.string.InuAiEditorQuota, status ?: "429")
                status == "401" || status == "403" -> LocaleController.formatString(R.string.InuAiEditorDenied, status)
                status != null -> LocaleController.formatString(R.string.InuAiEditorEndpoint, status)
                else -> err.take(80).ifBlank { LocaleController.getString(R.string.UnknownError) }
            }
            respond(null, e)
        }

        fun send(prompt: String, text: String, answer: (String) -> TLObject?) {
            requestInternal(
                endpoint, prompt, text, InuConfig.AI_ONLY_ANSWER.value, InuConfig.AI_TEMPERATURE.value, entry,
            ) { result, error ->
                if (entry.cancelled || composeRequests[key] !== entry) return@requestInternal
                val response = result?.takeIf { it.isNotBlank() }?.let(answer)
                if (response != null) respond(response, null) else failRequest(error)
            }
        }

        AndroidUtilities.runOnUIThread {
            if (entry.cancelled || composeRequests[key] !== entry) return@runOnUIThread
            val styleMissing = { fail(LocaleController.getString(R.string.AIEditorStyleNotFound)) }
            if (tlRequest is TLMethod_messages_composeMessageWithAI) {
                val prompt = composePrompt(account, tlRequest.tone, tlRequest.translate_to_lang, tlRequest.proofread, tlRequest.emojify)
                if (prompt.isBlank()) return@runOnUIThread styleMissing()
                send(prompt, tlRequest.text?.text.orEmpty()) { result ->
                    TLGen_messages_ComposedMessageWithAI().apply { result_text = TLRPC.TL_textWithEntities().apply { text = result } }
                }
            } else if (tlRequest is TLMethod_messages_composeRichMessageWithAI) {
                composeRich(account, tlRequest, ::send, styleMissing, ::fail)
            }
        }
        return true
    }

    private fun composeRich(
        account: Int,
        req: TLMethod_messages_composeRichMessageWithAI,
        send: (String, String, (String) -> TLObject?) -> Unit,
        styleMissing: () -> Unit,
        fail: (String) -> Unit,
    ) {
        fun respond(message: TLGen_RichMessage) = TLGen_messages_ComposedRichMessageWithAI().apply { result = message }

        // entiny: no text means "write it from this prompt"
        if (req.text == null) {
            val prompt = req.tone?.let { tonePrompt(account, it) }.orEmpty()
            val custom = (req.tone as? TLGen_InputAiComposeTone_inputAiComposeToneSingleUse)?.custom_prompt.orEmpty()
            if (custom.isBlank() && prompt.isBlank()) return styleMissing()
            send(WRITE_PROMPT, custom.ifBlank { prompt }) { respond(RichMessageConvert.fromCharSequence(it.trim())) }
            return
        }
        val segments = richSources[req]?.let { RichComposeSegments.of(it) }
        if (segments == null || segments.isEmpty) return fail(LocaleController.getString(R.string.UnknownError))
        val prompt = composePrompt(account, req.tone, req.translate_to_lang, req.proofread, req.emojify)
        if (prompt.isBlank()) return styleMissing()
        send(prompt + SEGMENTS_SUFFIX, segments.prompt) { if (segments.fill(it)) respond(segments.message) else null }
    }

    /** stageQueue, from `ConnectionsManager.cancelRequest`. False for a token this did not answer */
    @JvmStatic
    fun cancelCompose(account: Int, token: Int): Boolean {
        val key = (account.toLong() shl 32) or (token.toLong() and 0xffffffffL)
        val entry = composeRequests.remove(key) ?: return false
        entry.cancel { conn ->
            Utilities.externalNetworkQueue.postRunnable { runCatching { conn.disconnect() } }
        }
        return true
    }

    private fun composePrompt(
        account: Int,
        inputTone: TLGen_InputAiComposeTone?,
        translateTo: String?,
        proofread: Boolean,
        emojify: Boolean,
    ): String {
        val tone = inputTone?.let { tonePrompt(account, it) }.orEmpty()
        if (inputTone is TLGen_InputAiComposeTone_inputAiComposeToneID && tone.isEmpty()) return ""
        val base = when {
            !translateTo.isNullOrEmpty() -> {
                val translate = TRANSLATE_PROMPT.format(translateLangName(translateTo))
                if (tone.isEmpty()) translate else "$tone $translate"
            }
            proofread -> FIX_PROMPT
            else -> tone
        }
        return when {
            emojify && base.isEmpty() -> EMOJIFY_PROMPT
            emojify -> base + EMOJIFY_SUFFIX
            else -> base
        }
    }

    private fun translateLangName(code: String): String =
        org.telegram.ui.Components.TranslateAlert2.languageName(code) ?: code

    private fun tonePrompt(account: Int, tone: TLGen_InputAiComposeTone): String {
        if (tone is TLGen_InputAiComposeTone_inputAiComposeToneSingleUse) return tone.custom_prompt.orEmpty().trim()
        if (tone is TLGen_InputAiComposeTone_inputAiComposeToneDefault) {
            return tone.tone?.takeIf { it.isNotBlank() }?.let { STYLE_PROMPT.format(it) }.orEmpty()
        }
        val controller = MessagesController.getInstance(account).tonesController
        if (controller.tones.isEmpty()) controller.load()
        val resolved = AiAlways.findTone(account, tone) as? TLGen_AiComposeTone_aiComposeTone
        resolved?.prompt?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val label = resolved?.title?.takeIf { it.isNotBlank() }
            ?: resolved?.slug?.takeIf { it.isNotBlank() }
            ?: (tone as? TLGen_InputAiComposeTone_inputAiComposeToneSlug)?.slug
        return if (label.isNullOrBlank()) "" else STYLE_PROMPT.format(label)
    }
}
