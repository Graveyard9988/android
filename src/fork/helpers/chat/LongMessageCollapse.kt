package desu.inugram.helpers.chat

import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.view.MotionEvent
import androidx.recyclerview.widget.GridLayoutManagerFixed
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.QuoteSpan
import org.telegram.utils.code.highlight.CodeHighlighting
import java.text.BreakIterator
import kotlin.math.ceil

object LongMessageCollapse {
    private const val VISIBLE_LINES = 8
    private const val MIN_HIDDEN_LINES = 4
    private const val ELLIPSIS = "…"

    private var pressedMessage: MessageObject? = null

    private class ShowMoreSpan : CharacterStyle() {
        override fun updateDrawState(tp: TextPaint) {
            tp.color = tp.linkColor
        }
    }

    @JvmStatic
    fun isCollapsed(message: MessageObject?): Boolean {
        if (message == null || !InuConfig.COLLAPSE_LONG_MESSAGES.value) return false
        if (message.isSending()) message.inu_textExpanded = true
        return !message.inu_textExpanded && !message.isBotPendingDraft && message.eventId == 0L &&
            !message.preview && !message.sendPreview && !message.previewForward &&
            !message.isRepostPreview && !message.isSponsored()
    }

    @JvmStatic
    fun staysExpanded(old: MessageObject): Boolean =
        old.inu_textExpanded || old.isBotPendingDraft ||
            old.type == MessageObject.TYPE_TEXT && old.inu_textCollapsible &&
            old.textLayoutBlocks != null && old.inu_visibleTextLength == 0

    @JvmStatic
    fun collapse(message: MessageObject?, text: CharSequence, layout: StaticLayout, paint: TextPaint, width: Int): CharSequence {
        if (message == null || paint !== Theme.chat_msgTextPaint) return text
        message.inu_visibleTextLength = 0
        if (!isCollapsed(message)) return text
        if (message.isVoiceTranscriptionOpen() || hiddenLines(layout, VISIBLE_LINES - 1) < MIN_HIDDEN_LINES) return text

        val visibleEnd = trimEnd(text, 0, layout.getLineEnd(VISIBLE_LINES - 1))
        if (visibleEnd == 0) return text
        val label = LocaleController.getString(R.string.ShowMore)
        val lineStart = layout.getLineStart(layout.getLineForOffset(visibleEnd - 1))
        val blockEnd = wholeBlockEnd(text, visibleEnd)
        val result = if (blockEnd > 0) {
            if (hiddenLines(layout, layout.getLineForOffset(blockEnd - 1)) < MIN_HIDDEN_LINES) return text
            message.inu_visibleTextLength = blockEnd
            SpannableStringBuilder(text, 0, blockEnd)
        } else if (quoteAt(text, visibleEnd) != null) {
            val available = width - ceil(paint.measureText(ELLIPSIS)) - dp(32f)
            val end = fitEnd(text, lineStart, visibleEnd, paint, available)
            message.inu_visibleTextLength = end
            cutInsideQuote(text, end)
        } else {
            val available = width - ceil(paint.measureText("$ELLIPSIS $label")) - dp(1f)
            val end = fitEnd(text, lineStart, visibleEnd, paint, available)
            message.inu_visibleTextLength = end
            SpannableStringBuilder(text, 0, end).append(ELLIPSIS).append(' ')
        }
        val labelStart = result.length
        result.append(label)
        result.setSpan(ShowMoreSpan(), labelStart, result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return result
    }

    @JvmStatic
    fun onTouch(cell: ChatMessageCell, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val message = cell.getPrimaryMessageObject()
                pressedMessage = if (isCollapsed(message) && isOnLabel(cell, event)) message else null
                return pressedMessage != null
            }
            MotionEvent.ACTION_UP -> {
                val message = pressedMessage ?: return false
                pressedMessage = null
                if (message !== cell.getPrimaryMessageObject() || !isOnLabel(cell, event)) return false
                expand(cell, message)
                return true
            }
            MotionEvent.ACTION_CANCEL -> pressedMessage = null
        }
        return false
    }

    @JvmStatic
    fun reveal(message: MessageObject?, group: MessageObject.GroupedMessages?): Boolean {
        val target = group?.findPrimaryMessageObject() ?: message
        if (target == null || !isCollapsed(target)) return false
        markExpanded(target)
        return true
    }

    // entiny: runs while the list binds rows, so the row update is posted
    @JvmStatic
    fun hidesMatch(cell: ChatMessageCell, message: MessageObject, end: Int, quote: Boolean): Boolean {
        val target = cell.getCurrentMessagesGroup()?.takeIf { message in it.messages }?.findPrimaryMessageObject() ?: message
        if (target.inu_visibleTextLength == 0 || end <= target.inu_visibleTextLength || !isCollapsed(target)) return false
        if (quote || cell.isHighlighted()) {
            AndroidUtilities.runOnUIThread {
                if (isCollapsed(target) && cell.getPrimaryMessageObject() === target) expand(cell, target)
            }
        }
        return true
    }

    private fun markExpanded(message: MessageObject) {
        message.inu_textExpanded = true
        message.forceUpdate = true
        message.generateLayout(null)
    }

    private fun expand(cell: ChatMessageCell, message: MessageObject) {
        markExpanded(message)
        val delegate = cell.getDelegate()
        if (delegate !is ChatActivity.ChatMessageCellDelegate) {
            cell.setMessageObject(
                cell.getMessageObject(), cell.getCurrentMessagesGroup(),
                cell.isPinnedBottom(), cell.isPinnedTop(), cell.isFirstInChat(), cell.isLastInChatList()
            )
            cell.requestLayout()
            return
        }

        val list = cell.parent as? RecyclerView
        val position = list?.getChildAdapterPosition(cell) ?: RecyclerView.NO_POSITION
        val layoutManager = list?.layoutManager as? GridLayoutManagerFixed
        val offset = cell.top - (layoutManager?.getStartForFixGap() ?: 0)
        delegate.forceUpdate(cell, true, true)
        // entiny: stock keeps the scroll position only for posts that are not albums
        if (cell.getCurrentMessagesGroup() != null && position != RecyclerView.NO_POSITION) {
            layoutManager?.scrollToPositionWithOffset(position, offset, false)
        }
    }

    private fun isOnLabel(cell: ChatMessageCell, event: MotionEvent): Boolean {
        val x = cell.getEventX(event)
        val y = cell.getEventY(event)
        val caption = cell.getCaptionLayout()
        if (caption != null) {
            return isOnLabel(cell, caption.textLayoutBlocks, x - cell.getCaptionX(), y - cell.getCaptionY(), caption.textXOffset)
        }
        val message = cell.getMessageObject() ?: return false
        return isOnLabel(cell, message.textLayoutBlocks, x - cell.getTextX(), y - cell.getTextY(), message.textXOffset)
    }

    private fun isOnLabel(
        cell: ChatMessageCell,
        blocks: ArrayList<MessageObject.TextLayoutBlock>?,
        x: Float,
        y: Float,
        rtlOffset: Float,
    ): Boolean {
        val block = blocks?.lastOrNull() ?: return false
        val layout = block.textLayout ?: return false
        val text = layout.text as? Spanned ?: return false
        val span = text.getSpans(0, text.length, ShowMoreSpan::class.java).firstOrNull() ?: return false
        val blockX = if (block.isRtl()) x + rtlOffset else x
        val blockY = y - block.textYOffset(blocks, cell.getTransitionParams())
        if (blockY < 0 || blockY > layout.height + dp(4f)) return false
        val line = layout.getLineForVertical(blockY.toInt())
        if (blockX < layout.getLineLeft(line) - dp(8f) || blockX > layout.getLineRight(line) + dp(8f)) return false
        return layout.getOffsetForHorizontal(line, blockX) >= text.getSpanStart(span)
    }

    private fun hiddenLines(layout: Layout, lastVisibleLine: Int): Int = layout.lineCount - 1 - lastVisibleLine

    private fun trimEnd(text: CharSequence, start: Int, end: Int): Int {
        var result = end
        while (result > start && text[result - 1].isWhitespace()) result--
        return result
    }

    private fun wholeBlockEnd(text: CharSequence, offset: Int): Int {
        if (text !is Spanned) return -1
        val quote = quoteAt(text, offset)
        if (quote != null) {
            val end = text.getSpanEnd(quote)
            return if (quote.span.isCollapsing || trimEnd(text, offset, end) == offset) end else -1
        }
        val code = text.getSpans(offset - 1, offset, CodeHighlighting.Span::class.java)
            .firstOrNull { text.getSpanStart(it) < offset } ?: return -1
        return text.getSpanEnd(code)
    }

    private fun quoteAt(text: CharSequence, offset: Int): QuoteSpan.QuoteStyleSpan? {
        if (text !is Spanned) return null
        return text.getSpans(offset - 1, offset, QuoteSpan.QuoteStyleSpan::class.java)
            .firstOrNull { text.getSpanStart(it) < offset && text.getSpanEnd(it) >= offset }
    }

    private fun cutInsideQuote(text: CharSequence, end: Int): SpannableStringBuilder {
        val result = SpannableStringBuilder(text, 0, end).append(ELLIPSIS)
        val spans = result.getSpans(end - 1, end, QuoteSpan::class.java).toList<Any>() +
            result.getSpans(end - 1, end, QuoteSpan.QuoteStyleSpan::class.java)
        for (span in spans) {
            if (result.getSpanEnd(span) == end) {
                result.setSpan(span, result.getSpanStart(span), result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return result
    }

    private fun fitEnd(text: CharSequence, start: Int, end: Int, paint: TextPaint, available: Float): Int {
        if (Layout.getDesiredWidth(text, start, end, paint) <= available) return end
        val breaks = BreakIterator.getLineInstance()
        breaks.setText(text.subSequence(start, end).toString())
        var boundary = breaks.preceding(end - start)
        while (boundary > 0) {
            val offset = trimEnd(text, start, start + boundary)
            if (offset > start && Layout.getDesiredWidth(text, start, offset, paint) <= available) return offset
            boundary = breaks.previous()
        }
        return end
    }
}
