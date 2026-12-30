package desu.inugram.helpers.translate.engine

import desu.inugram.InuConfig
import desu.inugram.helpers.translate.TranslationPreferences
import desu.inugram.helpers.translate.engine.TranslationQueue.Route
import desu.inugram.helpers.translate.engine.TranslationQueue.Scope
import desu.inugram.helpers.translate.engine.TranslationQueue.Slot
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.TranslateController
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity
import java.util.concurrent.atomic.AtomicInteger
import org.telegram.tlgen.*

object EntinyTranslate {
    private val draftId = AtomicInteger(1)

    @JvmStatic
    @JvmOverloads
    fun isActive(account: Int = UserConfig.selectedAccount, dialog: Long = 0L): Boolean =
        TranslationPreferences.provider(account, dialog) != TranslationProviders.PROVIDER_TELEGRAM ||
            !UserConfig.getInstance(account).isPremium

    fun provider(account: Int, dialog: Long): TranslationProvider? {
        val id = TranslationPreferences.provider(account, dialog)
        return if (id == TranslationProviders.PROVIDER_TELEGRAM && !UserConfig.getInstance(account).isPremium)
            GoogleWebProvider else TranslationProviders.current(id)
    }

    @JvmStatic
    @JvmOverloads
    fun currentProviderName(account: Int = UserConfig.selectedAccount, dialog: Long = 0L): String {
        if (!isActive(account, dialog)) return LocaleController.getString(R.string.InuTranslateProviderTelegram)
        return provider(account, dialog)?.displayName() ?: LocaleController.getString(R.string.InuTranslateProviderNotConfigured)
    }

    private fun route(account: Int, dialog: Long, language: String, failure: () -> Unit, submit: (Route) -> Unit): Boolean {
        if (!isActive(account, dialog)) return false
        val provider = provider(account, dialog)
        val scope = Scope(account, dialog)
        if (provider == null || !provider.isConfigured()) {
            AndroidUtilities.runOnUIThread {
                TranslateEngine.notify(scope, LocaleController.getString(R.string.InuTranslateProviderNotConfigured))
                failure()
            }
        } else submit(Route(scope, provider, language))
        return true
    }

    fun handleDraft(text: CharSequence, toLang: String, account: Int, dialog: Long, selected: TranslationProvider? = null,
                    onCancel: ((() -> Unit) -> Unit)? = null, callback: (CharSequence?, String?) -> Unit): Boolean {
        if (selected == null && !isActive(account, dialog)) return false
        val provider = selected ?: provider(account, dialog)
        if (provider == null || !provider.isConfigured()) {
            AndroidUtilities.runOnUIThread { callback(null, LocaleController.getString(R.string.InuTranslateProviderNotConfigured)) }
            return true
        }
        val scope = Scope(account, dialog)
        val source = arrayOf<CharSequence>(android.text.SpannableStringBuilder(text))
        val entities = MediaDataController.getInstance(account).getEntities(source, true)
        val slot = Slot(scope, draftId.getAndIncrement(), TranslateEngine.DRAFT)
        onCancel?.invoke { TranslationQueue.cancelDraft(slot) }
        TranslationQueue.submit(slot,
            Route(scope, provider, toLang), source[0].toString(), entities, emptyList(), 2) { result, error ->
            callback(result?.let { MessageObject.formatTextWithEntities(it) }, error)
        }
        return true
    }

    @JvmStatic
    fun handle(
        dialogId: Long, msgId: Int, isTranscription: Boolean, text: String?,
        entities: List<TLRPC.MessageEntity>?, toLang: String,
        callback: Utilities.Callback4<Boolean, Int, TLRPC.TL_textWithEntities, String>, account: Int,
    ): Boolean = route(account, dialogId, toLang, { callback.run(isTranscription, msgId, null, toLang) }) { route ->
        val kind = if (isTranscription) TranslateEngine.TRANSCRIPTION else TranslateEngine.TEXT
        TranslationQueue.submit(Slot(route.scope, msgId, kind), route, text.orEmpty(), entities,
            conversationContext(route, msgId), TranslateEngine.visible(route.scope, msgId)) { value, error ->
            TranslateEngine.notify(route.scope, error)
            callback.run(isTranscription, msgId, value, toLang)
        }
    }

    private fun conversationContext(route: Route, msgId: Int): List<String> {
        if (route.provider !== LlmProvider) return emptyList()
        val limit = InuConfig.TRANSLATE_LLM_CONTEXT.value.coerceIn(0, 20)
        if (limit == 0 || android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return emptyList()
        val chat = LaunchActivity.getLastFragment() as? ChatActivity ?: return emptyList()
        if (chat.currentAccount != route.scope.account || chat.dialogId != route.scope.dialog) return emptyList()
        val messages = chat.messages
        val index = messages.indexOfFirst { it != null && it.dialogId == route.scope.dialog && it.id == msgId }
        if (index < 0) return emptyList()
        return messages.subList(index + 1, messages.size).asSequence()
            .filter { it?.dialogId == route.scope.dialog }
            .mapNotNull { it?.messageOwner?.message?.trim()?.takeIf(String::isNotEmpty) }
            .take(limit).toList().asReversed()
    }

    @JvmStatic
    fun handlePoll(dialogId: Long, msgId: Int, poll: TranslateController.PollText, toLang: String,
                   callback: Utilities.Callback3<Int, TranslateController.PollText, String>, account: Int): Boolean =
        route(account, dialogId, toLang, { callback.run(msgId, null, toLang) }) { route ->
            TranslateEngine.poll(route, msgId, poll) { callback.run(msgId, it, toLang) }
        }

    fun handleWebPage(account: Int, dialogId: Long, msgId: Int, original: TLGen_WebPage_webPage,
                      parts: List<Pair<Char, String>>, toLang: String,
                      callback: Utilities.Callback4<Boolean, Int, TLGen_WebPage_webPage, String>): Boolean =
        route(account, dialogId, toLang, { callback.run(false, msgId, null, toLang) }) { route ->
            TranslateEngine.page(route, msgId, original, parts) { callback.run(false, msgId, it, toLang) }
        }

    fun onProviderChanged() = TranslationQueue.configurationChanged()

    @JvmStatic fun isInFlight(account: Int, dialogId: Long, msgId: Int, isTranscription: Boolean): Boolean =
        TranslationQueue.contains(Scope(account, dialogId), msgId, if (isTranscription) TranslateEngine.TRANSCRIPTION else TranslateEngine.TEXT)

    @JvmStatic fun cancelDialog(account: Int, dialogId: Long) = TranslationQueue.cancel(account, dialogId)
    @JvmStatic fun resetDialog(account: Int, dialogId: Long) = TranslateEngine.reset(Scope(account, dialogId))
    @JvmStatic fun cancelAll(account: Int) = TranslationQueue.cancel(account, includeDrafts = true)
    @JvmStatic fun unfailMessage(account: Int, dialogId: Long, msgId: Int) = TranslationQueue.retry(Scope(account, dialogId), msgId)
}
