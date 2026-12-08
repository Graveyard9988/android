package desu.inugram.callrec

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.CubicBezierInterpolator

class CallRecordCapsule(context: Context) : View(context), CallRecording.Listener {
    var onToggle: Runnable? = null

    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = AndroidUtilities.bold()
        textSize = dp(14f).toFloat()
        color = Color.WHITE
    }
    private val rect = RectF()
    private var text = ""
    private var available = false
    private var controlsShown = true
    private var pressed = false
    private var pressedPause = false
    private val iconPath = Path()

    private val tick = object : Runnable {
        override fun run() {
            if (CallRecording.isRecording()) {
                refreshText()
                postDelayed(this, 500)
            }
        }
    }

    init {
        isClickable = true
        contentDescription = LocaleController.getString(R.string.InuCallRecRecord)
        refreshText()
    }

    fun setAvailable(value: Boolean) {
        if (available == value) return
        available = value
        applyVisibility(true)
    }

    fun followControls(shown: Boolean, animated: Boolean) {
        controlsShown = shown
        applyVisibility(animated)
    }

    private fun applyVisibility(animated: Boolean) {
        val recording = CallRecording.isRecording()
        val show = (available || recording) && (controlsShown || recording)
        val target = if (show) 1f else 0f
        if (!show && alpha == 0f && visibility == GONE) return
        if (show && visibility != VISIBLE) {
            visibility = VISIBLE
            if (animated) alpha = 0f
        }
        animate().cancel()
        if (animated) {
            animate().alpha(target).setDuration(150).setInterpolator(CubicBezierInterpolator.DEFAULT)
                .withEndAction { if (target == 0f) visibility = GONE }.start()
        } else {
            alpha = target
            visibility = if (show) VISIBLE else GONE
        }
        isClickable = show
    }

    private fun refreshText() {
        val startedAt = CallRecording.startedAt
        val newText = if (startedAt != 0L) {
            val time = format(CallRecording.elapsedMs() / 1000)
            if (CallRecording.isPaused()) LocaleController.getString(R.string.InuCallRecPaused) + " " + time else "REC $time"
        } else {
            LocaleController.getString(R.string.InuCallRecRecord)
        }
        if (newText != text) {
            text = newText
            contentDescription = if (startedAt != 0L) LocaleController.getString(R.string.InuCallRecStop) else LocaleController.getString(R.string.InuCallRecRecord)
            requestLayout()
            invalidate()
        }
    }

    private fun format(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    override fun onCallRecordingChanged() {
        refreshText()
        applyVisibility(true)
        removeCallbacks(tick)
        if (CallRecording.isRecording()) postDelayed(tick, 500)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CallRecording.addListener(this)
        onCallRecordingChanged()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        CallRecording.removeListener(this)
        removeCallbacks(tick)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val pause = if (CallRecording.isRecording()) PAUSE_ZONE else 0f
        val width = SIDE * 2 + DOT + GAP + textPaint.measureText(text) + pause
        setMeasuredDimension(Math.ceil(width.toDouble()).toInt(), dp(HEIGHT))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = true
                pressedPause = CallRecording.isRecording() && event.x >= width - PAUSE_ZONE
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                if (pressed) {
                    pressed = false
                    invalidate()
                    if (pressedPause) CallRecording.togglePause() else performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = false
                invalidate()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onToggle?.run()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val recording = CallRecording.isRecording()
        val paused = recording && CallRecording.isPaused()
        pillPaint.color = if (paused) GRAY else if (recording) RED else Color.argb(if (pressed) 150 else 115, 0, 0, 0)
        dotPaint.color = if (recording) Color.WHITE else RED
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        val r = height / 2f
        canvas.drawRoundRect(rect, r, r, pillPaint)
        canvas.drawCircle(SIDE + DOT / 2f, r, DOT / 2f, dotPaint)
        val baseline = r - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(text, SIDE + DOT + GAP, baseline, textPaint)
        if (recording) {
            val cx = width - PAUSE_ZONE / 2f
            if (paused) {
                iconPath.reset()
                iconPath.moveTo(cx - dp(4f), r - dp(6f))
                iconPath.lineTo(cx - dp(4f), r + dp(6f))
                iconPath.lineTo(cx + dp(5f), r)
                iconPath.close()
                canvas.drawPath(iconPath, dotPaint)
            } else {
                canvas.drawRect(cx - dp(5f), r - dp(6f), cx - dp(1.5f), r + dp(6f), dotPaint)
                canvas.drawRect(cx + dp(1.5f), r - dp(6f), cx + dp(5f), r + dp(6f), dotPaint)
            }
        }
    }

    companion object {
        private const val HEIGHT = 28f
        private val SIDE = dp(11f).toFloat()
        private val DOT = dp(8f).toFloat()
        private val GAP = dp(6f).toFloat()
        private val PAUSE_ZONE = dp(34f).toFloat()
        private const val RED = 0xFFFF3B30.toInt()
        private const val GRAY = 0xFF8E8E93.toInt()
    }
}
