package desu.inugram.helpers.chat

import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextUtils
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import java.util.Calendar
import kotlin.math.roundToInt

internal object ChatForwardHeaderHelper {
    private const val COMPACT_FORWARD_ICON_SIZE = 12f
    private const val COMPACT_FORWARD_MIN_NAME_WIDTH = 56f

    private val compactForwardBlankLayouts = HashMap<Int, StaticLayout>()
    private var compactForwardBlankTextSize = 0f

    private val dayCalendar = object : ThreadLocal<Calendar>() {
        override fun initialValue(): Calendar = Calendar.getInstance()
    }

    fun formatForwardHeaderLine(line: CharSequence, messageObject: MessageObject): CharSequence {
        if (messageObject.type == MessageObject.TYPE_STORY) return line
        if (isCompactForward(messageObject)) return line
        val suffix = getForwardTimeSuffix(messageObject)
        if (isIconForward(messageObject)) {
            val sb = SpannableStringBuilder()
            ChatMessageMetadata.appendTimeIcon(sb, R.drawable.mini_forwarded, sizeDp = COMPACT_FORWARD_ICON_SIZE, translateYDp = 1f)
            suffix?.let { sb.append(" ").append(it) }
            return sb
        }
        if (suffix == null) return line
        return SpannableStringBuilder(line).append(" • ").append(suffix)
    }

    fun isCompactForward(messageObject: MessageObject?): Boolean {
        if (!supportsCustomForwardHeader(messageObject)) return false
        val mode = InuConfig.FORWARD_HEADER_MODE.value
        return mode == InuConfig.ForwardHeaderModeItem.COMPACT ||
            (mode == InuConfig.ForwardHeaderModeItem.ICON && !InuConfig.SHOW_FORWARD_TIME.value)
    }

    fun getForwardLineCount(messageObject: MessageObject?): Int = if (isCompactForward(messageObject)) 1 else 2

    fun getCompactForwardPrefixWidth(messageObject: MessageObject?): Int {
        if (!isCompactForward(messageObject)) return 0
        return AndroidUtilities.dp(COMPACT_FORWARD_ICON_SIZE) +
            Theme.chat_forwardNamePaint.measureText(" ").roundToInt()
    }

    fun maybeCompactForwardLine(name: CharSequence, maxWidth: Int, messageObject: MessageObject): CharSequence {
        if (!isCompactForward(messageObject)) return name
        val withoutSuffix = maxWidth - getCompactForwardPrefixWidth(messageObject)
        var suffix = getForwardTimeSuffix(messageObject)?.let { " • $it" } ?: ""
        var available = withoutSuffix - Theme.chat_forwardNamePaint.measureText(suffix)
        if (available < AndroidUtilities.dp(COMPACT_FORWARD_MIN_NAME_WIDTH)) {
            suffix = ""
            available = withoutSuffix.toFloat()
        }
        val sb = SpannableStringBuilder()
        ChatMessageMetadata.appendTimeIcon(sb, R.drawable.mini_forwarded, sizeDp = COMPACT_FORWARD_ICON_SIZE, translateYDp = 1f)
        sb.append(" ")
        sb.append(TextUtils.ellipsize(name, Theme.chat_forwardNamePaint, available, TextUtils.TruncateAt.END))
        sb.append(suffix)
        return sb
    }

    fun maybeCompactForwardLayouts(layouts: Array<StaticLayout>, width: Int, messageObject: MessageObject) {
        if (!isCompactForward(messageObject)) return
        layouts[0] = layouts[1]
        // entiny: Builder setLineSpacing flips legacy constructor arg order to (spacingAdd, spacingMultiplier)
        val size = Theme.chat_forwardNamePaint.textSize
        if (compactForwardBlankTextSize != size) {
            compactForwardBlankLayouts.clear()
            compactForwardBlankTextSize = size
        }
        if (compactForwardBlankLayouts.size >= 64 && width !in compactForwardBlankLayouts) compactForwardBlankLayouts.clear()
        val blank = compactForwardBlankLayouts.getOrPut(width) {
            StaticLayout.Builder
                .obtain("", 0, 0, Theme.chat_forwardNamePaint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1f)
                .setIncludePad(false)
                .build()
        }
        layouts[1] = blank
    }

    fun getCompactForwardHintShift(messageObject: MessageObject?): Int {
        if (!isCompactForward(messageObject)) return 0
        val stockHeight = AndroidUtilities.dp(4f) + Theme.chat_forwardNamePaint.textSize.toInt() * 2
        return (stockHeight / 2f + AndroidUtilities.dpf2(1.33f)).roundToInt()
    }

    fun getForwardAccessibilityPrefix(messageObject: MessageObject?): String {
        if (!isCompactForward(messageObject) && !isIconForward(messageObject)) return ""
        return LocaleController.getString(R.string.ForwardedFrom) + " "
    }

    private fun isIconForward(messageObject: MessageObject?): Boolean =
        supportsCustomForwardHeader(messageObject) &&
            InuConfig.FORWARD_HEADER_MODE.value == InuConfig.ForwardHeaderModeItem.ICON &&
            InuConfig.SHOW_FORWARD_TIME.value

    private fun supportsCustomForwardHeader(messageObject: MessageObject?): Boolean {
        if (messageObject == null || messageObject.type == MessageObject.TYPE_STORY) return false
        val fwd = messageObject.messageOwner?.fwd_from ?: return false
        return fwd.psa_type.isNullOrEmpty()
    }

    private fun getForwardTimeSuffix(messageObject: MessageObject): String? {
        if (!InuConfig.SHOW_FORWARD_TIME.value) return null
        val fwd = messageObject.messageOwner.fwd_from ?: return null
        if (fwd.date == 0) return null

        val origMs = fwd.date * 1000L
        val msgMs = messageObject.messageOwner.date * 1000L
        val locale = LocaleController.getInstance()
        val time = locale.formatterDay.format(origMs)
        return if (isSameDay(origMs, msgMs)) time else "${locale.formatterYearMax.format(origMs)} $time"
    }

    private fun isSameDay(a: Long, b: Long): Boolean {
        val cal = dayCalendar.get()!!
        cal.timeInMillis = a
        val yearA = cal.get(Calendar.YEAR)
        val dayA = cal.get(Calendar.DAY_OF_YEAR)
        cal.timeInMillis = b
        return yearA == cal.get(Calendar.YEAR) && dayA == cal.get(Calendar.DAY_OF_YEAR)
    }
}
