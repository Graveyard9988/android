package desu.inugram.helpers.security

import android.text.Spanned
import android.text.style.CharacterStyle
import android.text.style.URLSpan
import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity

object LinkWarning {
    private fun label(text: CharSequence?, span: CharacterStyle): String? {
        val source = text as? Spanned ?: return null
        val start = source.getSpanStart(span)
        val end = source.getSpanEnd(span)
        if (start < 0 || end <= start || end > source.length) return null
        return source.subSequence(start, end).toString()
    }

    @JvmStatic
    fun show(page: ChatActivity, span: CharacterStyle?, message: MessageObject?, proceed: Runnable): Boolean {
        if (!InuConfig.WARN_LINK_MISMATCH.value || span !is URLSpan || message == null) return false
        val context = page.parentActivity ?: return false
        val target = span.url ?: return false
        val shown = label(message.messageText, span) ?: label(message.caption, span) ?: return false
        if (!LinkMismatch.suspicious(shown, target)) return false
        val destination = LinkMismatch.host(target).orEmpty()
        val safe = target.replace(Regex("[\\p{Cc}\\p{Cf}]"), "�")
        page.showDialog(AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuLinkMismatch))
            .setMessage("\u2066$destination\u2069\n\n\u2066$safe\u2069")
            .setPositiveButton(LocaleController.getString(R.string.Open)) { _, _ ->
                if (!page.isFinished && page.parentActivity != null && target == span.url) proceed.run()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create())
        return true
    }
}
