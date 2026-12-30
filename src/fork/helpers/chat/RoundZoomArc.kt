package desu.inugram.helpers.chat

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import androidx.core.graphics.ColorUtils
import desu.inugram.helpers.theme.SpringMotion
import desu.inugram.helpers.vibration.HapticFeedbackConstants
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.CubicBezierInterpolator
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@SuppressLint("ViewConstructor")
class RoundZoomArc(
    context: Context,
    private val circle: View,
    private val resourcesProvider: Theme.ResourcesProvider?,
) : View(context) {

    var sink: ((Float) -> Unit)? = null

    var isAttachedToLens = false
        private set

    private var low = 1f
    private var high = 1f
    private var unit = 1f
    private var current = 1f
    private var presets = floatArrayOf()
    private var presetLabels = emptyArray<String>()
    private var labeledZoom = Float.NaN
    private var zoomLabel = ""

    private var spread = 0f
    private var spreadAnimator: ValueAnimator? = null
    private var zoomAnimator: ValueAnimator? = null
    private var shownFraction = 0f
    private var shownAnimator: ValueAnimator? = null

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var span = 1f
    private var drawnKey = 0f

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastT = 0f
    private var cursor = 0f
    private var scrubbing = false
    private var snapped = -1

    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = AndroidUtilities.bold()
    }
    private val rect = RectF()

    private val collapse = Runnable { setSpread(false) }

    private val follow = ViewTreeObserver.OnPreDrawListener {
        if (visibility == VISIBLE && circleKey() != drawnKey) invalidate()
        true
    }

    init {
        visibility = GONE
        contentDescription = LocaleController.getString(R.string.InuRoundRecorderZoomSlider)
    }

    fun attach(minRatio: Float, maxRatio: Float, frontFacing: Boolean, ratio: Float) {
        if (minRatio <= 0f || maxRatio <= minRatio * 1.01f) {
            release()
            show(false)
            return
        }
        zoomAnimator?.cancel()
        low = minRatio
        high = maxRatio
        unit = if (frontFacing) minRatio else 1f
        presets = buildPresets(frontFacing)
        presetLabels = Array(presets.size) { label(presets[it], false) }
        current = (if (ratio.isNaN()) 1f else ratio).coerceIn(low, high)
        isAttachedToLens = true
        invalidate()
    }

    fun release() {
        isAttachedToLens = false
        scrubbing = false
        removeCallbacks(collapse)
        zoomAnimator?.cancel()
        spreadAnimator?.cancel()
        spread = 0f
    }

    fun show(visible: Boolean) {
        val target = if (visible && isAttachedToLens) 1f else 0f
        shownAnimator?.cancel()
        if (target > 0f) visibility = VISIBLE
        shownAnimator = ValueAnimator.ofFloat(shownFraction, target).apply {
            duration = 180
            addUpdateListener {
                shownFraction = it.animatedValue as Float
                if (target == 0f && shownFraction <= 0f) visibility = GONE
                invalidate()
            }
            start()
        }
    }

    fun scaleBy(factor: Float) {
        if (!isAttachedToLens || factor <= 0f || factor.isNaN()) return
        zoomAnimator?.cancel()
        setRatio(current * factor)
    }

    private fun setRatio(ratio: Float) {
        val next = ratio.coerceIn(low, high)
        if (next == current) return
        current = next
        sink?.invoke(next)
        invalidate()
    }

    private fun glideTo(ratio: Float) {
        zoomAnimator?.cancel()
        val from = ln(current)
        val to = ln(ratio.coerceIn(low, high))
        zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320
            interpolator = CubicBezierInterpolator.EASE_OUT_QUINT
            addUpdateListener { setRatio(exp(from + (to - from) * it.animatedValue as Float)) }
            start()
        }
    }

    private fun setSpread(open: Boolean) {
        removeCallbacks(collapse)
        spreadAnimator?.cancel()
        spreadAnimator = ValueAnimator.ofFloat(spread, if (open) 1f else 0f).apply {
            duration = 260
            interpolator = SpringMotion.select(CubicBezierInterpolator.EASE_OUT_QUINT)
            addUpdateListener {
                spread = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun buildPresets(frontFacing: Boolean): FloatArray {
        val out = ArrayList<Float>(4)
        if (frontFacing) {
            out.add(low)
            if (low * 2f <= high * 1.001f) out.add(low * 2f)
        } else {
            if (low < 0.95f) out.add(low)
            if (1f in low..high) out.add(1f)
            if (2f <= high * 1.001f) out.add(2f)
            val far = if (high >= 5f) 5f else if (high >= 3f) 3f else 0f
            if (far > 0f) out.add(far)
            if (out.isEmpty()) out.add(low)
        }
        return out.toFloatArray()
    }

    private fun circleKey(): Float =
        circle.left + circle.translationX + (circle.top + circle.translationY) * 3f +
            circle.width * circle.scaleX * 7f + circle.alpha * 11f

    private fun measureArc() {
        val half = circle.width / 2f
        cx = circle.left + circle.translationX + half
        cy = circle.top + circle.translationY + circle.height / 2f
        val inner = (half - dp(14f)) * circle.scaleX
        val room = height - cy - dpf2(BAND / 2f + 4f)
        radius = max(min(inner + dpf2(34f), room), inner - dpf2(24f)).coerceAtLeast(1f)
        span = min(dpf2(ARC_LENGTH) / radius, MAX_SPAN)
    }

    private fun along(length: Float): Float = length / (radius * span)

    private fun chipPosition(index: Int): Float = 0.5f + (index - (presets.size - 1) / 2f) * along(dpf2(CHIP_GAP))

    private fun positionOf(ratio: Float): Float =
        if (high <= low) 0f else (ln(ratio / low) / ln(high / low)).coerceIn(0f, 1f)

    private fun ratioAt(position: Float): Float = low * exp(ln(high / low) * position.coerceIn(0f, 1f))

    private fun angleAt(t: Float): Float = (PI / 2).toFloat() + span / 2f - t * span

    private fun xAt(t: Float, r: Float): Float = cx + r * cos(angleAt(t))

    private fun yAt(t: Float, r: Float): Float = cy + r * sin(angleAt(t))

    private fun positionAt(x: Float, y: Float): Float =
        ((PI / 2).toFloat() + span / 2f - atan2(y - cy, x - cx)) / span

    private fun degrees(radians: Float): Float = Math.toDegrees(radians.toDouble()).toFloat()

    private fun label(ratio: Float, suffix: Boolean): String {
        val shown = ratio / unit
        if (suffix && shown == labeledZoom) return zoomLabel
        val whole = shown.roundToInt()
        val text = if (abs(shown - whole) < 0.05f && whole >= 1) {
            "$whole"
        } else {
            String.format(Locale.US, "%.1f", shown).removePrefix("0")
        }
        if (!suffix) return text
        labeledZoom = shown
        zoomLabel = "$text×"
        return zoomLabel
    }

    private fun nearestPreset(ratio: Float): Int =
        presets.indices.minByOrNull { abs(ln(ratio / presets[it])) } ?: -1

    override fun onDraw(canvas: Canvas) {
        drawnKey = circleKey()
        if (presets.isEmpty()) return
        val alpha = shownFraction * circle.alpha
        if (alpha <= 0.01f) return
        measureArc()

        val content = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider)
        val surface = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider)
        val accent = if (ColorUtils.calculateLuminance(surface) > 0.5) ACCENT_ON_LIGHT else ACCENT

        val compactStart = chipPosition(0)
        val compactEnd = chipPosition(presets.size - 1)
        val start = compactStart + (-0.02f - compactStart) * spread
        val end = compactEnd + (1.02f - compactEnd) * spread
        rect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        bandPaint.strokeWidth = dpf2(BAND)
        bandPaint.color = ColorUtils.setAlphaComponent(surface, (0xB0 * alpha).toInt())
        canvas.drawArc(rect, degrees(angleAt(end)), degrees((end - start) * span), false, bandPaint)

        val compact = (1f - spread) * alpha
        if (compact > 0.01f) drawChips(canvas, content, compact)
        if (spread > 0.01f) drawRuler(canvas, content, accent, spread * alpha)
    }

    private fun drawChips(canvas: Canvas, content: Int, alpha: Float) {
        val active = nearestPreset(current)
        for (i in presets.indices) {
            val t = chipPosition(i)
            val x = xAt(t, radius)
            val y = yAt(t, radius)
            val on = i == active
            val text = if (!on) {
                presetLabels[i]
            } else {
                label(if (abs(current - presets[i]) < presets[i] * 0.02f) presets[i] else current, true)
            }
            if (on) {
                fillPaint.color = ColorUtils.setAlphaComponent(0xFF000000.toInt(), (0x8C * alpha).toInt())
                canvas.drawCircle(x, y, dpf2(17f), fillPaint)
            }
            textPaint.textSize = dpf2(if (on) 13f else 12f)
            textPaint.color = ColorUtils.setAlphaComponent(if (on) ACCENT else content, (255 * alpha).toInt())
            canvas.drawText(text, x, y + textPaint.textSize * 0.36f, textPaint)
        }
    }

    private fun drawRuler(canvas: Canvas, content: Int, accent: Int, alpha: Float) {
        val a = (255 * alpha).toInt()
        linePaint.strokeWidth = dpf2(1.2f)
        linePaint.color = ColorUtils.setAlphaComponent(content, (110 * alpha).toInt())
        for (i in 0..TICKS) {
            val t = i / TICKS.toFloat()
            val inner = radius - dpf2(6f)
            val outer = radius + dpf2(6f)
            canvas.drawLine(xAt(t, inner), yAt(t, inner), xAt(t, outer), yAt(t, outer), linePaint)
        }

        textPaint.textSize = dpf2(10f)
        textPaint.color = ColorUtils.setAlphaComponent(0xFFFFFFFF.toInt(), (190 * alpha).toInt())
        textPaint.setShadowLayer(dpf2(3f), 0f, 0f, ColorUtils.setAlphaComponent(0xFF000000.toInt(), (160 * alpha).toInt()))
        for (i in presets.indices) {
            val t = positionOf(presets[i])
            val r = radius + dpf2(28f)
            canvas.drawText(presetLabels[i], xAt(t, r), yAt(t, r) + dpf2(4f), textPaint)
        }
        textPaint.clearShadowLayer()

        val t = positionOf(current)
        linePaint.strokeWidth = dpf2(3f)
        linePaint.color = ColorUtils.setAlphaComponent(accent, a)
        val inner = radius - dpf2(12f)
        val outer = radius + dpf2(12f)
        canvas.drawLine(xAt(t, inner), yAt(t, inner), xAt(t, outer), yAt(t, outer), linePaint)

        val r = radius + dpf2(50f)
        val x = xAt(t, r)
        val y = min(yAt(t, r), height - dpf2(14f))
        rect.set(x - dpf2(23f), y - dpf2(12f), x + dpf2(23f), y + dpf2(12f))
        fillPaint.color = ColorUtils.setAlphaComponent(0xFF000000.toInt(), (0xA6 * alpha).toInt())
        canvas.drawRoundRect(rect, dpf2(12f), dpf2(12f), fillPaint)
        textPaint.textSize = dpf2(13f)
        textPaint.color = ColorUtils.setAlphaComponent(ACCENT, a)
        canvas.drawText(label(current, true), x, y + dpf2(5f), textPaint)
    }

    private fun isOnBand(x: Float, y: Float): Boolean {
        measureArc()
        if (abs(hypot(x - cx, y - cy) - radius) > dpf2(28f)) return false
        val pad = along(dpf2(24f))
        val t = positionAt(x, y)
        return if (spread > 0.5f) t in -pad..1f + pad
        else t in chipPosition(0) - pad..chipPosition(presets.size - 1) + pad
    }

    private fun beginScrub(x: Float, y: Float) {
        scrubbing = true
        zoomAnimator?.cancel()
        lastT = positionAt(x, y)
        cursor = positionOf(current)
        snapped = -1
        setSpread(true)
        haptic()
    }

    private fun scrub(x: Float, y: Float) {
        val t = positionAt(x, y)
        cursor = (cursor + t - lastT).coerceIn(0f, 1f)
        lastT = t
        val zone = along(dpf2(5f))
        val hit = presets.indices.firstOrNull { abs(positionOf(presets[it]) - cursor) < zone } ?: -1
        if (hit >= 0 && hit != snapped) haptic()
        snapped = hit
        setRatio(if (hit >= 0) presets[hit] else ratioAt(cursor))
    }

    private fun tapAt(x: Float, y: Float) {
        if (spread > 0.5f) return
        val t = positionAt(x, y)
        val index = presets.indices.minByOrNull { abs(chipPosition(it) - t) } ?: return
        haptic()
        glideTo(presets[index])
    }

    private fun haptic() {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isAttachedToLens || shownFraction < 0.5f || !isOnBand(event.x, event.y)) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(collapse)
                downX = event.x
                downY = event.y
                scrubbing = false
                if (spread > 0.5f) beginScrub(event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isAttachedToLens) return true
                if (scrubbing) scrub(event.x, event.y)
                else if (hypot(event.x - downX, event.y - downY) > slop) beginScrub(event.x, event.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isAttachedToLens && !scrubbing && event.actionMasked == MotionEvent.ACTION_UP) tapAt(event.x, event.y)
                scrubbing = false
                if (spread > 0f) postDelayed(collapse, COLLAPSE_DELAY)
            }
        }
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(follow)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(follow)
        removeCallbacks(collapse)
        zoomAnimator?.cancel()
        spreadAnimator?.cancel()
        shownAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val BAND = 38f
        const val ARC_LENGTH = 236f
        const val MAX_SPAN = 1.75f
        const val CHIP_GAP = 54f
        const val TICKS = 36
        const val COLLAPSE_DELAY = 1200L
        const val ACCENT = 0xFFFFD05A.toInt()
        const val ACCENT_ON_LIGHT = 0xFFC98A00.toInt()
    }
}
