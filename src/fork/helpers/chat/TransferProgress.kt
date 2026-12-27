package desu.inugram.helpers.chat

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextPaint
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.ui.Components.RadialProgress2
import java.util.WeakHashMap

// entiny: percentage, size and speed for photos, videos and gifs, which stock leaves blank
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
    private val fontMetrics = Paint.FontMetrics()

    private val samples = WeakHashMap<MessageObject, Sample>()

    private class Sample(var bytes: Long, var time: Long, val total: Long, val uploading: Boolean) {
        var rate = 0L
        var totalFormatted: String? = null
        var lastPercent = -1
        var lastLoadedBucket = -1L
        var progressText: String? = null
        var progressWidth = 0f
        var lastRate = -1L
        var rateText: String? = null
        var rateWidth = 0f
    }

    private fun sampleFor(message: MessageObject, loaded: Long, total: Long): Sample? {
        if (loaded <= 0L || loaded >= total) {
            samples.remove(message)
            return null
        }
        val now = SystemClock.elapsedRealtime()
        val sample = samples[message]
        val uploading = message.isSending()
        if (sample == null || sample.total != total || sample.uploading != uploading ||
            loaded < sample.bytes || now - sample.time > 5000L) {
            return Sample(loaded, now, total, uploading).also { samples[message] = it }
        }
        val elapsed = now - sample.time
        if (elapsed >= 1000L) {
            sample.rate = (loaded - sample.bytes) * 1000L / elapsed
            sample.bytes = loaded
            sample.time = now
        }
        return sample
    }

    @JvmStatic
    fun drawMediaOverlay(canvas: Canvas, radial: RadialProgress2?, message: MessageObject?, buttonState: Int) {
        if (!InuConfig.TRANSFER_PROGRESS_TEXT.value) return
        if (radial == null || message == null) return
        if (message.type != MessageObject.TYPE_PHOTO && message.type != MessageObject.TYPE_VIDEO && message.type != MessageObject.TYPE_GIF) return
        // buttonState 1 = cancel/loading (download or upload), 4 = loading (gif/other)
        if (buttonState != 1 && buttonState != 4) {
            samples.remove(message)
            return
        }
        val p = radial.progress.coerceIn(0f, 1f)
        val total = message.size
        if (total <= 0L) return
        val loaded = (p.toDouble() * total).toLong()
        val percent = (p * 100).toInt().coerceIn(0, 100)

        val circle = radial.progressRect
        val cx = circle.centerX()
        val sample = sampleFor(message, loaded, total)
        val rate = sample?.rate ?: 0L
        if (rate > 0L && sample != null) {
            if (sample.lastRate != rate || sample.rateText == null) {
                val formatted = "${AndroidUtilities.formatFileSize(rate)}/s"
                sample.lastRate = rate
                sample.rateText = formatted
                sample.rateWidth = textPaint.measureText(formatted)
            }
            drawLabel(canvas, cx, circle.top - AndroidUtilities.dp(24f), sample.rateText!!, sample.rateWidth)
        }
        val text: String
        val textW: Float
        if (sample != null) {
            val loadedBucket = loaded shr 10
            if (sample.lastPercent != percent || sample.lastLoadedBucket != loadedBucket || sample.progressText == null) {
                val totalStr = sample.totalFormatted ?: AndroidUtilities.formatFileSize(total).also { sample.totalFormatted = it }
                val formatted = "$percent%  ${AndroidUtilities.formatFileSize(loaded)} / $totalStr"
                sample.lastPercent = percent
                sample.lastLoadedBucket = loadedBucket
                sample.progressText = formatted
                sample.progressWidth = textPaint.measureText(formatted)
            }
            text = sample.progressText!!
            textW = sample.progressWidth
        } else {
            text = "$percent%  ${AndroidUtilities.formatFileSize(loaded)} / ${AndroidUtilities.formatFileSize(total)}"
            textW = textPaint.measureText(text)
        }
        drawLabel(canvas, cx, circle.bottom + AndroidUtilities.dp(6f), text, textW)
    }

    private fun drawLabel(canvas: Canvas, cx: Float, top: Float, text: String, textW: Float) {
        val padH = AndroidUtilities.dp(7f).toFloat()
        val h = AndroidUtilities.dp(18f).toFloat()
        rect.set(cx - textW / 2f - padH, top, cx + textW / 2f + padH, top + h)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, bgPaint)
        textPaint.getFontMetrics(fontMetrics)
        val baseline = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f
        canvas.drawText(text, cx - textW / 2f, baseline, textPaint)
    }
}
