package desu.inugram.helpers.chat

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import desu.inugram.InuConfig
import desu.inugram.helpers.theme.SpringMotion
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.ui.ActionBar.ActionBarPopupWindow
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.Components.ChatScrimPopupContainerLayout
import org.telegram.ui.Components.ReactionsContainerLayout
import org.telegram.ui.Components.inset.WindowInsetsProvider

object MessageMenuPreviewHelper {
    private const val MIN_MENU_HEIGHT_DP = 56f

    @JvmStatic
    fun create(
        context: Context,
        cell: ChatMessageCell,
        menu: ChatScrimPopupContainerLayout,
        reactions: ReactionsContainerLayout?,
        listWidth: Int,
        availableHeight: Int,
        dismiss: Runnable,
    ): Column? {
        if (!InuConfig.IOS_MESSAGE_MENU.value) return null
        if (cell.messageObject == null || listWidth <= dp(28f)) return null
        val attachedReactions = reactions?.takeIf { it.parent != null }
        val children = (0 until menu.childCount).map { menu.getChildAt(it) }
        val card = children.firstOrNull { it is ActionBarPopupWindow.ActionBarPopupWindowLayout }
            ?: children.firstOrNull { it !== attachedReactions && it !== menu.bottomView } ?: return null
        val reactionsInset = attachedReactions?.let { MessageMenuOverlay.reactionBarHeight(it) + dp(4f) } ?: 0
        val minMenuHeight = dp(MIN_MENU_HEIGHT_DP) + measureInfoHeight(menu, menuWidthSpec(listWidth))
        if (availableHeight < reactionsInset + minMenuHeight) return null
        return Column(context, cell, menu, card, attachedReactions, dismiss)
    }

    private fun menuWidthSpec(listWidth: Int): Int =
        View.MeasureSpec.makeMeasureSpec((listWidth - dp(12f)).coerceAtLeast(1), View.MeasureSpec.AT_MOST)

    private fun measureInfoHeight(menu: ChatScrimPopupContainerLayout, widthSpec: Int): Int {
        val info = menu.bottomView ?: return 0
        if (info.parent !== menu) return 0
        info.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val params = info.layoutParams as? ViewGroup.MarginLayoutParams
        return (info.measuredHeight + (params?.topMargin ?: 0) + (params?.bottomMargin ?: 0)).coerceAtLeast(0)
    }

    class Column(
        context: Context,
        private val cell: ChatMessageCell,
        private val menu: ChatScrimPopupContainerLayout,
        private val card: View,
        private val reactions: ReactionsContainerLayout?,
        private val dismiss: Runnable,
    ) {
        private var shift = 0f
        private var progress = 1f
        private var scroll = 0f
        private var minScroll = 0f
        private var viewTop = 0f
        private var viewBottom = 0f
        private var postHeight = 0f
        private var postLeft = 0f
        private var postRight = 0f
        private var originalTop = 0f
        private lateinit var content: View
        private lateinit var list: View
        private lateinit var insets: WindowInsetsProvider
        private var viewportTop = 0f
        private var viewportBottom = 0f
        private var viewportWidth = 0
        private val location = IntArray(2)
        private val position = IntArray(2)
        private val popupLayout = card as? ActionBarPopupWindow.ActionBarPopupWindowLayout

        init {
            card.minimumWidth = dp(240f)
            for (i in 0 until menu.childCount) {
                (menu.getChildAt(i).layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                    it.marginStart = 0
                    it.marginEnd = 0
                    it.leftMargin = 0
                    it.rightMargin = 0
                }
            }
            if (reactions != null) {
                (reactions.parent as? ViewGroup)?.removeView(reactions)
                menu.setReactionsLayout(null)
            }
        }

        val view = MessageMenuOverlay(context, menu, reactions, object : MessageMenuOverlay.Listener {
            override fun contains(screenX: Float, screenY: Float): Boolean {
                content.getLocationOnScreen(location)
                val x = screenX - location[0]
                val y = screenY - location[1]
                val top = originalTop + shift * progress
                if (minScroll < 0f && (y < viewTop * progress || y >= clipBottom())) return false
                return x >= postLeft && x <= postRight && y >= top && y < top + postHeight
            }

            override fun canScroll() = minScroll < 0f

            override fun canScrollColumn(delta: Float) = if (delta < 0f) scroll > minScroll else scroll < 0f

            override fun scroll(delta: Float) = scrollBy(delta)

            override fun measureColumn() = place()

            override fun dismiss() = dismiss.run()
        })

        private var closing = false
        private var enterScale: ObjectAnimator? = null

        fun updatePreview(value: Float) {
            progress = if (value.isFinite()) value.coerceIn(0f, 1f) else 1f
            view.setMenuTranslation(scroll, shift * (progress - 1f))
        }

        private fun clipBottom() = content.height + (viewBottom - content.height) * progress

        fun applyPreview(canvas: Canvas) {
            if (minScroll < 0f) {
                canvas.clipRect(0f, viewTop * progress, content.width.toFloat(), clipBottom())
            }
            canvas.translate(0f, shift * progress)
        }

        fun close(done: Runnable): Boolean {
            if (closing) return true
            closing = true
            enterScale?.cancel()
            val animation = view.animate().alpha(0f).setDuration(150)
            if (SpringMotion.menuEnabled()) animation.setInterpolator(SpringMotion.CURVE)
            animation.setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = done.run()
            }).start()
            return true
        }

        private fun scrollBy(delta: Float) {
            if (minScroll >= 0f) return
            applyScroll((scroll + delta).coerceIn(minScroll, 0f))
        }

        private fun applyScroll(value: Float) {
            scroll = value
            shift = viewTop + scroll - originalTop
            updatePreview(progress)
            content.invalidate()
        }

        private val followViewport = ViewTreeObserver.OnPreDrawListener {
            if (!closing && (list.width != viewportWidth || availableBottom() != viewportBottom)) view.requestLayout()
            true
        }

        private fun availableBottom() = (content.height - insets.currentMaxBottomInset - dp(8f)).toFloat()

        fun show(
            window: ActionBarPopupWindow,
            list: View,
            content: View,
            viewportTop: Float,
            insets: WindowInsetsProvider,
        ) {
            this.content = content
            this.list = list
            this.viewportTop = viewportTop
            this.insets = insets
            if (popupLayout?.shownFromBottom == true) {
                popupLayout.swipeBack?.let { pages ->
                    pages.minimumHeight = 0
                    pages.addOnSwipeBackProgressListener { layout, target, current ->
                        if (target == 0f && current == 0f) {
                            layout.minimumHeight = 0
                        } else if (layout.minimumHeight == 0) {
                            layout.minimumHeight = layout.measuredHeight
                        }
                    }
                }
            }
            place()
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    content.viewTreeObserver.addOnPreDrawListener(followViewport)
                }

                override fun onViewDetachedFromWindow(v: View) {
                    content.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(followViewport)
                    v.removeOnAttachStateChangeListener(this)
                }
            })

            window.setAnimationStyle(0)
            window.setAnimationEnabled(false)
            window.setLayoutInScreen(true)
            window.width = ViewGroup.LayoutParams.MATCH_PARENT
            window.height = ViewGroup.LayoutParams.MATCH_PARENT
            menu.alpha = 0f
            val enter = menu.animate().alpha(1f).setDuration(180)
            if (SpringMotion.menuEnabled()) {
                enter.setInterpolator(SpringMotion.CURVE)
                enterScale = ObjectAnimator.ofPropertyValuesHolder(
                    menu,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1f),
                ).apply {
                    duration = 260L
                    interpolator = SpringMotion.SPATIAL
                    start()
                }
            }
            enter.start()
        }

        // entiny: the info box under the menu is its last child, a capped menu takes the whole height and leaves the box clipped
        private fun reserveInfoBox(menu: ChatScrimPopupContainerLayout, room: Int, widthSpec: Int) {
            val info = menu.bottomView ?: return
            if (info.parent !== menu) return
            val limit = room - measureInfoHeight(menu, widthSpec)
            for (i in 0 until menu.childCount) {
                val child = menu.getChildAt(i)
                if (child === info) continue
                val params = child.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
                if (limit > 0 && params.height != limit) params.height = limit
            }
        }

        private fun place() {
            if (!::content.isInitialized) return
            val message = cell.messageObject
            val oldScroll = scroll
            val oldMinScroll = minScroll
            viewportWidth = list.width
            viewportBottom = availableBottom()
            content.getLocationOnScreen(location)
            list.getLocationOnScreen(position)
            val listLeft = (position[0] - location[0]).toFloat()
            cell.getLocationOnScreen(position)
            val cellX = (position[0] - location[0]).toFloat()
            val cellTop = (position[1] - location[1]).toFloat()
            val cellY = cellTop + cell.paddingTop
            postLeft = cellX + cell.backgroundDrawableLeft
            postRight = cellX + cell.backgroundDrawableRight
            originalTop = cellY + cell.backgroundDrawableTop
            postHeight = maxOf(cellY + cell.backgroundDrawableBottom, cellTop + cell.measuredHeight) - originalTop
            val group = cell.currentMessagesGroup
            if (group != null) {
                var l = Float.MAX_VALUE
                var r = -Float.MAX_VALUE
                var t = Float.MAX_VALUE
                var b = -Float.MAX_VALUE
                val parent = list as ViewGroup
                for (i in 0 until parent.childCount) {
                    val c = parent.getChildAt(i) as? ChatMessageCell ?: continue
                    if (c.currentMessagesGroup !== group) continue
                    c.getLocationOnScreen(position)
                    val cx = (position[0] - location[0]).toFloat()
                    val top = (position[1] - location[1]).toFloat()
                    val cy = top + c.paddingTop
                    l = minOf(l, cx + c.backgroundDrawableLeft)
                    r = maxOf(r, cx + c.backgroundDrawableRight)
                    t = minOf(t, cy + c.backgroundDrawableTop)
                    b = maxOf(b, maxOf(cy + c.backgroundDrawableBottom, top + c.measuredHeight))
                }
                if (l <= r && t <= b) {
                    postLeft = l
                    postRight = r
                    originalTop = t
                    postHeight = b - t
                }
            }

            if (card.layoutParams.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                card.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                card.forceLayout()
            }
            menu.setMaxHeight(Math.round(viewportBottom - viewportTop).coerceAtLeast(1))
            menu.inu_setMaxHeight(0)
            val widthSpec = menuWidthSpec(viewportWidth)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            menu.measure(widthSpec, heightSpec)
            var menuWidth = menu.measuredWidth
            var menuHeight = menu.measuredHeight

            val reactionsHeight = if (reactions != null) {
                view.measureReactions((viewportWidth - dp(12f)).coerceAtLeast(1))
            } else 0
            val reactionsInset = if (reactionsHeight > 0) reactionsHeight + dp(4f) else 0

            val barBelow = reactions?.isTop == true
            viewTop = viewportTop + if (barBelow) 0 else reactionsInset
            viewBottom = viewportBottom - if (barBelow) reactionsInset else 0
            val total = postHeight + menuHeight
            val available = (viewBottom - viewTop).coerceAtLeast(1f)
            val menuAbove = reactions == null && originalTop + total > viewBottom &&
                originalTop - menuHeight >= viewTop &&
                originalTop + postHeight <= viewBottom

            if (menuAbove) {
                minScroll = 0f
                viewTop = originalTop
                scroll = 0f
            } else if (total <= available) {
                minScroll = 0f
                val columnTop = originalTop.coerceIn(viewTop, viewBottom - total)
                viewTop = columnTop
                scroll = 0f
            } else {
                val minimumMenu = minOf(menuHeight, dp(MIN_MENU_HEIGHT_DP) + measureInfoHeight(menu, widthSpec))
                val previewBudget = (available - minimumMenu).coerceAtLeast(0f)
                val visiblePost = minOf(postHeight, maxOf(available * 0.25f, dp(120f).toFloat()), previewBudget)
                val room = Math.round(available - visiblePost).coerceAtLeast(1)
                if (menuHeight > room) {
                    ChatHelper.moveQuickRowToTop()
                    menu.setMaxHeight(room)
                    reserveInfoBox(menu, room, widthSpec)
                    menu.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.AT_MOST))
                    menuWidth = menu.measuredWidth
                    menuHeight = menu.measuredHeight
                }
                minScroll = minOf(0f, available - postHeight - menuHeight)
                scroll = if (oldScroll > oldMinScroll) oldScroll.coerceIn(minScroll, 0f) else minScroll
            }
            shift = viewTop + scroll - originalTop

            val viewportLeft = listLeft + dp(6f)
            val viewportRight = listLeft + viewportWidth - dp(6f)
            val menuLeft = (if (message.isOutOwner) postRight - menuWidth + card.paddingRight else postLeft - card.paddingLeft)
                .coerceIn(viewportLeft - card.paddingLeft, maxOf(viewportLeft, viewportRight - menuWidth + card.paddingRight))

            view.setMenuPosition(
                location[0] + Math.round(menuLeft),
                location[1] + Math.round(if (menuAbove) viewTop - menuHeight else viewTop + postHeight),
                location[1] + Math.round(viewBottom),
            )
            menu.pivotX = if (message.isOutOwner) (menuWidth - card.paddingRight).toFloat() else card.paddingLeft.toFloat()
            menu.pivotY = if (menuAbove) menuHeight.toFloat() else 0f
            updatePreview(progress)
            if (reactionsHeight > 0) {
                val reactionsLeft = (if (message.isOutOwner) postRight - view.reactionsWidth else postLeft)
                    .coerceIn(viewportLeft, maxOf(viewportLeft, viewportRight - view.reactionsWidth))
                view.setReactionsPosition(
                    location[0] + Math.round(reactionsLeft),
                    location[1] + Math.round(
                        if (!barBelow) viewTop - reactionsHeight - dp(4f)
                        else if (minScroll < 0f) viewBottom + dp(4f)
                        else viewTop + postHeight + menuHeight + dp(4f),
                    ),
                )
            }
            content.invalidate()
        }
    }
}
