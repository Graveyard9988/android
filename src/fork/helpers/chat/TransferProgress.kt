package desu.inugram.helpers.chat

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.ui.Components.RadialProgress2

// entiny: draws the percentage and loaded/total size under the media progress circle (photos, videos, gifs), which stock leaves blank; the document/audio rows already carry their own size text
object TransferProgress {
    private val textPaint by lazy {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = -0x1
            textSize = AndroidUtilities.dp(11f).toFloat()
            typeface = AndroidUtilities.bold()
        }
    }
    private val bgPaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 } }
    private val rect = RectF()

    @JvmStatic
    fun drawMediaOverlay(canvas: Canvas, radial: RadialProgress2?, message: MessageObject?, buttonState: Int) {
        if (!InuConfig.TRANSFER_PROGRESS_TEXT.value) return
        if (radial == null || message == null) return
        if (message.type != MessageObject.TYPE_PHOTO && message.type != MessageObject.TYPE_VIDEO && message.type != MessageObject.TYPE_GIF) return
        // buttonState 1 = cancel/loading (download or upload), 4 = loading (gif/other)
        if (buttonState != 1 && buttonState != 4) return
        val p = radial.progress.coerceIn(0f, 1f)
        val total = message.size
        if (total <= 0L) return
        val loaded = (p.toDouble() * total).toLong()
        val percent = (p * 100).toInt().coerceIn(0, 100)
        val text = "$percent%  ${AndroidUtilities.formatFileSize(loaded)} / ${AndroidUtilities.formatFileSize(total)}"

        val circle = radial.progressRect
        val cx = circle.centerX()
        val textW = textPaint.measureText(text)
        val padH = AndroidUtilities.dp(7f).toFloat()
        val h = AndroidUtilities.dp(18f).toFloat()
        val top = circle.bottom + AndroidUtilities.dp(6f)
        rect.set(cx - textW / 2f - padH, top, cx + textW / 2f + padH, top + h)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, bgPaint)
        val fm = textPaint.fontMetrics
        val baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(text, cx - textW / 2f, baseline, textPaint)
    }
}
