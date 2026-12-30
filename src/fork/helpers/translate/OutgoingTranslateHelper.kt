package desu.inugram.helpers.translate

import android.text.SpannedString
import desu.inugram.helpers.translate.engine.TranslationProvider
import desu.inugram.helpers.chat.MergeMessagesHelper
import desu.inugram.helpers.translate.engine.EntinyTranslate
import java.util.concurrent.Executor
import java.util.function.BooleanSupplier
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LanguageDetector
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.LaunchActivity

object OutgoingTranslateHelper {
    private const val SPINNER_DELAY_MS = 300L

    // entiny: set right before the send is replayed with the translated text, so the replay is not translated again
    private var bypass: ChatActivityEnterView? = null
    private class Pending(val isCurrent: BooleanSupplier, val cancel: () -> Unit)
    private val running = HashMap<ChatActivityEnterView, Pending>()

    @JvmStatic
    fun cancel(enterView: ChatActivityEnterView) {
        running[enterView]?.cancel?.invoke()
    }

    /** true when the send was taken over: the text is translated first and the send is replayed through [resend] */
    @JvmStatic
    fun intercept(enterView: ChatActivityEnterView, account: Int, dialog: Long, message: CharSequence, isCurrent: BooleanSupplier, resend: Runnable): Boolean =
        start(enterView, account, dialog, message, isCurrent, resend, null)

    private fun start(enterView: ChatActivityEnterView, account: Int, dialog: Long, message: CharSequence,
                      isCurrent: BooleanSupplier, resend: Runnable, provider: TranslationProvider?): Boolean {
        if (bypass === enterView) {
            bypass = null
            return false
        }
        if (!TranslationPreferences.translateOnSend(account, dialog) || enterView.editingMessageObject != null) return false
        val fragment = enterView.parentFragment
        if (fragment != null && DialogObject.isEncryptedDialog(fragment.dialogId)) return false
        val text = message.toString()
        if (text.isBlank() || text.trimStart().startsWith("/")) return false
        val toLang = TranslationPreferences.outgoing(account, dialog)
        if (toLang.isEmpty()) return false
        running[enterView]?.let {
            if (it.isCurrent.asBoolean) return true
            it.cancel()
        }

        val sourceMessage = SpannedString.valueOf(message)
        val send = MergeMessagesHelper.preserveSendAsNew(resend)
        var cancelled = false
        val progress = AlertDialog(enterView.context, AlertDialog.ALERT_TYPE_SPINNER)
        val showProgress = Runnable { if (isCurrent.asBoolean) progress.showDelayed(0) }
        var cancelDraft: (() -> Unit)? = null
        var telegramId = 0
        fun cancel() {
            if (cancelled) return
            cancelled = true
            running.remove(enterView)
            cancelDraft?.invoke()
            if (telegramId != 0) ConnectionsManager.getInstance(account).cancelRequest(telegramId, true)
            AndroidUtilities.cancelRunOnUIThread(showProgress)
            progress.dismiss()
        }
        running[enterView] = Pending(isCurrent, ::cancel)
        progress.setOnCancelListener { cancel() }
        AndroidUtilities.runOnUIThread(showProgress, SPINNER_DELAY_MS)

        fun replay() {
            bypass = enterView
            try {
                send.run()
            } finally {
                bypass = null
            }
        }

        fun finish(translated: CharSequence?, problem: String?, sameLanguage: Boolean = false) {
            if (cancelled) return
            cancel()
            if (!isCurrent.asBoolean) return
            if (sameLanguage) {
                replay()
                return
            }
            if (translated.isNullOrBlank()) {
                val host = fragment ?: LaunchActivity.getSafeLastFragment()
                if (host != null) {
                    val actions = arrayOf<CharSequence>(LocaleController.getString(R.string.Retry),
                        LocaleController.getString(R.string.InuTranslateAnother), LocaleController.getString(R.string.InuTranslateSendOriginal))
                    host.showDialog(AlertDialog.Builder(enterView.context, host.resourceProvider)
                        .setTitle(LocaleController.formatString(R.string.InuTranslateProviderFailed, problem ?: LocaleController.getString(R.string.UnknownError)))
                        .setItems(actions) { _, which ->
                            if (!isCurrent.asBoolean) return@setItems
                            when (which) {
                                0 -> start(enterView, account, dialog, sourceMessage, isCurrent, resend, provider)
                                1 -> TranslationMenu.choose(host) { selected ->
                                    if (isCurrent.asBoolean) start(enterView, account, dialog, sourceMessage, isCurrent, resend, selected)
                                }
                                2 -> replay()
                            }
                        }.create())
                }
                return
            }
            enterView.setFieldText(translated)
            replay()
        }

        fun requestTelegram() {
            val source = arrayOf<CharSequence>(sourceMessage)
            val from = TLRPC.TL_textWithEntities()
            from.entities = MediaDataController.getInstance(account).getEntities(source, true)
            from.text = source[0]?.toString().orEmpty()
            val request = TLMethod_messages_translateText()
            request.to_lang = toLang
            request.flags = request.flags or TLObject.FLAG_1
            request.text.add(from)
            telegramId = ConnectionsManager.getInstance(account).sendRequestTyped(request, Executor { AndroidUtilities.runOnUIThread(it) }, Utilities.Callback2 { response, error ->
                telegramId = 0
                val translated = response?.result?.firstOrNull()?.let { MessageObject.formatTextWithEntities(it) }
                finish(translated, error?.text)
            })
        }

        fun translate() {
            if (cancelled) return
            if (!isCurrent.asBoolean) {
                cancel()
                return
            }
            val handled = EntinyTranslate.handleDraft(sourceMessage, toLang, account, dialog, provider, { cancelDraft = it }) { result, error ->
                finish(result, error)
            }
            if (!handled) requestTelegram()
        }

        if (LanguageDetector.hasSupport()) {
            LanguageDetector.detectLanguage(text, { detected ->
                AndroidUtilities.runOnUIThread {
                    if (cancelled) return@runOnUIThread
                    if (sameLanguage(detected, toLang)) {
                        finish(null, null, sameLanguage = true)
                    } else {
                        translate()
                    }
                }
            }, { AndroidUtilities.runOnUIThread { translate() } })
        } else {
            translate()
        }
        return true
    }

    private fun sameLanguage(detected: String?, target: String): Boolean =
        !detected.isNullOrEmpty() && detected.substringBefore('-').equals(target.substringBefore('-'), ignoreCase = true)
}
