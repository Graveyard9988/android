package desu.inugram.helpers.chat

import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.view.View
import desu.inugram.helpers.theme.SpringMotion
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable
import kotlin.math.min
import kotlin.math.roundToInt

class IosRecordingGlass {
    private var mask: Path? = null
    private var pulse: Paint? = null
    private var progress = 0f
    private var transition: ValueAnimator? = null
    var isActive = false
        private set
    var isMerging = false
        private set

    fun enter(view: ChatActivityEnterView, set: AnimatorSet, animated: Boolean, fromPause: Boolean) {
        if (view.isStories || !IosInputHelper.isAppearance()) return
        val container = view.messageEditTextContainer ?: return
        val button = if (IosInputHelper.isButtonPlacement()) view.attachButton else view.emojiButton
        isMerging = button != null && button.parent === container && button.width > 0 &&
            (isMerging || fromPause || button.visibility == View.VISIBLE && button.alpha > 0f)
        isActive = true
        container.invalidate()
        view.recordedAudioPanel?.invalidate()
        animate(view, set, animated, 1f, 0)
    }

    fun exit(view: ChatActivityEnterView, set: AnimatorSet, animated: Boolean, delay: Long) {
        if (isActive) animate(view, set, animated, 0f, delay)
    }

    private fun animate(view: ChatActivityEnterView, set: AnimatorSet, animated: Boolean, target: Float, delay: Long) {
        transition = null
        if (!isMerging || !animated || !SpringMotion.animationsAllowed() || progress == target) {
            progress = target
            view.invalidate()
            return
        }
        val animator = ValueAnimator.ofFloat(progress, target)
        transition = animator
        animator.startDelay = delay
        animator.duration = if (target > progress) 180L else 150L
        animator.interpolator = SpringMotion.select(CubicBezierInterpolator.EASE_BOTH)
        animator.addUpdateListener {
            if (transition === it) {
                progress = it.animatedValue as Float
                view.invalidate()
            }
        }
        set.playTogether(animator)
    }

    fun finish(view: ChatActivityEnterView) {
        if (!isActive) return
        transition = null
        isActive = false
        progress = 0f
        if (isMerging) {
            isMerging = false
            view.messageEditTextContainer?.requestLayout()
            view.messageEditTextContainer?.invalidate()
            view.recordedAudioPanel?.invalidate()
        }
        view.invalidate()
    }

    fun drawPulse(canvas: Canvas, bounds: Rect, color: Int, strength: Float, amplitude: Float) {
        val level = amplitude.coerceIn(0f, 1f)
        val paint = pulse ?: Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.style = Paint.Style.STROKE
            pulse = it
        }
        val radius = min(dp(22f).toFloat(), bounds.height() * 0.5f)
        paint.color = color
        paint.strokeWidth = dpf2(1f + level * 2f)
        paint.alpha = ((42f + 185f * level) * strength * progress).roundToInt().coerceIn(0, 255)
        val inset = paint.strokeWidth / 2f
        canvas.drawRoundRect(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset,
            radius - inset, radius - inset, paint)
    }

    fun draw(
        canvas: Canvas, field: BlurredBackgroundDrawable, button: BlurredBackgroundDrawable,
        buttonRight: Int, gap: Int, right: Int, bottom: Int
    ) {
        val inset = IosInputHelper.bubbleInsetPx()
        val start = buttonRight - inset
        val end = buttonRight + gap
        val join = (start + end) / 2
        val contact = 0.3f
        if (progress < contact) {
            val t = progress / contact
            button.alpha = 255
            button.setBounds((inset * (1f - t)).roundToInt(), inset, start + ((join - start) * t).roundToInt(), bottom)
            button.draw(canvas)
            field.setBounds(end - ((end - join) * t).roundToInt(), inset, right, bottom)
            field.draw(canvas)
            return
        }
        field.setBounds(0, inset, right, bottom)
        if (progress >= 1f) {
            field.draw(canvas)
            return
        }
        val radius = min(dp(22f).toFloat(), (bottom - inset) * 0.5f)
        val depth = radius * (1f - progress) / (1f - contact)
        val x = join.toFloat()
        val top = inset.toFloat()
        val y = bottom.toFloat()
        val path = mask ?: Path().also { mask = it }
        path.rewind()
        path.moveTo(0f, top)
        notch(path, x, top, radius, depth)
        path.lineTo(right.toFloat(), top)
        path.lineTo(right.toFloat(), y)
        notch(path, x, y, -radius, -depth)
        path.lineTo(0f, y)
        path.close()
        val save = canvas.save()
        canvas.clipPath(path)
        field.draw(canvas)
        canvas.restoreToCount(save)
    }

    private fun notch(path: Path, x: Float, y: Float, radius: Float, depth: Float) {
        val shoulder = radius * 0.45f
        val neck = (radius - depth) * 0.35f
        path.lineTo(x - radius, y)
        path.cubicTo(x - shoulder, y, x - neck, y + depth, x, y + depth)
        path.cubicTo(x + neck, y + depth, x + shoulder, y, x + radius, y)
    }
}
