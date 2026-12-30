package desu.inugram.helpers.chat

import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import desu.inugram.InuConfig
import desu.inugram.helpers.archive.DeletedMessagesHelper
import desu.inugram.helpers.menu.MenuOrderEntry
import desu.inugram.helpers.menu.MessageMenuConfig
import desu.inugram.helpers.security.SelfDestructHelper.showViewOnceAsRegular
import desu.inugram.helpers.translate.TranslateHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.ColoredImageSpan
import java.util.WeakHashMap
import kotlin.math.ceil
import org.telegram.tlgen.*

internal object ChatMessageMetadata {
    private fun getForwardsCount(msg: MessageObject?): Int {
        if (msg == null || !InuConfig.SHOW_FORWARDS_COUNT.value) return 0
        return msg.messageOwner?.forwards ?: 0
    }

    private class ForwardsLabel(val text: String, val width: Int)

    private val forwardsLabels = HashMap<Int, ForwardsLabel>()
    private var forwardsLabelsTextSize = 0f
    private var cachedSpaceWidth = 0

    private fun spaceWidth(): Int {
        val textSize = Theme.chat_timePaint.textSize
        if (forwardsLabelsTextSize != textSize) {
            forwardsLabels.clear()
            forwardsLabelsTextSize = textSize
            cachedSpaceWidth = ceil(Theme.chat_timePaint.measureText(" ")).toInt()
        }
        return cachedSpaceWidth
    }

    // entiny: rebuilt and re-measured on every bind otherwise, same trick as MediaSizeHelper labels
    private fun forwardsLabelOf(msg: MessageObject?): ForwardsLabel? {
        val forwards = getForwardsCount(msg)
        if (forwards <= 0) return null
        spaceWidth()
        forwardsLabels[forwards]?.let { return it }
        val text = " " + LocaleController.formatShortNumber(forwards, null) + "  "
        val label = ForwardsLabel(text, ceil(Theme.chat_timePaint.measureText(text)).toInt())
        if (forwardsLabels.size >= 64) forwardsLabels.clear()
        forwardsLabels[forwards] = label
        return label
    }

    private fun formatForwardsCount(msg: MessageObject?): String? = forwardsLabelOf(msg)?.text

    private fun isBookmarked(msg: MessageObject?): Boolean =
        msg != null && msg.id > 0 && isBookmarkMenuEnabled() &&
            BookmarksHelper.isBookmarked(msg.currentAccount, msg.getDialogId(), msg.id)

    fun timeAdditionsHash(msg: MessageObject?): Int {
        if (msg == null) return 0
        var hash = timeAdditionsHash(
            TranslateHelper.timeAdditionsHash(msg),
            BlockedMessagesHelper.shouldSpoil(msg),
            DeletedMessagesHelper.isKept(msg),
            getForwardsCount(msg),
            isBookmarked(msg),
            showViewOnceAsRegular(msg),
        )
        if (InuConfig.COMPACT_EDITED.value && (msg.isEdited || msg.isEditing)) hash = hash * 31 + 7
        if (InuConfig.LINK_PREVIEW_SPOILER.value &&
            msg.messageOwner?.let { MessageObject.getMedia(it)?.webpage } is TLGen_WebPage_webPage
        ) {
            hash = hash * 31 + 8
        }
        return hash
    }

    private fun timeAdditionsHash(
        translationHash: Int?,
        spoiled: Boolean,
        deleted: Boolean,
        forwards: Int,
        bookmarked: Boolean,
        viewOnce: Boolean,
    ): Int {
        var hash = 0
        if (translationHash != null) {
            hash = (hash * 31 + 1) * 31 + translationHash
        }
        if (spoiled) {
            hash = hash * 31 + 2
        }
        if (deleted) {
            hash = hash * 31 + 3
            hash = hash * 31 + InuConfig.DELETED_MARK_COLOR.value
            hash = hash * 31 + InuConfig.DELETED_MARK_STYLE.value
        }
        if (forwards > 0) {
            hash = hash * 31 + 4
            hash = hash * 31 + forwards
        }
        if (bookmarked) hash = hash * 31 + 6
        if (viewOnce) hash = hash * 31 + 9
        return hash
    }

    fun extraTimeWidth(msg: MessageObject?, edited: Boolean = false): Int {
        var width = TranslateHelper.extraTimeWidth(msg)
        if (showViewOnceAsRegular(msg)) width += AndroidUtilities.dp(13f)
        if (BlockedMessagesHelper.shouldSpoil(msg)) {
            width += AndroidUtilities.dp(11f)
        }
        val isDeleted = DeletedMessagesHelper.isKept(msg)
        if (isDeleted) {
            when (InuConfig.DELETED_MARK_STYLE.value) {
                InuConfig.DeletedMarkStyleItem.NOTHING, InuConfig.DeletedMarkStyleItem.TEXT -> {}
                else -> width += AndroidUtilities.dp(deletedMarkSizeDp()) + spaceWidth()
            }
        } else if (edited && InuConfig.COMPACT_EDITED.value) {
            width += AndroidUtilities.dp(11f)
        }
        val forwards = forwardsLabelOf(msg)
        if (forwards != null) {
            width += AndroidUtilities.dp(11f) + forwards.width
        }
        if (isBookmarked(msg)) width += AndroidUtilities.dp(11f) + spaceWidth()
        return width
    }

    private class CachedTimePrefix(val key: Int, val text: CharSequence)

    private val timePrefixCache = WeakHashMap<MessageObject, CachedTimePrefix>()

    fun timeTextSizeDp(): Float = InuConfig.MESSAGE_TIME_SIZE.value.coerceIn(10, 18).toFloat()

    fun timePrefix(msg: MessageObject?, time: CharSequence?, edited: Boolean = false): CharSequence? {
        if (time == null || msg == null) return time
        val translationHash = TranslateHelper.timeAdditionsHash(msg)
        val spoiled = BlockedMessagesHelper.shouldSpoil(msg)
        val deleted = DeletedMessagesHelper.isKept(msg)
        val showDeleted = deleted && InuConfig.DELETED_MARK_STYLE.value != InuConfig.DeletedMarkStyleItem.NOTHING
        val compactEdited = !deleted && edited && InuConfig.COMPACT_EDITED.value
        val bookmarked = isBookmarked(msg)
        val viewOnce = showViewOnceAsRegular(msg)
        if (translationHash == null && !spoiled && !showDeleted && !compactEdited && !bookmarked && !viewOnce) {
            return time
        }
        val additionsHash = timeAdditionsHash(translationHash, spoiled, deleted, getForwardsCount(msg), bookmarked, viewOnce)
        val key = 31 * (31 * time.hashCode() + additionsHash) + (if (compactEdited) 1 else 0)
        timePrefixCache[msg]?.let { if (it.key == key) return it.text }
        val sb = SpannableStringBuilder()
        if (viewOnce) {
            appendTimeIcon(sb, R.drawable.mini_viewonce, sizeDp = 13f)
            sb.append("1 ")
        }
        if (translationHash != null) TranslateHelper.appendTimePrefix(sb, msg)
        if (spoiled) {
            appendTimeIcon(sb, R.drawable.msg_block, sizeDp = 11f, translateYDp = 1f)
            sb.append(" ")
        }
        if (deleted) {
            when (InuConfig.DELETED_MARK_STYLE.value) {
                InuConfig.DeletedMarkStyleItem.NOTHING -> {}
                InuConfig.DeletedMarkStyleItem.TEXT -> {
                    appendDeletedMarkText(sb)
                    sb.append(" ")
                }
                else -> {
                    appendTimeIcon(sb, deletedMarkIconRes(), sizeDp = deletedMarkSizeDp(), overrideColor = InuConfig.DELETED_MARK_COLOR.value)
                    sb.append(" ")
                }
            }
        } else if (compactEdited) {
            appendTimeIcon(sb, R.drawable.group_edit, sizeDp = 11f)
            sb.append(" ")
        }
        if (bookmarked) {
            appendTimeIcon(sb, R.drawable.msg_fave, sizeDp = 11f)
            sb.append(" ")
        }
        val result = if (sb.isEmpty()) time else sb.append(time)
        timePrefixCache[msg] = CachedTimePrefix(key, result)
        return result
    }

    fun deletedMarkIconRes(): Int = when (InuConfig.DELETED_MARK_STYLE.value) {
        InuConfig.DeletedMarkStyleItem.TRASH_BIN_OUTLINE -> R.drawable.entiny_trash
        InuConfig.DeletedMarkStyleItem.CROSS -> R.drawable.ic_deleted_mark_cross
        InuConfig.DeletedMarkStyleItem.EYE_CROSSED -> R.drawable.ic_deleted_mark_eye_off
        else -> R.drawable.ic_deleted_mark_trash
    }

    // entiny: the trash/cross/eye marks are 14dp vectors (ported from NagramXF) whose glyph fills most of the box; the 24dp tabler outline needs a larger box to look as big
    fun deletedMarkSizeDp(): Float =
        if (InuConfig.DELETED_MARK_STYLE.value == InuConfig.DeletedMarkStyleItem.TRASH_BIN_OUTLINE) 13f else 14f

    fun appendDeletedMarkText(sb: SpannableStringBuilder) {
        val text = LocaleController.getString(R.string.InuDeletedMarkText)
        val markColor = InuConfig.DELETED_MARK_COLOR.value
        if (markColor == 0) {
            sb.append(text)
        } else {
            val span = SpannableString(text)
            span.setSpan(ForegroundColorSpan(markColor), 0, span.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append(span)
        }
    }

    private val forwardsPrefixCache = WeakHashMap<MessageObject, CachedTimePrefix>()

    fun forwardsPrefix(msg: MessageObject?, time: CharSequence?): CharSequence? {
        if (time == null || msg == null) return time
        val forwards = formatForwardsCount(msg) ?: return time
        val key = 31 * time.hashCode() + forwards.hashCode()
        forwardsPrefixCache[msg]?.let { if (it.key == key) return it.text }
        val sb = SpannableStringBuilder()
        appendTimeIcon(sb, R.drawable.mini_forwarded, sizeDp = 11f, translateYDp = 0f)
        sb.append(forwards)
        val result = sb.append(time)
        forwardsPrefixCache[msg] = CachedTimePrefix(key, result)
        return result
    }

    fun appendTimeIcon(
        sb: SpannableStringBuilder,
        icon: Int,
        sizeDp: Float = -1f,
        translateYDp: Float = 0f,
        align: Int = ColoredImageSpan.ALIGN_DEFAULT,
        overrideColor: Int = 0,
    ) {
        sb.append("​")
        sb.setSpan(ColoredImageSpan(icon, align).apply {
            if (sizeDp > 0f) setSize(AndroidUtilities.dp(sizeDp))
            if (translateYDp != 0f) setTranslateY(AndroidUtilities.dpf2(translateYDp))
            if (overrideColor != 0) setOverrideColor(overrideColor)
        }, sb.length - 1, sb.length, 0)
    }

    private class BookmarkMenuState(val source: List<MenuOrderEntry<MessageMenuConfig.Item>>, val enabled: Boolean)

    @Volatile
    private var bookmarkMenuState: BookmarkMenuState? = null

    // entiny: config assigns a fresh list on every change, so list identity is a safe cache key
    fun isBookmarkMenuEnabled(): Boolean {
        if (!InuConfig.BOOKMARKS_ENABLED.value) return false
        val source = InuConfig.MESSAGE_MENU_ITEMS.value
        bookmarkMenuState?.let { if (it.source === source) return it.enabled }
        val enabled = source.any { it.item == MessageMenuConfig.Item.BOOKMARK && it.enabled }
        bookmarkMenuState = BookmarkMenuState(source, enabled)
        return enabled
    }
}
