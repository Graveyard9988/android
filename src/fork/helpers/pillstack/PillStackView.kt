package desu.inugram.helpers.pillstack

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import desu.inugram.InuConfig
import desu.inugram.helpers.pillstack.pills.BasePill
import desu.inugram.helpers.theme.SpringMotion
import desu.inugram.helpers.vibration.HapticFeedbackConstants
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.DialogsActivity
import kotlin.math.abs
import kotlin.math.roundToInt

class PillStackView(context: Context, val dialogs: DialogsActivity? = null) : FrameLayout(context) {
    private val pills = ArrayList<BasePill>()
    private val config = ViewConfiguration.get(context)
    private val indicator = Paint(Paint.ANTI_ALIAS_FLAG)
    private var current = 0
    private var target = -1
    private var pinned = false
    private var live: BasePill? = null
    private var progress = 0f
    private var transition: ValueAnimator? = null
    private var velocity: VelocityTracker? = null
    private var swiping = false
    private var pressedPill = false
    private var held = false
    private var startX = 0f
    private var startY = 0f
    private var onScreen = false
    private var up = false
    private var overview: AlertDialog? = null
    private val selected get() = live ?: pills.getOrNull(current)
    var onCurrentPillChanged: (() -> Unit)? = null
    var preview = false
    var maxSlotWidth = Int.MAX_VALUE

    private val hold = Runnable {
        if (pressedPill && !swiping && performLongClick()) {
            held = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private val rotate = Runnable {
        if (!canRotate()) return@Runnable
        up = true
        target = (current + 1) % pills.size
        settle(true, manual = false)
    }

    init {
        isClickable = true
        isLongClickable = true
        isFocusable = true
    }

    fun getPillsCount() = pills.size
    fun getCurrentPillId() = pills.getOrNull(current)?.getPillId()
    fun isPinned() = pinned

    fun bind(entries: List<BasePill>, preferred: Int?, pin: Int?) {
        clearPills()
        pills.addAll(entries)
        current = pills.indexOfFirst { it.getPillId() == (pin ?: preferred) }.coerceAtLeast(0)
        pinned = pin != null && getCurrentPillId() == pin
        for ((index, pill) in pills.withIndex()) {
            pill.visibility = if (index == current) VISIBLE else GONE
            pill.setCompactMode(InuConfig.PILL_STACK_COMPACT.value)
            addView(pill)
        }
        activate()
    }

    fun clearPills() {
        overview?.dismiss()
        resetGesture()
        stopTransition()
        deactivate()
        live = null
        pills.clear()
        removeAllViews()
        current = 0
    }

    fun setLivePill(pill: BasePill?) {
        if (live === pill) return
        overview?.dismiss()
        resetGesture()
        stopTransition()
        deactivate()
        live?.let { removeView(it) }
        live = pill
        if (pill != null) {
            pill.setCompactMode(InuConfig.PILL_STACK_COMPACT.value)
            addView(pill)
        }
        activate()
    }

    private fun deactivate() {
        removeCallbacks(rotate)
        selected?.let {
            it.onStackVisibilityChanged(false)
            it.onPillUnselected()
            it.visibility = GONE
        }
    }

    private fun activate() {
        val pill = selected
        if (pill == null) {
            contentDescription = null
            return
        }
        pill.visibility = VISIBLE
        pill.onPillSelected()
        pill.onStackVisibilityChanged(onScreen)
        contentDescription = PillRegistry.title(pill.getPillId()) ?: pill.contentDescription
        schedule()
    }

    private fun select(index: Int, persist: Boolean) {
        if (index !in pills.indices || index == current || live != null || pinned) return
        deactivate()
        current = index
        activate()
        if (persist) onCurrentPillChanged?.invoke()
    }

    private fun canRotate() = onScreen && hasWindowFocus() && !preview && !pinned && live == null && pills.size > 1 &&
        !pressedPill && !swiping && transition == null && overview == null && InuConfig.PILL_STACK_ROTATE.value > 0

    private fun schedule() {
        removeCallbacks(rotate)
        if (canRotate()) postDelayed(rotate, InuConfig.PILL_STACK_ROTATE.value.coerceIn(3, 3600) * 1000L)
    }

    fun updateColors() {
        for (pill in pills) pill.updateColors()
        live?.updateColors()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        setOnScreen(isVisible)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) schedule() else removeCallbacks(rotate)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (Build.VERSION.SDK_INT < 24 && isAttachedToWindow) setOnScreen(isShown && windowVisibility == VISIBLE)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (Build.VERSION.SDK_INT < 24) setOnScreen(isShown && visibility == VISIBLE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        setOnScreen(isShown && windowVisibility == VISIBLE)
    }

    override fun onDetachedFromWindow() {
        setOnScreen(false)
        super.onDetachedFromWindow()
    }

    private fun setOnScreen(visible: Boolean) {
        if (onScreen == visible) return
        onScreen = visible
        if (!visible) {
            overview?.dismiss()
            resetGesture()
            stopTransition()
        }
        selected?.onStackVisibilityChanged(visible)
        schedule()
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (!preview) selected?.onPillClicked()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val pill = selected ?: return
        val value = pill.displayText().toString()
        info.contentDescription = listOfNotNull(PillRegistry.title(pill.getPillId()), value)
            .filter { it.isNotBlank() }.distinct().joinToString(", ")
        if (pinned || live != null || pills.size < 2) return
        info.isScrollable = true
        if (adjacent(true) >= 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (adjacent(false) >= 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action != AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && action != AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            return super.performAccessibilityAction(action, arguments)
        }
        if (pinned || live != null || pills.size < 2) return false
        val index = adjacent(action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        if (index < 0) return false
        stopTransition()
        select(index, true)
        return true
    }

    override fun performLongClick(): Boolean {
        val active = selected ?: return false
        if (preview) return false
        if (!InuConfig.PILL_STACK_OVERVIEW.value || live != null || pills.size < 2 || pinned) return active.onPillLongClicked()
        val entries = pills.toList()
        val labels = entries.map {
            val title = PillRegistry.title(it.getPillId()).orEmpty()
            val value = it.displayText().toString()
            if (value.isBlank() || value == title) title else "$title  ·  $value"
        } + LocaleController.getString(R.string.InuPillActions)
        removeCallbacks(rotate)
        val dialog = AlertDialog.Builder(context, active.resourcesProvider)
            .setTitle(LocaleController.getString(R.string.InuPillStack))
            .setItems(labels.toTypedArray()) { _, i ->
                if (!isAttachedToWindow || selected !== active) return@setItems
                if (i == entries.size) active.onPillLongClicked()
                else if (entries.getOrNull(i) === pills.getOrNull(i)) select(i, true)
            }.create()
        overview = dialog
        dialog.setOnDismissListener {
            if (overview === dialog) {
                overview = null
                schedule()
            }
        }
        dialog.show()
        return true
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = selected != null

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pill = selected ?: return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            resetGesture()
            stopTransition()
            removeCallbacks(rotate)
            startX = event.rawX
            startY = event.rawY
            pressedPill = true
            pill.isPressed = true
            pill.drawableHotspotChanged(event.x, event.y)
            velocity = VelocityTracker.obtain().also { it.addMovement(event) }
            postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        val tracker = velocity ?: return false
        tracker.addMovement(event)
        val dy = event.rawY - startY
        val dx = event.rawX - startX
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (pressedPill && !held && (abs(dx) > config.scaledTouchSlop || abs(dy) > config.scaledTouchSlop)) {
                    pressedPill = false
                    pill.isPressed = false
                    removeCallbacks(hold)
                    swiping = abs(dy) > abs(dx) && pills.size > 1 && !pinned && live == null
                    if (!swiping) parent?.requestDisallowInterceptTouchEvent(false)
                }
                if (swiping) move(dy)
            }
            MotionEvent.ACTION_UP -> {
                val click = pressedPill && !held && abs(dx) <= config.scaledTouchSlop && abs(dy) <= config.scaledTouchSlop
                val drag = swiping || (pressedPill && !held && abs(dy) > config.scaledTouchSlop && abs(dy) > abs(dx) &&
                    pills.size > 1 && !pinned && live == null)
                if (drag) move(dy)
                tracker.computeCurrentVelocity(1000, config.scaledMaximumFlingVelocity.toFloat())
                val fling = tracker.yVelocity * (if (up) -1 else 1)
                resetGesture()
                if (drag) settle(target >= 0 && (progress >= 0.25f || fling > config.scaledMinimumFlingVelocity))
                else if (click) performClick()
                schedule()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                val drag = swiping
                resetGesture()
                if (drag) settle(false) else schedule()
            }
        }
        return true
    }

    private fun resetGesture() {
        removeCallbacks(hold)
        velocity?.recycle()
        velocity = null
        selected?.isPressed = false
        if (pressedPill || swiping) parent?.requestDisallowInterceptTouchEvent(false)
        pressedPill = false
        swiping = false
        held = false
    }

    private fun adjacent(forward: Boolean): Int {
        val next = current + if (forward) 1 else -1
        return when {
            next in pills.indices -> next
            InuConfig.PILL_STACK_INFINITE_SCROLL.value -> (next + pills.size) % pills.size
            else -> -1
        }
    }

    private fun move(dy: Float) {
        up = dy < 0
        val index = adjacent(up)
        if (index != target) pills.getOrNull(target)?.visibility = GONE
        target = index
        val distance = (abs(dy) - config.scaledTouchSlop).coerceAtLeast(0f) / height.coerceAtLeast(1)
        applyProgress(if (target >= 0) distance.coerceAtMost(1f) else distance)
    }

    private fun applyProgress(value: Float) {
        progress = value.coerceAtLeast(0f)
        val active = pills.getOrNull(current) ?: return
        val next = pills.getOrNull(target)
        val fraction = if (next == null) 0f else progress.coerceAtMost(1f)
        val offset = (if (up) -height else height).toFloat()
        active.translationY = offset * if (next == null) (1f - 1f / (1f + 0.18f * progress)) else fraction
        active.alpha = 1f - fraction
        active.scaleX = 1f - 0.2f * fraction
        active.scaleY = active.scaleX
        if (next != null) {
            next.visibility = VISIBLE
            next.translationY = -offset * (1f - fraction)
            next.alpha = fraction
            next.scaleX = 0.8f + 0.2f * fraction
            next.scaleY = next.scaleX
            requestLayout()
        }
        invalidate()
    }

    private fun settle(commit: Boolean, manual: Boolean = true) {
        val animator = ValueAnimator.ofFloat(progress, if (commit) 1f else 0f)
        transition = animator
        animator.duration = if (commit) 250 else 180
        animator.interpolator = SpringMotion.select(CubicBezierInterpolator.EASE_OUT_QUINT)
        animator.addUpdateListener { applyProgress(it.animatedValue as Float) }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (transition !== animation) return
                val index = target
                transition = null
                stopTransition()
                if (commit) select(index, manual)
                schedule()
            }
        })
        animator.start()
    }

    private fun stopTransition() {
        val running = transition
        transition = null
        running?.cancel()
        if (target >= 0 || progress != 0f) {
            for ((i, pill) in pills.withIndex()) {
                pill.translationY = 0f
                pill.alpha = 1f
                pill.scaleX = 1f
                pill.scaleY = 1f
                pill.visibility = if (live == null && i == current) VISIBLE else GONE
            }
        }
        target = -1
        progress = 0f
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val capped = if (maxSlotWidth < Int.MAX_VALUE && (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED ||
            MeasureSpec.getSize(widthMeasureSpec) > maxSlotWidth))
            MeasureSpec.makeMeasureSpec(maxSlotWidth, MeasureSpec.AT_MOST) else widthMeasureSpec
        super.onMeasure(capped, heightMeasureSpec)
        val next = pills.getOrNull(target) ?: return
        val active = pills.getOrNull(current) ?: return
        val width = AndroidUtilities.lerp(active.measuredWidth.toFloat(), next.measuredWidth.toFloat(), progress.coerceAtMost(1f))
        setMeasuredDimension(resolveSize(width.roundToInt(), capped), measuredHeight)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (target < 0 || pills.size < 2 || width == 0) return
        val color = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        val radius = AndroidUtilities.dp(1f).toFloat()
        val step = (width - 2 * AndroidUtilities.dp(6f)).toFloat() / pills.size
        val y = height - AndroidUtilities.dp(2f).toFloat()
        indicator.strokeWidth = radius
        indicator.strokeCap = Paint.Cap.ROUND
        for (i in pills.indices) {
            val x = AndroidUtilities.dp(6f) + step * i
            indicator.color = Theme.multAlpha(color, if (i == (if (progress >= 0.5f) target else current)) 0.8f else 0.24f)
            canvas.drawLine(x, y, x + (step - radius).coerceAtLeast(0f), y, indicator)
        }
    }
}
