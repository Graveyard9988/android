package desu.inugram.helpers.translate

import android.text.SpannedString
import desu.inugram.InuConfig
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
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.LaunchActivity

object OutgoingTranslateHelper {
    private const val SPINNER_DELAY_MS = 300L

    // entiny: set right before the send is replayed with the translated text, so the replay is not translated again
    private var bypass = false
    private class Pending(val isCurrent: BooleanSupplier, val cancel: () -> Unit)
    private val running = HashMap<ChatActivityEnterView, Pending>()

    /** true when the send was taken over: the text is translated first and the send is replayed through [resend] */
    @JvmStatic
    fun intercept(enterView: ChatActivityEnterView, account: Int, message: CharSequence, isCurrent: BooleanSupplier, resend: Runnable): Boolean {
        if (bypass) {
            bypass = false
            return false
        }
        if (!InuConfig.TRANSLATE_ON_SEND.value || enterView.editingMessageObject != null) return false
        val fragment = enterView.parentFragment
        if (fragment != null && DialogObject.isEncryptedDialog(fragment.dialogId)) return false
        val text = message.toString()
        if (text.isBlank() || text.trimStart().startsWith("/")) return false
        val toLang = TranslateHelper.outgoingTargetLanguage()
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
        fun cancel() {
            if (cancelled) return
            cancelled = true
            running.remove(enterView)
            AndroidUtilities.cancelRunOnUIThread(showProgress)
            progress.dismiss()
        }
        running[enterView] = Pending(isCurrent, ::cancel)
        progress.setOnCancelListener { cancel() }
        AndroidUtilities.runOnUIThread(showProgress, SPINNER_DELAY_MS)

        fun replay() {
            bypass = true
            try {
                send.run()
            } finally {
                bypass = false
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
                    BulletinFactory.of(host).createErrorBulletin(LocaleController.formatString(R.string.InuTranslateProviderFailed, problem.orEmpty())).show()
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
            val request = TLRPC.TL_messages_translateText()
            request.to_lang = toLang
            request.flags = request.flags or TLObject.FLAG_1
            request.text.add(from)
            ConnectionsManager.getInstance(account).sendRequestTyped(request, Executor { AndroidUtilities.runOnUIThread(it) }, Utilities.Callback2 { response, error ->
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
            val handled = EntinyTranslate.isActive(account) &&
                EntinyTranslate.handleDraft(text, toLang, account, Utilities.Callback { result -> finish(result, null) })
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
