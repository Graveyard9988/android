package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import desu.inugram.helpers.security.SelfDestructHelper
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.FileLoader
import org.telegram.messenger.ImageReceiver
import org.telegram.messenger.MessageObject
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.ChatMessageCell
import java.io.File
import java.util.WeakHashMap
import kotlin.math.roundToInt

object MediaSizeHelper {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 }
    private val measurePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var cachedDensity = 0f
    private val rect = RectF()
    private val uploadSizes = WeakHashMap<MessageObject, Long>()

    private class Label(
        val text: String,
        val width: Float,
        val shortText: String,
        val shortWidth: Float,
        val size: Long,
        val attachName: String?,
    )

    private val labels = WeakHashMap<MessageObject, Label>()

    @JvmStatic
    fun draw(cell: ChatMessageCell, canvas: Canvas, image: ImageReceiver) {
        val msg = cell.messageObject ?: return
        val isPhoto = msg.type == MessageObject.TYPE_PHOTO
        val isVideo = msg.type == MessageObject.TYPE_VIDEO
        val isGif = msg.type == MessageObject.TYPE_GIF
        val isSticker = InuConfig.SHOW_STICKER_SIZE.value &&
            (msg.type == MessageObject.TYPE_STICKER || msg.type == MessageObject.TYPE_ANIMATED_STICKER)
        if (!(isPhoto || isVideo || isGif || isSticker)) return
        if (!image.visible || image.alpha <= 0f) return
        // entiny: self-destruct media is kept when the user enabled keeping it, so its size is worth showing
        val keptSelfDestruct = msg.needDrawBluredPreview() && SelfDestructHelper.shouldPreserveMedia(msg.dialogId)
        if (msg.needDrawBluredPreview() && !keptSelfDestruct) return
        if (msg.isRepostPreview || msg.sendPreview || msg.isHiddenSensitive()) return
        if (!keptSelfDestruct && msg.hasMediaSpoilers() && !msg.isMediaSpoilersRevealed) return
        val imgW = image.imageWidth
        val imgH = image.imageHeight
        if (imgW < dp(36f) || imgH < dp(28f)) return

        syncDensity()
        val label = labelOf(msg, isPhoto) ?: return
        val pos = cell.currentPosition
        val fullWidth = pos == null || (pos.flags and (MessageObject.POSITION_FLAG_LEFT or MessageObject.POSITION_FLAG_RIGHT)) ==
            (MessageObject.POSITION_FLAG_LEFT or MessageObject.POSITION_FLAG_RIGHT)
        val outerTopLeft = pos == null || (pos.flags and (MessageObject.POSITION_FLAG_TOP or MessageObject.POSITION_FLAG_LEFT)) ==
            (MessageObject.POSITION_FLAG_TOP or MessageObject.POSITION_FLAG_LEFT)

        var fade = image.alpha
        var topBelowStockInfo = false
        if (isVideo || isGif) {
            if (msg.isSending && msg.inu_conversionPercent >= 0) return
            val attachName = label.attachName
            if (attachName != null && FileLoader.getInstance(msg.currentAccount).isLoadingFile(attachName)) return
            if (fullWidth) {
                val stockSizeAlpha = cell.animatingDrawVideoImageButtonProgress.coerceIn(0f, 1f)
                fade *= 1f - stockSizeAlpha
                if (fade <= 0.01f) return
                topBelowStockInfo = true
            }
        }

        val compact = imgW < dp(96f) || imgH < dp(52f) || topBelowStockInfo
        val tight = compact && !outerTopLeft && imgW < dp(68f)
        var leftInset = dp(
            when {
                topBelowStockInfo -> 4f
                tight -> 3f
                compact && outerTopLeft -> 6f
                compact -> 4f
                else -> 8f
            }
        ).toFloat()
        if (isPhoto && msg.isLivePhoto()) {
            val iconW = Theme.chat_livePhoto?.intrinsicWidth ?: 0
            if (iconW > 0) leftInset = dp(14f) + iconW * 0.75f
        }
        val rightMargin = dp(
            when {
                isVideo && !topBelowStockInfo -> 18f
                tight -> 3f
                compact -> 4f
                else -> 8f
            }
        ).toFloat()
        val padH = dp(if (tight) 3f else if (compact) 4f else 6f).toFloat()
        val availTextW = imgW - leftInset - rightMargin - padH * 2f
        if (availTextW < dp(20f)) return

        val baseSize = dp(if (compact) 10.5f else 12f).toFloat()
        val minFullSize = dp(9f).toFloat()
        val minShortSize = dp(8f).toFloat()
        val fullAtBase = label.width * (baseSize / measurePaint.textSize)
        val useShort = compact && fullAtBase > availTextW && (baseSize * (availTextW / fullAtBase)) < minFullSize
        val text = if (useShort) label.shortText else label.text
        val measuredAtBase = (if (useShort) label.shortWidth else label.width) * (baseSize / measurePaint.textSize)
        val scale = if (measuredAtBase > availTextW) availTextW / measuredAtBase else 1f
        val drawSize = (baseSize * scale).coerceAtLeast(minShortSize)
        textPaint.textSize = drawSize
        val textW = if (scale < 1f) textPaint.measureText(text) else measuredAtBase
        if (textW > availTextW + dp(1f)) return

        val pillH = dp(if (tight) 15f else if (compact) 16.5f else 20f).toFloat()
        val topInset = when {
            topBelowStockInfo -> dp(24.5f).toFloat()
            tight -> dp(3f).toFloat()
            compact && outerTopLeft -> dp(6f).toFloat()
            compact -> dp(4f).toFloat()
            else -> dp(8f).toFloat()
        }
        if (topInset + pillH + dp(4f) > imgH) return

        val x = image.imageX + leftInset
        val y = image.imageY + topInset
        val radius = pillH * 0.5f
        rect.set(x, y, x + textW + padH * 2f, y + pillH)
        bgPaint.alpha = (0x66 * fade).toInt()
        textPaint.alpha = (0xFF * fade).toInt()
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        val fm = textPaint.fontMetrics
        val baseline = y + (pillH - fm.ascent - fm.descent) * 0.5f
        canvas.drawText(text, x + padH, baseline, textPaint)
    }

    // entiny: voice duration text gets the file size appended; used by ChatMessageCell's voice layout
    @JvmStatic
    fun withVoiceSize(msg: MessageObject?, duration: String): String {
        if (msg == null || !InuConfig.SHOW_MEDIA_SIZE.value || !msg.isVoice) return duration
        val size = sizeOf(msg, false)
        if (size <= 0) return duration
        return duration + " \u00B7 " + AndroidUtilities.formatFileSize(size)
    }

    private fun syncDensity() {
        val d = AndroidUtilities.density
        if (cachedDensity != d) {
            cachedDensity = d
            measurePaint.textSize = dp(12f).toFloat()
            labels.clear()
        }
    }

    // entiny: formatFileSize is String.format, so cache per message rather than per frame
    private fun labelOf(msg: MessageObject, isPhoto: Boolean): Label? {
        val size = sizeOf(msg, isPhoto)
        labels[msg]?.let { if (it.size == size) return it }
        if (size <= 0) return null
        val text = AndroidUtilities.formatFileSize(size)
        val shortText = compactSize(size, text)
        val attachName = if (isPhoto) null else msg.document?.let { FileLoader.getAttachFileName(it) }
        val width = measurePaint.measureText(text)
        val shortWidth = if (shortText == text) width else measurePaint.measureText(shortText)
        val label = Label(text, width, shortText, shortWidth, size, attachName)
        labels[msg] = label
        return label
    }

    private fun compactSize(size: Long, fallback: String): String = when {
        size < 1024 -> fallback
        size < 1024L * 1024L -> "${(size / 1024.0f).roundToInt().coerceAtLeast(1)} KB"
        size < 1000L * 1024L * 1024L -> {
            val mb = size / (1024.0f * 1024.0f)
            if (mb >= 10f) "${mb.roundToInt()} MB" else AndroidUtilities.formatFileSize(size, true, true)
        }
        else -> AndroidUtilities.formatFileSize(size, true, true)
    }

    private fun sizeOf(msg: MessageObject, isPhoto: Boolean): Long {
        if (msg.isSending) {
            val path = msg.messageOwner?.attachPath
            if (!path.isNullOrEmpty()) {
                val cached = uploadSizes[msg]
                if (cached != null) return cached
                val length = File(path).length()
                if (length > 0) uploadSizes[msg] = length
                return length
            }
        }
        if (!isPhoto) return msg.document?.size ?: 0L
        val thumbs = msg.photoThumbs?.takeIf { it.isNotEmpty() } ?: msg.messageOwner?.media?.photo?.sizes
        return (FileLoader.getClosestPhotoSizeWithSize(thumbs, AndroidUtilities.getPhotoSize(true))?.size ?: 0).toLong()
    }
}
