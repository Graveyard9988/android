package desu.inugram.helpers.theme

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.OneShotPreDrawListener
import org.telegram.ui.ActionBar.ActionBarPopupWindow.ActionBarPopupWindowLayout
import org.telegram.ui.ActionBar.ActionBarPopupWindow.GapView

object MessageMenuCards {
    private const val DURATION = 320f
    private const val CARD_DURATION = 240f
    private const val CARD_DELAY = 50f
    private const val START_SCALE = 0.6f

    private val overshoot = OvershootInterpolator(1.6f)
    private val rect = Rect()

    @JvmStatic
    fun start(content: ActionBarPopupWindowLayout) {
        if (!content.inu_cards || MenuMotionHelper.enabled) return
        apply(content, 0f)
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DURATION.toLong()
            interpolator = LinearInterpolator()
            addUpdateListener { apply(content, it.animatedValue as Float) }
        }
        // entiny: the first frame blurs the backdrop and takes long enough to swallow the start of the animation
        OneShotPreDrawListener.add(content) { content.postOnAnimation { animator.start() } }
    }

    private fun cardProgress(card: Int, time: Float): Float =
        ((time * DURATION - card * CARD_DELAY) / CARD_DURATION).coerceIn(0f, 1f)

    private fun apply(content: ActionBarPopupWindowLayout, time: Float) {
        content.inu_cardsTime = time
        var card = 0
        for (i in 0 until content.itemsCount) {
            val child = content.getItemAt(i) ?: continue
            if (child is GapView) {
                card++
                continue
            }
            child.translationY = 0f
            child.alpha = cardProgress(card, time) * if (child.isEnabled) 1f else 0.5f
        }
        content.invalidate()
    }

    /** Draws one background per block between gaps, so the gaps stay see-through. */
    @JvmStatic
    fun drawBackground(
        canvas: Canvas,
        content: ActionBarPopupWindowLayout,
        list: LinearLayout,
        background: Drawable,
        padding: Rect,
        scrollY: Int,
    ) {
        var offset = 0f
        var view: View? = list
        while (view != null && view !== content) {
            offset += view.y
            view = view.parent as? View
        }
        val viewport = list.parent as? ScrollView
        val minTop = if (viewport != null) (offset - list.y).toInt() else Int.MIN_VALUE
        val maxBottom = if (viewport != null) minTop + viewport.height else Int.MAX_VALUE
        offset -= scrollY

        var card = 0
        var top = -1
        var bottom = -1
        for (i in 0..list.childCount) {
            val child = list.getChildAt(i)
            if (child != null && child.visibility != View.VISIBLE) continue
            if (child != null && child !is GapView) {
                if (top < 0) top = child.top
                bottom = child.bottom
                continue
            }
            if (top < 0) continue
            val progress = cardProgress(card, content.inu_cardsTime)
            val cardTop = (offset + top).toInt().coerceAtLeast(minTop)
            val cardBottom = (offset + bottom).toInt().coerceAtMost(maxBottom)
            if (progress > 0f && cardTop < cardBottom) {
                rect.set(0, cardTop - padding.top, content.measuredWidth, cardBottom + padding.bottom)
                val scale = START_SCALE + (1f - START_SCALE) * overshoot.getInterpolation(progress)
                canvas.save()
                canvas.scale(scale, scale, rect.exactCenterX(), rect.exactCenterY())
                background.alpha = (255 * (progress * 2f).coerceAtMost(1f)).toInt()
                background.bounds = rect
                background.draw(canvas)
                canvas.restore()
            }
            card++
            top = -1
        }
    }
}
