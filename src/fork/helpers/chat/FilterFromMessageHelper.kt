package desu.inugram.helpers.chat

import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import desu.inugram.ui.settings.RegexFilterEditActivity
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.EditTextBoldCursor
import org.telegram.ui.Components.LayoutHelper
import java.util.regex.Pattern

internal object FilterFromMessageHelper {
    fun show(activity: ChatActivity, message: MessageObject) {
        val text = message.messageText?.toString()?.takeIf { it.isNotBlank() }
            ?: message.caption?.toString().orEmpty()
        show(activity, text)
    }

    fun show(activity: ChatActivity, text: String) {
        val context = activity.parentActivity ?: return
        val theme = activity.resourceProvider

        val field = EditTextBoldCursor(context).apply {
            background = null
            gravity = (if (LocaleController.isRTL) Gravity.RIGHT else Gravity.LEFT) or Gravity.TOP
            setLineColors(
                Theme.getColor(Theme.key_dialogInputField, theme),
                Theme.getColor(Theme.key_dialogInputFieldActivated, theme),
                Theme.getColor(Theme.key_text_RedBold, theme),
            )
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack, theme))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint, theme))
            hint = LocaleController.getString(R.string.InuRegexFilterFragmentHint)
            isSingleLine = false
            maxLines = 8
            setCursorColor(Theme.getColor(Theme.key_dialogInputFieldActivated, theme))
            setCursorSize(dp(20f))
            setCursorWidth(1.5f)
            setText(text)
            setSelection(length())
        }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(8f), dp(24f), dp(8f))
            addView(field, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        }

        // entiny: selection wins over the whole field, so one long press on a word is enough
        fun fragment(): String {
            val value = field.text?.toString().orEmpty()
            val start = field.selectionStart
            val end = field.selectionEnd
            return (if (start in 0 until end) value.substring(start, end) else value).trim()
        }

        val builder = AlertDialog.Builder(context, theme)
            .setTitle(LocaleController.getString(R.string.InuRegexFilterAddFromMessage))
            .setView(layout)
            .setPositiveButton(LocaleController.getString(R.string.InuRegexFilterNewRule)) { _, _ ->
                val value = fragment()
                if (value.isNotEmpty()) {
                    activity.presentFragment(RegexFilterEditActivity(null, null, Pattern.quote(value)))
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
        if (candidates(activity.dialogId).isNotEmpty()) {
            builder.setNeutralButton(LocaleController.getString(R.string.InuRegexFilterAddToExisting)) { _, _ ->
                val value = fragment()
                if (value.isNotEmpty()) pickRule(activity, value)
            }
        }
        builder.show()
    }

    private fun candidates(dialogId: Long): List<RegexFilterHelper.FilterEntry> =
        (RegexFilterHelper.getChatFilters(dialogId) + RegexFilterHelper.getGlobalFilters())
            .filter { it.action == RegexFilterHelper.ACTION_BLOCK && !it.reversed }

    private fun pickRule(activity: ChatActivity, value: String) {
        val context = activity.parentActivity ?: return
        val rules = candidates(activity.dialogId)
        val labels = rules.map { it.name.ifBlank { it.pattern }.take(80) as CharSequence }.toTypedArray()
        AlertDialog.Builder(context, activity.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuRegexFilterAddToExisting))
            .setItems(labels) { _, which ->
                val rule = rules[which]
                RegexFilterHelper.updateFilter(
                    rule.id, rule.pattern + "|" + Pattern.quote(value), rule.enabled,
                    rule.caseInsensitive, rule.reversed, rule.action, rule.name,
                )
                BulletinFactory.of(activity).createSimpleBulletin(
                    R.raw.done, LocaleController.getString(R.string.InuRegexFilterAppended),
                ).show()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }
}
