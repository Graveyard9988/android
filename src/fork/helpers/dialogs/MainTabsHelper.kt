package desu.inugram.helpers.dialogs

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import desu.inugram.InuConfig
import desu.inugram.helpers.chat.ChatHelper
import desu.inugram.helpers.icons.ScaledIconDrawable
import desu.inugram.helpers.menu.MainTabsMenuConfig
import desu.inugram.helpers.security.PasscodeHelper
import desu.inugram.helpers.theme.M3MainTabsHelper
import desu.inugram.helpers.theme.MainTabsV2Helper
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.glass.GlassTabView
import org.telegram.ui.DialogsActivity
import org.telegram.ui.LaunchActivity
import org.telegram.ui.MainTabsActivity
import org.telegram.ui.MainTabsLayout
import java.util.WeakHashMap
import kotlin.math.roundToInt
// #if PLUGINS
import desu.inugram.ui.settings.PluginsActivity
// #endif

object MainTabsHelper {
    const val MAIN_TABS_MARGIN_COMPACT: Int = 4
    const val MAIN_TABS_HEIGHT_COMPACT: Int = 48
    const val MAIN_TABS_HEIGHT_IOS: Int = 60
    const val TAB_WIDTH: Int = 76
    const val TAB_WIDTH_COMPACT: Int = 64
    const val TAB_PADDING: Int = 4
    private const val TAB_SCRIM_RADIUS = 28
    private const val TABS_INNER_PADDING: Int = 4
    private const val TABS_INNER_PADDING_IOS: Int = 6
    private const val TABS_SIDE_PADDING_EXTRA_IOS: Int = 8
    private const val MENU_ICON_SIZE_DP = 28

    @JvmStatic
    val isV2: Boolean
        get() = MainTabsV2Helper.isEnabled

    @JvmStatic
    val isCompact: Boolean
        get() = InuConfig.BOTTOM_TABS_COMPACT_MODE.value && !isV2

    @JvmStatic
    val isMaterial: Boolean
        get() = InuConfig.M3_BOTTOM_TABS.value && !isV2

    @JvmStatic
    val isIos: Boolean
        get() = InuConfig.IOS_BOTTOM_NAVIGATION_BAR.value && !isMaterial && !isV2

    @JvmStatic
    fun createTabScrimBackground(anchor: View, color: Int): Drawable {
        val radius = if (isMaterial) M3MainTabsHelper.SCRIM_RADIUS else TAB_SCRIM_RADIUS
        val bg = Theme.createRoundRectDrawable(dp(radius.toFloat()), color)
        bg.paint.setShadowLayer(dp(6f).toFloat(), 0f, dp(1f).toFloat(), Theme.multAlpha(0xFF000000.toInt(), 0.15f))
        M3MainTabsHelper.sizeScrimBackground(bg, anchor)
        return bg
    }

    @JvmStatic
    val bottomLiftDp: Int
        get() = if (isCompact && !isMaterial) InuConfig.BOTTOM_TABS_LIFT.value else 0

    @JvmStatic
    val bottomLiftPx: Int
        get() = dp(bottomLiftDp.toFloat())

    @JvmStatic
    fun getMainTabsBottomOffset(navigationBarHeight: Int): Int =
        if (isMaterial) 0 else navigationBarHeight + dp(mainTabsMargin.toFloat()) + bottomLiftPx

    @JvmStatic
    fun getMainTabsBlurHeight(navigationBarHeight: Int): Int =
        dp(mainTabsHeight.toFloat()) + if (isMaterial) navigationBarHeight else 0

    @JvmStatic
    val isHidden: Boolean
        get() = InuConfig.BOTTOM_TABS_HIDE.value

    @JvmStatic
    val isHideOnScroll: Boolean
        get() = InuConfig.BOTTOM_TABS_HIDE_ON_SCROLL.value && !isHidden

    @JvmStatic
    val showTitles: Boolean
        get() = !isCompact

    // entiny: snapshot order for process lifetime so mid-session toggle preview does not desync ViewPager and crash
    fun configuredOrder(): List<MainTabsMenuConfig.Item> =
        InuConfig.BOTTOM_TABS_ORDER.value.filter { it.item.isFeatureOn && (it.enabled || it.item == MainTabsMenuConfig.Item.CHATS) }.map { it.item }.distinct()

    private val cachedEnabledOrder: List<MainTabsMenuConfig.Item> by lazy { configuredOrder() }
    private val pagerOrder by lazy { cachedEnabledOrder.filterNot { it.isShortcut } }

    @JvmStatic
    fun enabledOrder(): List<MainTabsMenuConfig.Item> = cachedEnabledOrder

    @JvmStatic
    fun hasSearchTab(): Boolean = MainTabsMenuConfig.Item.SEARCH in cachedEnabledOrder

    @JvmStatic
    fun isSearchTabSeparate(): Boolean = hasSearchTab() && InuConfig.BOTTOM_TABS_SEARCH_SEPARATE.value && !isMaterial

    @JvmStatic
    fun setEnabled(index: Int, enabled: Boolean) {
        val type = MainTabsMenuConfig.Item.forIndex(index) ?: return
        if (type == MainTabsMenuConfig.Item.CHATS) return
        val entries = InuConfig.BOTTOM_TABS_ORDER.value
        InuConfig.BOTTOM_TABS_ORDER.value = entries.map { if (it.item == type) it.copy(enabled = enabled) else it }
    }

    @JvmStatic
    fun isEnabled(index: Int): Boolean {
        val type = MainTabsMenuConfig.Item.forIndex(index) ?: return true
        return enabledOrder().contains(type)
    }

    @JvmStatic
    fun canShowAddCallsTab(newsFeedAllowed: Boolean): Boolean =
        !isHidden && !isEnabled(MainTabsMenuConfig.Item.CALLS.index) && !newsFeedAllowed

    @JvmStatic
    fun setCallsTabVisible(visible: Boolean): Boolean {
        val index = MainTabsMenuConfig.Item.CALLS.index
        if (visible == isEnabled(index)) return false
        setEnabled(index, visible)
        return true
    }

    @JvmStatic
    fun hideTopSearchSpace(searchVisibleFactor: Float): Boolean =
        InuConfig.BOTTOM_TABS_HIDE_TOP_SEARCH.value && searchVisibleFactor <= 0.01f

    @JvmStatic
    fun hideTopSearchField(): Boolean = InuConfig.BOTTOM_TABS_HIDE_TOP_SEARCH.value

    @JvmStatic
    fun hideTopSearchItem(hasMainTabs: Boolean): Boolean =
        hasMainTabs && hasSearchTab() && InuConfig.BOTTOM_TABS_HIDE_TOP_SEARCH.value

    @JvmStatic
    fun startPosition(): Int {
        val pos = indexToPosition(InuConfig.START_TAB.value)
        return if (pos >= 0) pos else chatsPosition()
    }

    @JvmStatic
    fun chatsPosition(): Int = indexToPosition(MainTabsMenuConfig.Item.CHATS.index)

    @JvmStatic
    fun indexToPosition(index: Int): Int {
        val type = MainTabsMenuConfig.Item.forIndex(index) ?: return -1
        if (type.isShortcut) return -1
        return pagerOrder.indexOf(type)
    }

    @JvmStatic
    fun indexAtPosition(position: Int): Int = pagerOrder.getOrNull(position)?.index ?: -1

    @JvmStatic
    fun visualOrder(): IntArray {
        val enabled = enabledOrder()
        val disabled = MainTabsMenuConfig.Item.entries.filterNot { it in enabled }
        return (enabled.map { it.index } + disabled.map { it.index }).toIntArray()
    }

    @JvmStatic
    val mainTabsHeight: Int
        get() = when {
            isMaterial -> M3MainTabsHelper.barHeight
            isIos -> MAIN_TABS_HEIGHT_IOS
            isCompact -> MAIN_TABS_HEIGHT_COMPACT
            else -> DialogsActivity.MAIN_TABS_HEIGHT
        }

    @JvmStatic
    val mainTabsMargin: Int
        get() = when {
            isMaterial -> 0
            isCompact -> MAIN_TABS_MARGIN_COMPACT
            else -> DialogsActivity.MAIN_TABS_MARGIN
        }

    @JvmStatic
    val mainTabsBarHeight: Int
        get() = mainTabsHeight + mainTabsMargin * 2

    @JvmStatic
    val mainTabsHeightWithMargins: Int
        get() = mainTabsHeight + mainTabsMargin * 2 + bottomLiftDp

    @JvmStatic
    val tabsInnerPaddingVertical: Int
        get() = mainTabsMargin + if (isIos) TABS_INNER_PADDING_IOS else TABS_INNER_PADDING

    @JvmStatic
    val iosSidePaddingExtra: Int
        get() = if (isIos) dp(TABS_SIDE_PADDING_EXTRA_IOS.toFloat()) else 0

    @JvmStatic
    fun applyIosTabsLayout(tabsView: MainTabsLayout) {
        if (!isIos) return
        tabsView.inu_materialTabs = true
        tabsView.setMaxWidth(0)
    }

    @JvmStatic
    fun applyTabsLayout(tabsView: MainTabsLayout, margin: Int, widthDp: Int) {
        val paddingH = dp((margin + TAB_PADDING).toFloat())
        val paddingV = dp(tabsInnerPaddingVertical.toFloat())
        tabsView.setPadding(paddingH, paddingV, paddingH, paddingV)
        tabsView.setMaxWidth(dp(widthDp.toFloat()))
        M3MainTabsHelper.applyTabsLayout(tabsView)
        applyIosTabsLayout(tabsView)
        MainTabsV2Helper.applyTabsLayout(tabsView)
        applyWidth(tabsView)
    }

    @JvmStatic
    val fragmentsCount: Int
        get() = pagerOrder.size

    @JvmStatic
    val tabWidth: Int
        get() = if (isCompact) TAB_WIDTH_COMPACT else TAB_WIDTH

    @JvmStatic
    val tabsViewWidth: Int
        get() = tabWidth * (enabledOrder().size - if (isSearchTabSeparate()) 1 else 0) + (mainTabsMargin + TAB_PADDING) * 2

    @JvmStatic
    val hasCustomWidth: Boolean
        get() = !isMaterial && InuConfig.BOTTOM_TABS_WIDTH.value in 1..3

    @JvmStatic
    val hideFade: Boolean
        get() = InuConfig.BOTTOM_TABS_HIDE_FADE.value || ChatHelper.shouldHideFadeView()

    @JvmStatic
    fun applyWidth(layout: MainTabsLayout) {
        layout.inu_widthMode = if (hasCustomWidth) InuConfig.BOTTOM_TABS_WIDTH.value else 0
        if (hasCustomWidth) layout.setMaxWidth(0)
    }

    @JvmStatic
    fun applyCustomWidth(widthMode: Int, width: Int): Int = when (widthMode) {
        1 -> (width * 0.78f).roundToInt()
        2 -> (width * 0.90f).roundToInt()
        else -> width
    }

    @JvmStatic
    fun createTabs(context: Context, provider: Theme.ResourcesProvider?, account: Int): Array<GlassTabView> {
        val items = MainTabsMenuConfig.Item.entries
        return Array(items.size) { i -> createTab(context, provider, account, items[i]) }
    }

    @JvmStatic
    fun createTab(context: Context, provider: Theme.ResourcesProvider?, account: Int, item: MainTabsMenuConfig.Item): GlassTabView {
        val animation = when (item) {
            MainTabsMenuConfig.Item.CHATS -> GlassTabView.TabAnimation.CHATS
            MainTabsMenuConfig.Item.CONTACTS -> GlassTabView.TabAnimation.CONTACTS
            MainTabsMenuConfig.Item.SETTINGS -> GlassTabView.TabAnimation.SETTINGS
            MainTabsMenuConfig.Item.CALLS -> GlassTabView.TabAnimation.CALLS
            MainTabsMenuConfig.Item.PROFILE -> GlassTabView.TabAnimation.INU_PROFILE
            MainTabsMenuConfig.Item.FEED -> GlassTabView.TabAnimation.INU_FEED
            MainTabsMenuConfig.Item.SEARCH -> GlassTabView.TabAnimation.INU_SEARCH
            MainTabsMenuConfig.Item.SAVED -> GlassTabView.TabAnimation.INU_SAVED
            MainTabsMenuConfig.Item.ARCHIVE -> GlassTabView.TabAnimation.INU_ARCHIVE
            MainTabsMenuConfig.Item.PLUGINS -> GlassTabView.TabAnimation.INU_PLUGINS
        }
        val label = if (item == MainTabsMenuConfig.Item.CHATS) R.string.MainTabsChats else item.labelRes
        val tab = if (item == MainTabsMenuConfig.Item.PROFILE && !InuConfig.BOTTOM_TABS_HIDE_PROFILE_AVATAR.value) {
            GlassTabView.createAvatar(context, provider, account, label)
        } else {
            GlassTabView.createMainTab(context, provider, animation, label)
        }
        if (isMaterial) tab.inu_setMaterialTabs()
        if (isV2) tab.inu_setV2()
        tab.setMainTabsCompact(!showTitles)
        return tab
    }

    private val searchLongPressHandled = WeakHashMap<MainTabsActivity, Boolean>()

    @JvmStatic
    @SuppressLint("ClickableViewAccessibility")
    fun setupSearchTab(activity: MainTabsActivity, tabs: Array<GlassTabView>) {
        val tab = tabs.getOrNull(MainTabsMenuConfig.Item.SEARCH.index) ?: return
        tab.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                searchLongPressHandled[activity] = false
            }
            false
        }
        tab.setOnLongClickListener {
            searchLongPressHandled[activity] = true
            openSavedMessages(activity)
            true
        }
    }

    @JvmStatic
    fun openSavedMessages(fragment: BaseFragment) {
        fragment.presentFragment(ChatActivity(Bundle().apply {
            putLong("user_id", UserConfig.getInstance(fragment.currentAccount).clientUserId)
        }))
    }

    @JvmStatic
    fun openSearch(activity: MainTabsActivity) {
        val chatsPos = chatsPosition()
        if (activity.viewPager.currentPosition != chatsPos) {
            activity.selectTab(chatsPos, true)
            activity.viewPager.scrollToPosition(chatsPos)
        }
        activity.dialogsActivity?.searchItem?.performClick()
    }

    @JvmStatic
    fun handleTabClick(activity: MainTabsActivity, tabIndex: Int): Boolean {
        if (openShortcut(activity, tabIndex)) return true
        if (tabIndex == MainTabsMenuConfig.Item.SEARCH.index) {
            if (searchLongPressHandled.remove(activity) == true) return true
            openSearch(activity)
            return true
        }
        return false
    }

    @JvmStatic
    fun dispatchActivityResult(activity: MainTabsActivity, requestCode: Int, resultCode: Int, data: Intent?) {
        val fragment = activity.currentVisibleFragment ?: return
        if (indexAtPosition(activity.viewPager.currentPosition) == MainTabsMenuConfig.Item.PLUGINS.index) {
            fragment.onActivityResultFragment(requestCode, resultCode, data)
        }
    }

    @JvmStatic
    fun chatsBadge(account: Int): String? {
        if (InuConfig.BOTTOM_TABS_HIDE_BADGES.value || InuConfig.FOLDERS_UNREAD_COUNTER_MODE.value == InuConfig.FoldersUnreadCounterModeItem.HIDE) return null
        val count = MessagesStorage.getInstance(account).mainUnreadCount
        return if (count > 0) LocaleController.formatNumber(count.toLong(), ',') else null
    }

    @JvmStatic
    fun openShortcut(fragment: BaseFragment, index: Int): Boolean {
        when (MainTabsMenuConfig.Item.forIndex(index)) {
            MainTabsMenuConfig.Item.SAVED -> openSavedMessages(fragment)
            MainTabsMenuConfig.Item.ARCHIVE -> fragment.presentFragment(DialogsActivity(Bundle().apply { putInt("folderId", 1) }))
            else -> return false
        }
        return true
    }

    @JvmStatic
    fun createPluginsTab(): BaseFragment? {
        // #if PLUGINS
        return PluginsActivity(hasMainTabs = true)
        // #else
        return null
        // #endif
    }

    @JvmStatic
    fun openChatsLongPressMenu(fragment: MainTabsActivity, button: View): ItemOptions? {
        val raw = MessagesController.getInstance(fragment.currentAccount).dialogFilters
        val filters = FolderGroupTabs.forDisplay(fragment.currentAccount, raw)
        if (filters.size <= 1) return null

        val context = fragment.context ?: return null
        val o = ItemOptions.makeOptions(fragment, button)
        for (i in filters.indices) {
            val filter = filters[i]
            val name: String
            val emoticon: String?
            if (filter.isDefault) {
                name = getString(R.string.FilterAllChats)
                emoticon = "💬"
            } else {
                val info = FolderHelper.getTabInfo(filter)
                name = info.first
                emoticon = info.second
            }
            val index = i
            val icon = scaledIcon(context, FolderHelper.getTabIcon(emoticon)) ?: continue
            o.add(icon, name) {
                if (filters === raw) fragment.inu_openChatsAtFilter(index) else fragment.openFolder(filter.id)
            }
        }

        o.addGap()
        o.add(R.drawable.msg_saved, getString(R.string.SavedMessages)) { openShortcut(fragment, MainTabsMenuConfig.Item.SAVED.index) }
        o.add(R.drawable.msg_archive, getString(R.string.ArchivedChats)) { openShortcut(fragment, MainTabsMenuConfig.Item.ARCHIVE.index) }

        o.setBlur(true)
        o.translate(0f, -dp(4f).toFloat())
        o.setGravity(Gravity.CENTER_HORIZONTAL)
        o.setScrimViewBackground(createTabScrimBackground(button, fragment.getThemedColor(Theme.key_windowBackgroundWhite)))

        return o
    }

    private fun scaledIcon(context: Context, resId: Int): Drawable? {
        val src = ContextCompat.getDrawable(context, resId) ?: return null
        return ScaledIconDrawable(src, dp(MENU_ICON_SIZE_DP.toFloat()))
    }

    private var lastProfileTapMs = 0L

    @JvmStatic
    fun onProfileTabTap(): Boolean {
        val now = SystemClock.uptimeMillis()
        val isDoubleTap = now - lastProfileTapMs < 500
        lastProfileTapMs = now
        if (!isDoubleTap) return false
        if (!switchToNextAccount()) return false
        lastProfileTapMs = 0L
        return true
    }

    @JvmStatic
    fun switchToNextAccount(): Boolean {
        val current = UserConfig.selectedAccount
        val accounts = mutableListOf<Int>()
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (UserConfig.getInstance(a).isClientActivated && (a == current || !PasscodeHelper.isAccountHidden(a))) accounts.add(a)
        }
        if (accounts.size < 2) return false
        AccountOrderHelper.sort(accounts)
        val idx = accounts.indexOf(current)
        val target = accounts[(idx + 1) % accounts.size]
        if (target == current) return false
        LaunchActivity.instance?.switchToAccount(target, true) ?: return false
        return true
    }

    @JvmStatic
    fun resolveBulletinContainer(fragment: BaseFragment?): FrameLayout? {
        if (fragment is DialogsActivity && fragment.hasMainTabs && fragment.bulletinDelegate == null) {
            fragment.bulletinDelegate = object : Bulletin.Delegate {
                override fun getBottomOffset(tag: Int): Int {
                    return if (isHidden) 0 else dp(mainTabsHeightWithMargins.toFloat())
                }
            }
        }
        return null
    }
}
