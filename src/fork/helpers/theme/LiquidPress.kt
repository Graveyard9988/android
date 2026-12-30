package desu.inugram.helpers.theme

import android.animation.StateListAnimator
import android.graphics.Canvas
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.Components.EmojiView
import kotlin.math.abs
import kotlin.math.tanh

object LiquidPress {
    private const val SWELL = 1.16f
    private const val STRETCH = 0.1f
    private const val PULL_DP = 12f

    private var press: Press? = null

    @JvmStatic
    fun onTouch(root: ViewGroup, event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                press?.finish()
                if (!InuConfig.IOS_LIQUID_PRESS.value) return
                val view = find(root, event.rawX.toInt(), event.rawY.toInt()) ?: return
                press = Press(view, event.rawX, event.rawY)
            }
            MotionEvent.ACTION_MOVE -> press?.drag(event.rawX, event.rawY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> press?.release()
        }
    }

    // entiny: the glass under a header button is painted by its parent, so it has to follow the press by hand
    @JvmStatic
    fun follow(canvas: Canvas, view: View?, bounds: Rect) {
        if (view == null || press?.view !== view) return
        canvas.translate(view.translationX, view.translationY)
        canvas.scale(view.scaleX, view.scaleY, bounds.exactCenterX(), bounds.exactCenterY())
    }

    private fun find(view: View, x: Int, y: Int): View? {
        if (view.visibility != View.VISIBLE || view.alpha < 0.05f) return null
        // entiny: lists, the input bar and the emoji panel own their own press gestures
        if (view is RecyclerView || view is ChatActivityEnterView || view is EmojiView) return null
        val bounds = Rect()
        if (!view.getGlobalVisibleRect(bounds)) return null
        val location = IntArray(2)
        view.rootView.getLocationOnScreen(location)
        bounds.offset(location[0], location[1])
        if (!bounds.contains(x, y)) return null
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                find(view.getChildAt(i), x, y)?.let { return it }
            }
        }
        return view.takeIf { isRoundButton(it) }
    }

    private fun isRoundButton(view: View): Boolean {
        if (!view.isEnabled || (!view.isClickable && view !is ImageView)) return false
        val min = AndroidUtilities.dp(30f)
        val max = AndroidUtilities.dp(66f)
        return view.width in min..max && view.height in min..max && abs(view.width - view.height) <= AndroidUtilities.dp(10f)
    }

    private class Press(val view: View, private val downX: Float, private val downY: Float) {
        private val scaleX = view.scaleX
        private val scaleY = view.scaleY
        private val translationX = view.translationX
        private val translationY = view.translationY
        private val animator: StateListAnimator? = view.stateListAnimator
        private val clipped = ArrayList<Pair<ViewGroup, Boolean>>()
        private var released = false
        private var finished = false

        private val springs = listOf(
            spring(DynamicAnimation.SCALE_X, scaleX),
            spring(DynamicAnimation.SCALE_Y, scaleY),
            spring(DynamicAnimation.TRANSLATION_X, translationX),
            spring(DynamicAnimation.TRANSLATION_Y, translationY),
        )

        init {
            springs.forEach { spring -> spring.addUpdateListener { _, _, _ -> (view.parent as? View)?.invalidate(); (view.parent?.parent as? View)?.invalidate() } }
            view.stateListAnimator = null
            var parent = view.parent
            repeat(2) {
                val group = parent as? ViewGroup ?: return@repeat
                clipped.add(group to group.clipChildren)
                group.clipChildren = false
                parent = group.parent
            }
            springs[0].animateToFinalPosition(scaleX * SWELL)
            springs[1].animateToFinalPosition(scaleY * SWELL)
        }

        private fun spring(property: DynamicAnimation.ViewProperty, rest: Float): SpringAnimation {
            val animation = SpringAnimation(view, property)
            animation.spring = SpringForce(rest).setStiffness(500f).setDampingRatio(0.55f)
            if (property == DynamicAnimation.SCALE_X || property == DynamicAnimation.SCALE_Y) {
                animation.minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE
            }
            return animation
        }

        fun drag(x: Float, y: Float) {
            if (released) return
            val pull = AndroidUtilities.dp(PULL_DP).toFloat()
            val dx = tanh((x - downX) / (pull * 4))
            val dy = tanh((y - downY) / (pull * 4))
            val stretch = (abs(dx) - abs(dy)) * STRETCH
            springs[0].animateToFinalPosition(scaleX * SWELL * (1 + stretch))
            springs[1].animateToFinalPosition(scaleY * SWELL * (1 - stretch))
            springs[2].animateToFinalPosition(translationX + dx * pull)
            springs[3].animateToFinalPosition(translationY + dy * pull)
        }

        fun release() {
            if (released) return
            released = true
            springs[0].addEndListener { _, _, _, _ -> finish() }
            springs[0].animateToFinalPosition(scaleX)
            springs[1].animateToFinalPosition(scaleY)
            springs[2].animateToFinalPosition(translationX)
            springs[3].animateToFinalPosition(translationY)
        }

        fun finish() {
            if (finished) return
            finished = true
            released = true
            springs.forEach { it.cancel() }
            view.scaleX = scaleX
            view.scaleY = scaleY
            view.translationX = translationX
            view.translationY = translationY
            view.stateListAnimator = animator
            clipped.forEach { (group, clip) -> group.clipChildren = clip }
            if (press === this) press = null
        }
    }
}
