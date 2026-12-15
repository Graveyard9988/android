package desu.inugram.helpers.chat

import android.content.Context
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.ui.Components.ReactionsContainerLayout

class MessageMenuOverlay(
    context: Context,
    private val menu: View,
    private val reactions: ReactionsContainerLayout?,
    private val listener: Listener,
) : FrameLayout(context) {
    companion object {
        fun reactionBarHeight(reactions: ReactionsContainerLayout): Int = dp(74f) + Math.round(reactions.topOffset)
    }

    interface Listener {
        fun contains(screenX: Float, screenY: Float): Boolean
        fun canScroll(): Boolean
        fun canScrollColumn(delta: Float): Boolean
        fun scroll(delta: Float)
        fun measureColumn()
        fun dismiss()
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val position = IntArray(2)
    private var menuX = 0
    private var menuY = 0
    private var menuBottom = Int.MAX_VALUE
    private var localBottom = 0
    private var reactionsX = 0
    private var reactionsY = 0
    var reactionsWidth = 0
        private set
    private var reactionsHeight = 0
    private var pointerId = -1
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var capturing = false
    private val hover = MessageMenuGestureHelper.Hover()
    private var picking = false
    private var downX = 0f
    private var downInMenu = false
    private var downInReactions = false

    init {
        addView(menu)
        reactions?.let {
            it.setPadding(dp(4f), it.paddingTop, dp(4f), it.paddingBottom)
            addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, dp(74f)))
        }
        isFocusableInTouchMode = true
        clipChildren = false
    }

    fun setMenuPosition(x: Int, y: Int, bottom: Int) {
        menuX = x
        menuY = y
        menuBottom = bottom
    }

    fun setReactionsPosition(x: Int, y: Int) {
        reactionsX = x
        reactionsY = y
    }

    fun measureReactions(availableWidth: Int): Int {
        val r = reactions ?: return 0
        reactionsWidth = availableWidth.coerceAtMost(r.totalWidth.coerceAtLeast(dp(48f))).coerceAtLeast(1)
        r.layoutParams.width = reactionsWidth
        r.layoutParams.height = reactionBarHeight(r)
        r.measure(
            MeasureSpec.makeMeasureSpec(reactionsWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(r.layoutParams.height, MeasureSpec.EXACTLY),
        )
        if (reactionsWidth > dp(16f)) r.measureHint()
        reactionsWidth = availableWidth.coerceAtMost(reactionsWidth.coerceAtLeast(r.hintTextWidth + dp(24f))).coerceAtLeast(1)
        r.layoutParams.width = reactionsWidth
        reactionsHeight = r.layoutParams.height
        r.measure(
            MeasureSpec.makeMeasureSpec(reactionsWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(reactionsHeight, MeasureSpec.EXACTLY),
        )
        return reactionsHeight
    }

    fun setMenuTranslation(scroll: Float, offset: Float) {
        menu.translationY = scroll + offset
        reactions?.translationY = offset
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
        listener.measureColumn()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        getLocationOnScreen(position)
        localBottom = menuBottom - position[1]
        var x = menuX - position[0]
        var y = menuY - position[1]
        menu.layout(x, y, x + menu.measuredWidth, y + menu.measuredHeight)
        reactions?.let {
            x = reactionsX - position[0]
            y = reactionsY - position[1]
            it.layout(x, y, x + reactionsWidth, y + reactionsHeight)
        }
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child !== menu || menu.y + menu.height <= localBottom) return super.drawChild(canvas, child, drawingTime)
        val save = canvas.save()
        canvas.clipRect(0, 0, width, localBottom)
        val drawn = super.drawChild(canvas, child, drawingTime)
        canvas.restoreToCount(save)
        return drawn
    }

    fun canPick(rawX: Float, rawY: Float): Boolean =
        rawY < menuBottom && !inReactions(rawX, rawY)

    private fun inReactions(rawX: Float, rawY: Float): Boolean {
        val bar = reactions ?: return false
        bar.getLocationOnScreen(position)
        return rawX >= position[0] && rawX < position[0] + bar.width &&
            rawY >= position[1] && rawY < position[1] + bar.height
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointerId = -1
                dragging = false
                capturing = false
                picking = false
                downX = event.x
                downY = event.y
                lastY = event.y
                downInReactions = inReactions(event.rawX, event.rawY)
                if (downInReactions) return false
                if (event.rawY >= menuBottom) return true
                downInMenu = isInMenu(event.rawX, event.rawY)
                if (listener.contains(event.rawX, event.rawY)) {
                    pointerId = event.getPointerId(0)
                    capturing = true
                    return true
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (downInReactions) return false
                val dy = event.y - downY
                val absDy = Math.abs(dy)
                if (!capturing && absDy > touchSlop) {
                    val scrollDir = if (dy < 0f) 1 else -1
                    val innerScrolls = downInMenu && scrollsUnder(menu, event.rawX, event.rawY - dy, scrollDir)
                    // entiny: hand drags to the menu's internal ScrollView once the outer column hits its limit
                    if (listener.canScroll() && (!innerScrolls || (dy < 0f && listener.canScrollColumn(dy)))) {
                        pointerId = event.getPointerId(0)
                        capturing = true
                        dragging = true
                        lastY = event.y
                        return true
                    }
                    if (downInMenu && MessageMenuGestureHelper.swipeToPick && !listener.canScroll() &&
                        absDy > Math.abs(event.x - downX) &&
                        !innerScrolls && !scrollsUnder(menu, event.rawX, event.rawY - dy, -scrollDir)
                    ) {
                        picking = true
                        return true
                    }
                }
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    private fun isInMenu(rawX: Float, rawY: Float): Boolean {
        menu.getLocationOnScreen(position)
        return rawX >= position[0] && rawX < position[0] + menu.width &&
            rawY >= position[1] && rawY < position[1] + menu.height
    }

    private fun scrollsUnder(view: View, rawX: Float, rawY: Float, direction: Int): Boolean {
        if (view.visibility != View.VISIBLE) return false
        view.getLocationOnScreen(position)
        if (rawX < position[0] || rawX >= position[0] + view.width || rawY < position[1] || rawY >= position[1] + view.height) return false
        if (view.canScrollVertically(direction)) return true
        if (view !is ViewGroup) return false
        return (0 until view.childCount).any { scrollsUnder(view.getChildAt(it), rawX, rawY, direction) }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (picking) {
            when (action) {
                MotionEvent.ACTION_MOVE -> hover.move(this, event.rawX, event.rawY)
                MotionEvent.ACTION_UP -> {
                    picking = false
                    hover.release(this, event.rawX, event.rawY)
                }

                MotionEvent.ACTION_CANCEL -> {
                    picking = false
                    hover.cancel()
                }
            }
            return true
        }
        if (pointerId < 0) {
            if (action == MotionEvent.ACTION_DOWN) listener.dismiss()
            return true
        }
        val index = event.findPointerIndex(pointerId)
        if (index < 0) {
            pointerId = -1
            return true
        }
        val y = event.getY(index)
        when (action) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && Math.abs(y - downY) > touchSlop) dragging = true
                if (dragging) listener.scroll(y - lastY)
                lastY = y
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dismissOnTap = action == MotionEvent.ACTION_UP && !dragging
                pointerId = -1
                dragging = false
                capturing = false
                if (dismissOnTap) listener.dismiss()
            }
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            listener.dismiss()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
