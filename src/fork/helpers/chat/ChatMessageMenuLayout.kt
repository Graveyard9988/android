package desu.inugram.helpers.chat

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import desu.inugram.InuConfig
import desu.inugram.helpers.menu.MenuItemVisibilityHelper
import desu.inugram.helpers.menu.MessageMenuConfig
import desu.inugram.helpers.menu.reorderByMenu
// #if PLUGINS
import desu.inugram.helpers.menu.reorderByKeys
import desu.inugram.helpers.plugins.ui.PluginActions
// #endif
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.ui.ActionBar.ActionBarPopupWindow
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.ChatScrimPopupContainerLayout
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.PopupSwipeBackLayout
import org.telegram.ui.Components.ScaleStateListAnimator
import org.telegram.ui.Components.SizeNotifierFrameLayout
import java.lang.ref.WeakReference

internal object ChatMessageMenuLayout {
    private data class Row(val label: CharSequence, val option: Int, val icon: Int)

    private var bottomQuickRow: WeakReference<Pair<View, View>>? = null

    fun applyMessageMenuOrder(
        items: ArrayList<CharSequence>,
        options: ArrayList<Int>,
        icons: ArrayList<Int>,
    ) {
        val rows = ArrayList<Row>(options.size)
        for (i in options.indices) {
            val opt = options[i]
            val label = items[i]
            val icon = icons[i]
            val item = MessageMenuConfig.Item.forOption(opt)
            if (MenuItemVisibilityHelper.registerOrdered(InuConfig.MESSAGE_MENU_ITEMS, item, opt, label, icon) || item != null) {
                rows.add(Row(label, opt, icon))
            }
        }
        val entries = InuConfig.MESSAGE_MENU_ITEMS.value
        val enabledRows = reorderByMenu(rows, entries) {
            MessageMenuConfig.Item.forOption(it.option)
        }
        // #if PLUGINS
        val pluginKeys = enabledRows.mapNotNull { PluginActions.keyForOption(it.option) }
        val topKeys = ArrayList<String>(entries.size)
        val bottomKeys = ArrayList<String>()
        for (entry in entries) {
            if (!entry.enabled) continue
            if (entry.bottom) bottomKeys.add(PluginActions.builtInOrderKey(entry.item.key))
            else topKeys.add(entry.item.key)
        }
        val mainOrder = PluginActions.mainOrder(PluginActions.KIND_MESSAGE, topKeys, pluginKeys) + bottomKeys
        val ordered = reorderByKeys(enabledRows, mainOrder) { row ->
            MessageMenuConfig.Item.forOption(row.option)?.let { PluginActions.builtInOrderKey(it.key) }
                ?: PluginActions.keyForOption(row.option)?.let(PluginActions::pluginOrderKey)
        }
        // #else
        val ordered = enabledRows
        // #endif

        items.clear()
        options.clear()
        icons.clear()
        for (row in ordered) {
            items.add(row.label)
            options.add(row.option)
            icons.add(row.icon)
        }
    }

    fun extractBottomMenu(
        items: ArrayList<CharSequence>,
        options: ArrayList<Int>,
        icons: ArrayList<Int>,
    ): ArrayList<IntArray> {
        val result = ArrayList<IntArray>()
        if (!InuConfig.MESSAGE_MENU_BOTTOM_ROW.value) return result

        for (entry in InuConfig.MESSAGE_MENU_ITEMS.value) {
            if (!entry.bottom || !entry.enabled) continue
            val option = if (entry.item.isSlot) resolveSlot(entry.item, options)
            else options.firstOrNull { MessageMenuConfig.Item.forOption(it) == entry.item }
            if (option == null) {
                if (entry.item.isSlot) result.add(intArrayOf(-1, entry.item.iconRes, 0))
                continue
            }
            val index = options.indexOf(option)
            result.add(intArrayOf(option, icons[index], 1))
            items.removeAt(index)
            options.removeAt(index)
            icons.removeAt(index)
        }
        return result
    }

    private fun resolveSlot(item: MessageMenuConfig.Item, options: List<Int>): Int? = when (item) {
        MessageMenuConfig.Item.SLOT_REPLY ->
            ChatActivity.OPTION_REPLY.takeIf { it in options }
        MessageMenuConfig.Item.SLOT_COPY ->
            ChatActivity.OPTION_COPY.takeIf { it in options }
                ?: ChatHelper.OPTION_COPY_MEDIA.takeIf { it in options }
        MessageMenuConfig.Item.SLOT_DELETE ->
            ChatActivity.OPTION_DELETE.takeIf { it in options }
                ?: ChatActivity.OPTION_COPY_LINK.takeIf { it in options }
        MessageMenuConfig.Item.SLOT_EDIT_FORWARD ->
            ChatActivity.OPTION_EDIT.takeIf { it in options }
                ?: ChatActivity.OPTION_FORWARD.takeIf { it in options }
        else -> null
    }

    fun addBottomRegion(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        context: Context,
        resourcesProvider: Theme.ResourcesProvider?,
        bottom: List<IntArray>,
        viewsAdder: Runnable?,
        selectedObject: MessageObject?,
        selectedObjectGroup: MessageObject.GroupedMessages?,
    ): Boolean {
        val rowAtTop = bottom.isNotEmpty() && InuConfig.MESSAGE_MENU_QUICK_ACTIONS_TOP.value
        bottomQuickRow = null
        if ((bottom.isEmpty() || rowAtTop) && viewsAdder == null) return false

        val gap = ActionBarPopupWindow.GapView(context, resourcesProvider)
        popupLayout.addView(gap, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 8))
        if (bottom.isNotEmpty() && !rowAtTop) {
            val row = buildQuickRow(activity, popupLayout, context, resourcesProvider, bottom, selectedObject, selectedObjectGroup)
            popupLayout.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
            if (viewsAdder == null) bottomQuickRow = WeakReference(gap to row)
        }
        viewsAdder?.run()
        return true
    }

    // entiny: a height-capped menu scrolls inside, so the quick row moves up where it stays in view
    fun moveQuickRowToTop() {
        val (gap, row) = bottomQuickRow?.get() ?: return
        bottomQuickRow = null
        val list = row.parent as? LinearLayout ?: return
        if (gap.parent !== list) return
        list.removeView(row)
        list.removeView(gap)
        list.addView(gap, 0)
        list.addView(row, 0)
    }

    fun addTopRow(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        context: Context,
        resourcesProvider: Theme.ResourcesProvider?,
        bottom: List<IntArray>,
        selectedObject: MessageObject?,
        selectedObjectGroup: MessageObject.GroupedMessages?,
    ) {
        if (bottom.isEmpty() || !InuConfig.MESSAGE_MENU_QUICK_ACTIONS_TOP.value) return
        val hasFollowingGap = popupLayout.itemsCount > 1 && popupLayout.getItemAt(1) is ActionBarPopupWindow.GapView
        if (!hasFollowingGap) {
            popupLayout.inu_addViewToTop(
                ActionBarPopupWindow.GapView(context, resourcesProvider),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 8),
            )
        }
        popupLayout.inu_addViewToTop(
            buildQuickRow(activity, popupLayout, context, resourcesProvider, bottom, selectedObject, selectedObjectGroup),
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT),
        )
    }

    private fun buildQuickRow(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        context: Context,
        resourcesProvider: Theme.ResourcesProvider?,
        bottom: List<IntArray>,
        selectedObject: MessageObject?,
        selectedObjectGroup: MessageObject.GroupedMessages?,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val pad = AndroidUtilities.dp(8f)
        val options = bottom.map { it[0] }
        val iconFilter = PorterDuffColorFilter(
            Theme.getColor(Theme.key_actionBarDefaultSubmenuItemIcon, resourcesProvider),
            PorterDuff.Mode.MULTIPLY,
        )
        bottom.forEachIndexed { index, entry ->
            val (option, icon, enabled) = entry
            val button = ImageView(context).apply {
                setPadding(pad, pad, pad, pad)
                scaleType = ImageView.ScaleType.CENTER
                setImageResource(icon)
                colorFilter = iconFilter
                if (enabled == 0) {
                    alpha = 0.4f
                } else {
                    ScaleStateListAnimator.apply(this, .1f, 1.5f)
                    setOnClickListener {
                        if (!ChatHelper.onMenuOptionClick(activity, popupLayout, it, option, selectedObject, selectedObjectGroup)) {
                            activity.processSelectedOption(option)
                        }
                    }
                    setOnLongClickListener {
                        ChatHelper.onMenuOptionLongClick(activity, popupLayout, it, options, index, selectedObject, selectedObjectGroup)
                    }
                }
            }
            row.addView(button, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER, 6, 6, 6, 6))
        }
        return row
    }

    // entiny: reserve upward submenu growth room at show time so popup window does not jump frames after relayout
    fun reserveMenuRoomAbove(container: ChatScrimPopupContainerLayout, popupY: Int): Int {
        val reserve = (popupY - AndroidUtilities.statusBarHeight - AndroidUtilities.dp(8f)).coerceAtLeast(0)
        container.setPadding(container.paddingLeft, container.paddingTop + reserve, container.paddingRight, container.paddingBottom)
        return popupY - reserve
    }

    // entiny: async translate/plugin rows change height after stock's measure, and edge-to-edge contentView includes the nav bar
    fun fitClassicMessageMenu(
        container: ChatScrimPopupContainerLayout,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        contentView: SizeNotifierFrameLayout,
        chatListView: View,
        navBarBottom: Int,
        popupY: Int,
        inBubbleMode: Boolean,
        isInsideContainer: Boolean,
    ): Int {
        val topBound = when {
            inBubbleMode -> 0
            isInsideContainer -> AndroidUtilities.dp(8f)
            else -> AndroidUtilities.statusBarHeight + AndroidUtilities.dp(8f)
        }
        val visibleBottom = if (isInsideContainer) {
            val loc = IntArray(2)
            chatListView.getLocationInWindow(loc)
            minOf(loc[1] + chatListView.measuredHeight, AndroidUtilities.displaySize.y) - AndroidUtilities.dp(8f)
        } else {
            val frame = Rect()
            contentView.getWindowVisibleDisplayFrame(frame)
            val loc = IntArray(2)
            contentView.getLocationOnScreen(loc)
            val kb = contentView.measureKeyboardHeight()
            val rawBottom = if (kb > AndroidUtilities.dp(20f)) {
                val rootBottom = (contentView.rootView?.height ?: contentView.height) - loc[1] - navBarBottom
                minOf(contentView.height + kb, rootBottom)
            } else if (frame.bottom > frame.top) {
                minOf(contentView.height, frame.bottom - loc[1])
            } else {
                contentView.height - navBarBottom
            }
            rawBottom - AndroidUtilities.dp(8f)
        }
        if (visibleBottom <= topBound) return popupY

        val desiredTop = popupY + container.paddingTop
        if (container.paddingTop != 0) {
            container.setPadding(container.paddingLeft, 0, container.paddingRight, container.paddingBottom)
        }
        container.inu_setMaxHeight(0)
        popupLayout.swipeBack?.minimumHeight = 0
        (popupLayout.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            if (it.height != ViewGroup.LayoutParams.WRAP_CONTENT) it.height = ViewGroup.LayoutParams.WRAP_CONTENT
        }

        val spec = MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(1000f), MeasureSpec.AT_MOST)
        container.measure(spec, spec)
        val naturalHeight = container.measuredHeight

        var top = desiredTop
        if (top + naturalHeight > visibleBottom) {
            top = maxOf(topBound, visibleBottom - naturalHeight)
        }
        val finalPopupY = if (!inBubbleMode && !AndroidUtilities.isTablet()) {
            reserveMenuRoomAbove(container, top)
        } else {
            top
        }
        val availHeight = (visibleBottom - top).coerceAtLeast(1)
        val finalMaxHeight = (visibleBottom - finalPopupY).coerceAtLeast(1)
        container.setMaxHeight(finalMaxHeight)
        if (naturalHeight > availHeight) {
            moveQuickRowToTop()
            capPopupLayoutHeight(container, popupLayout, availHeight)
        }
        val swipeBack = popupLayout.swipeBack
        if (popupLayout.shownFromBottom && swipeBack != null) {
            container.measure(spec, MeasureSpec.makeMeasureSpec(finalMaxHeight, MeasureSpec.AT_MOST))
            swipeBack.minimumHeight = swipeBack.measuredHeight
        }
        return finalPopupY
    }

    fun shrinkMenuForIme(container: ChatScrimPopupContainerLayout, availHeight: Int) {
        val excess = container.height - availHeight
        if (excess <= 0) return
        val oldPaddingTop = container.paddingTop
        val padTrim = minOf(oldPaddingTop, excess)
        if (padTrim > 0) {
            container.setPadding(container.paddingLeft, oldPaddingTop - padTrim, container.paddingRight, container.paddingBottom)
        }
        val remainingAvail = (availHeight - container.paddingTop).coerceAtLeast(AndroidUtilities.dp(56f))
        val contentHeight = container.height - oldPaddingTop
        if (contentHeight > remainingAvail) {
            val popupLayout = (0 until container.childCount).firstNotNullOfOrNull {
                container.getChildAt(it) as? ActionBarPopupWindow.ActionBarPopupWindowLayout
            }
            if (popupLayout != null) {
                popupLayout.swipeBack?.minimumHeight = 0
                capPopupLayoutHeight(container, popupLayout, remainingAvail)
            }
        }
        container.setMaxHeight(availHeight)
        container.requestLayout()
    }

    private fun capPopupLayoutHeight(
        container: ChatScrimPopupContainerLayout,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        availHeight: Int,
    ) {
        var otherHeight = 0
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child === popupLayout || child.visibility == View.GONE) continue
            val lp = child.layoutParams as? ViewGroup.MarginLayoutParams
            otherHeight += child.measuredHeight + (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)
        }
        val popupLp = popupLayout.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val limit = (availHeight - otherHeight - popupLp.topMargin - popupLp.bottomMargin).coerceAtLeast(AndroidUtilities.dp(56f))
        if (popupLayout.measuredHeight > limit) {
            popupLp.height = limit
        }
    }

    fun reserveSubmenuRoom(
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        swipeBack: PopupSwipeBackLayout,
        submenu: LinearLayout,
    ): Int {
        val container = popupLayout.parent as? ChatScrimPopupContainerLayout ?: return 0
        val frame = Rect()
        container.getWindowVisibleDisplayFrame(frame)
        val location = IntArray(2)
        container.getLocationOnScreen(location)
        val limit = minOf(container.inu_getAvailableHeight(), frame.bottom - location[1] - AndroidUtilities.dp(8f))
        container.inu_setMaxHeight(limit)
        if (container.bottomView != null) return 0

        val spec = MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(1000f), MeasureSpec.AT_MOST)
        submenu.measure(spec, spec)
        val missing = submenu.measuredHeight - swipeBack.measuredHeight - (limit - container.measuredHeight)
        val bar = container.reactionsLayout?.takeIf { it.parent === container }
        val barBelow = bar != null && container.inu_isBelow()
        val overlapBelow = if (barBelow) missing.coerceIn(0, container.measuredHeight - popupLayout.bottom) else 0
        val overlapAbove = if (bar != null && !barBelow) (missing - overlapBelow).coerceIn(0, popupLayout.top - container.paddingTop) else 0
        val fromPadding = (missing - overlapBelow - overlapAbove).coerceIn(0, container.paddingTop)
        if (overlapBelow + overlapAbove + fromPadding == 0) return 0

        val popupParams = popupLayout.layoutParams as ViewGroup.MarginLayoutParams
        popupLayout.layoutParams = popupParams.apply {
            topMargin -= overlapAbove
            bottomMargin -= overlapBelow
        }
        if (overlapAbove + fromPadding > 0) {
            val menu = swipeBack.getChildAt(0)
            menu.layoutParams = (menu.layoutParams as ViewGroup.MarginLayoutParams).apply { topMargin += overlapAbove + fromPadding }
        }
        if (fromPadding > 0) {
            container.setPadding(container.paddingLeft, container.paddingTop - fromPadding, container.paddingRight, container.paddingBottom)
            if (bar != null && !barBelow) bar.translationY += fromPadding
        }
        return overlapBelow
    }

    fun computeSubmenuOffsetY(
        swipeBack: PopupSwipeBackLayout,
        anchorCell: View,
        submenu: LinearLayout,
    ): Int {
        var anchorY = 0f
        var v: View = anchorCell
        while (v !== swipeBack) {
            anchorY += v.y
            if (v is ScrollView) anchorY -= v.scrollY
            v = v.parent as? View ?: return 0
        }
        val spec = MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(1000f), MeasureSpec.AT_MOST)
        submenu.measure(spec, spec)
        val slack = (swipeBack.measuredHeight - submenu.measuredHeight).coerceAtLeast(0)
        val headerHeight = submenu.getChildAt(0)?.measuredHeight ?: 0
        val menuTop = (swipeBack.getChildAt(0).layoutParams as ViewGroup.MarginLayoutParams).topMargin
        return (anchorY.toInt() - headerHeight).coerceIn(minOf(menuTop, slack), slack)
    }
}
