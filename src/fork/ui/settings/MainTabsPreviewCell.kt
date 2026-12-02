package desu.inugram.ui.settings

import android.content.Context
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.MainTabsHelper
import desu.inugram.helpers.feed.FeedHelper
import desu.inugram.helpers.menu.MainTabsMenuConfig.Item
import desu.inugram.helpers.theme.M3MainTabsHelper
import desu.inugram.helpers.theme.MainTabsV2Helper
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.glass.GlassTabView
import org.telegram.ui.MainTabsLayout

internal class MainTabsPreviewCell(
    context: Context,
    private val account: Int,
    private val provider: Theme.ResourcesProvider?,
) : FrameLayout(context), NotificationCenter.NotificationCenterDelegate {
    private val bar = object : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val current = state
            if (current != null && !current.material) {
                val separateWidth = if (current.separateSearch) dp(56f) else 0
                val availableWidth = (MeasureSpec.getSize(widthMeasureSpec) - separateWidth).coerceAtLeast(1)
                val tabCount = current.order.size - if (current.separateSearch) 1 else 0
                val normalWidth = dp((tabCount * MainTabsHelper.tabWidth + 2 * (MainTabsHelper.mainTabsMargin + MainTabsHelper.TAB_PADDING)).toFloat())
                val width = if (MainTabsHelper.hasCustomWidth) availableWidth else minOf(availableWidth, normalWidth)
                layout?.setMaxWidth(width)
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private var state: BarState? = null
    private var selection = Item.CHATS
    private var layout: MainTabsLayout? = null
    private val notifications = NotificationCenter.getInstance(account)
    private val events = intArrayOf(NotificationCenter.dialogsNeedReload, NotificationCenter.updateInterfaces)
    private var startTab = InuConfig.START_TAB.value

    private data class BarState(
        val order: List<Item>,
        val material: Boolean,
        val ios: Boolean,
        val floating: Boolean,
        val compact: Boolean,
        val titles: Boolean,
        val avatar: Boolean,
        val separateSearch: Boolean,
        val width: Int,
    )

    init {
        setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        addView(bar, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        events.forEach { notifications.addObserver(this, it) }
        refresh()
    }

    override fun onDetachedFromWindow() {
        events.forEach { notifications.removeObserver(this, it) }
        super.onDetachedFromWindow()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        refreshBadges()
    }

    fun refresh() {
        setBackgroundColor(color(Theme.key_windowBackgroundGray))

        val order = if (MainTabsHelper.isHidden) emptyList() else MainTabsHelper.configuredOrder()
        val next = BarState(
            order, MainTabsHelper.isMaterial, MainTabsHelper.isIos, MainTabsHelper.isV2, MainTabsHelper.isCompact,
            MainTabsHelper.showTitles, !InuConfig.BOTTOM_TABS_HIDE_PROFILE_AVATAR.value,
            Item.SEARCH in order && InuConfig.BOTTOM_TABS_SEARCH_SEPARATE.value && !MainTabsHelper.isMaterial,
            InuConfig.BOTTOM_TABS_WIDTH.value,
        )
        val nextStartTab = InuConfig.START_TAB.value
        if (state != next || startTab != nextStartTab) {
            val previous = state
            state = next
            if (previous == null || startTab != nextStartTab || selection !in order || (next.separateSearch && selection == Item.SEARCH)) {
                selection = order.firstOrNull { !it.isShortcut && it.index == nextStartTab } ?: Item.CHATS
            }
            startTab = nextStartTab
            renderBar(next)
        }
        val lp = bar.layoutParams as LayoutParams
        lp.width = if (next.material) LayoutHelper.MATCH_PARENT else LayoutHelper.WRAP_CONTENT
        lp.height = dp(MainTabsHelper.mainTabsBarHeight.toFloat())
        bar.layoutParams = lp
        bar.visibility = if (order.isEmpty()) GONE else VISIBLE
        refreshBadges()
    }

    private fun renderBar(state: BarState) {
        bar.removeAllViews()
        layout = null
        if (state.order.isEmpty()) return
        val tabs = MainTabsLayout(context, provider)
        layout = tabs
        val margin = MainTabsHelper.mainTabsMargin
        val vertical = dp(MainTabsHelper.tabsInnerPaddingVertical.toFloat())
        val horizontal = dp((margin + MainTabsHelper.TAB_PADDING).toFloat())
        val radius = if (state.material) 12f else MainTabsHelper.mainTabsHeight / 2f
        tabs.background = InsetDrawable(
            Theme.createRoundRectDrawable(dp(radius), color(Theme.key_windowBackgroundWhite)),
            dp(margin.toFloat()),
        )
        tabs.setPadding(horizontal, vertical, horizontal, vertical)
        M3MainTabsHelper.applyTabsLayout(tabs)
        MainTabsHelper.applyIosTabsLayout(tabs)
        MainTabsV2Helper.applyTabsLayout(tabs)
        MainTabsHelper.applyWidth(tabs)
        state.order.filterNot { state.separateSearch && it == Item.SEARCH }.forEach { item ->
            val tab = MainTabsHelper.createTab(context, provider, account, item)
            tab.tag = item
            tab.contentDescription = getString(item.labelRes)
            tab.setSelected(item == selection, false)
            tab.setOnClickListener {
                selection = item
                tabs.setTabSelected(tab, true)
                tabs.requestLayout()
            }
            tabs.addView(tab)
            tabs.setViewVisible(tab, true, false)
        }
        M3MainTabsHelper.applyTabsBar(bar)
        bar.addView(tabs, M3MainTabsHelper.tabsLayoutParams(LinearLayout.LayoutParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT)))
        if (state.separateSearch) {
            val search = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageResource(R.drawable.outline_header_search)
                setColorFilter(color(Theme.key_glass_tabUnselected))
                contentDescription = getString(R.string.Search)
            }
            search.background = Theme.createRoundRectDrawable(dp(26f), color(Theme.key_windowBackgroundWhite))
            bar.addView(search, LinearLayout.LayoutParams(dp(52f), dp(52f)).apply { marginStart = dp(4f) })
        }
    }

    private fun refreshBadges() {
        layout?.findViewWithTag<GlassTabView>(Item.CHATS)
            ?.setCounter(MainTabsHelper.chatsBadge(account), false, false)
        layout?.findViewWithTag<GlassTabView>(Item.FEED)
            ?.setCounter(FeedHelper.unreadBadge(account), false, false)
    }

    private fun color(key: Int) = Theme.getColor(key, provider)

    companion object {
        const val HEIGHT_DP = 100
    }
}
