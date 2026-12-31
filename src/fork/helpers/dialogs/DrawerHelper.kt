@file:Suppress("DEPRECATION")

package desu.inugram.helpers.dialogs

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.menu.DialogsMenuConfig
// #if PLUGINS
import desu.inugram.helpers.plugins.ui.ActionRow
import desu.inugram.helpers.plugins.ui.ActionSurface
import desu.inugram.helpers.plugins.ui.PluginActions
import desu.inugram.ui.settings.PluginsActivity
// #endif
import desu.inugram.helpers.security.GhostHelper
import desu.inugram.helpers.theme.MonetHelper
import desu.inugram.helpers.update.UpdateHelper
import desu.inugram.ui.drawer.DrawerAccountsView
import desu.inugram.ui.drawer.DrawerLayoutAdapter
import desu.inugram.ui.drawer.DrawerProfileCell
import desu.inugram.ui.drawer.DrawerSwipeController
import desu.inugram.ui.drawer.DrawerSwitchCell
import desu.inugram.ui.drawer.DrawerThemeButton
import desu.inugram.ui.settings.GhostModeSettingsActivity
import desu.inugram.ui.settings.InuSettingsActivity
import java.util.Collections
import java.util.WeakHashMap
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.AccountFrozenAlert
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.DrawerLayoutContainer
import org.telegram.ui.ActionBar.INavigationLayout
import org.telegram.ui.ActionBar.MenuDrawable
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.CallLogActivity
import org.telegram.ui.ChannelCreateActivity
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.chat.layouts.ChatActivityFadeView
import org.telegram.ui.ContactsActivity
import org.telegram.ui.DialogsActivity
import org.telegram.ui.GroupCreateActivity
import org.telegram.ui.IUpdateLayout
import org.telegram.ui.LaunchActivity
import org.telegram.ui.MainTabsActivity
import org.telegram.ui.ProfileActivity
import org.telegram.ui.ProxyListActivity
import org.telegram.ui.SettingsActivity
import org.telegram.ui.ThemeActivity
import org.telegram.ui.UpdateLayoutWrapper

@SuppressLint("StaticFieldLeak")
object DrawerHelper {

    private var adapter: DrawerLayoutAdapter? = null
    private var sideMenu: RecyclerListView? = null
    private var sideMenuContainer: FrameLayout? = null
    private var accountsView: DrawerAccountsView? = null
    private var themeButton: DrawerThemeButton? = null
    private var drawerColumn: LinearLayout? = null
    private var drawerCard: FrameLayout? = null
    private var fadeView: ChatActivityFadeView? = null
    private var themeObserver: NotificationCenter.NotificationCenterDelegate? = null
    private var proxyObserver: NotificationCenter.NotificationCenterDelegate? = null
    private var updateLayout: IUpdateLayout? = null
    private var updateObserver: NotificationCenter.NotificationCenterDelegate? = null
    private var destroyCallbacks: android.app.Application.ActivityLifecycleCallbacks? = null
    private var observedApp: android.app.Application? = null
    private val menuDrawables = Collections.newSetFromMap(WeakHashMap<MenuDrawable, Boolean>())

    @JvmStatic
    fun setupMainFragment(activity: LaunchActivity, layout: INavigationLayout, dlc: DrawerLayoutContainer) {
        layout.addFragmentToStack(MainTabsActivity())
        if (InuConfig.NAVIGATION_DRAWER.value) setup(activity, dlc, layout)
    }

    @JvmStatic
    fun ensureSetup(layout: INavigationLayout?) {
        if (!InuConfig.NAVIGATION_DRAWER.value || layout == null) return
        val dlc = layout.drawerLayoutContainer ?: return
        if (dlc.inu_drawer == null) {
            setup(dlc.context, dlc, layout)
        } else {
            notifyDataChanged()
            refreshUpdateState()
        }
    }

    fun setEnabled(layout: INavigationLayout?, enabled: Boolean): Boolean {
        InuConfig.NAVIGATION_DRAWER.value = enabled
        if (enabled) ensureSetup(layout) else teardown(layout)
        return enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && InuConfig.DRAWER_BACK_GESTURE.value
    }

    @JvmStatic
    fun teardown(layout: INavigationLayout?) {
        val dlc = layout?.drawerLayoutContainer
        val controller = dlc?.inu_drawer
        if (controller != null) {
            controller.detach()
            dlc.inu_drawer = null
        }
        destroyCallbacks?.let { cb ->
            observedApp?.unregisterActivityLifecycleCallbacks(cb)
        }
        destroyCallbacks = null
        observedApp = null
        themeObserver?.let { obs ->
            NotificationCenter.getGlobalInstance().removeObserver(obs, NotificationCenter.didSetNewTheme)
            NotificationCenter.getGlobalInstance().removeObserver(obs, NotificationCenter.reloadInterface)
        }
        themeObserver = null
        proxyObserver?.let { obs ->
            NotificationCenter.getGlobalInstance().removeObserver(obs, NotificationCenter.proxySettingsChanged)
        }
        proxyObserver = null
        updateObserver?.let { obs ->
            val global = NotificationCenter.getGlobalInstance()
            global.removeObserver(obs, NotificationCenter.appUpdateAvailable)
            global.removeObserver(obs, NotificationCenter.appUpdateLoading)
            for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                val nc = NotificationCenter.getInstance(account)
                nc.removeObserver(obs, NotificationCenter.fileLoadProgressChanged)
                nc.removeObserver(obs, NotificationCenter.fileLoaded)
                nc.removeObserver(obs, NotificationCenter.fileLoadFailed)
            }
        }
        updateObserver = null
        adapter = null
        sideMenu = null
        sideMenuContainer = null
        accountsView = null
        themeButton = null
        drawerColumn = null
        drawerCard = null
        fadeView = null
        updateLayout = null
        menuDrawables.clear()
    }

    fun refreshUpdateState() {
        if (!InuConfig.NAVIGATION_DRAWER.value) return
        updateLayout?.updateAppUpdateViews(UserConfig.selectedAccount, false)
        applyInsets()
        refreshMenuButton(false)
    }

    @JvmStatic
    fun setup(
        context: Context,
        drawerLayoutContainer: DrawerLayoutContainer,
        actionBarLayout: INavigationLayout,
    ) {
        // #if PLUGINS
        watchGlobalActions()
        // #endif
        val sm = object : RecyclerListView(context) {
            override fun allowSelectChildAtPosition(child: View) = child !is DrawerAccountsView
        }
        val accountsAtBottom = InuConfig.DRAWER_BOTTOM_ACCOUNTS.value
        val floating = isFloating
        sm.layoutManager = LinearLayoutManager(context).apply {
            reverseLayout = accountsAtBottom && InuConfig.DRAWER_ITEMS_AT_BOTTOM.value
        }
        val accounts = DrawerAccountsView(context, drawerLayoutContainer)
        accountsView = accounts
        val newAdapter = DrawerLayoutAdapter(context, if (accountsAtBottom) null else accounts) { itemId, switchView, checked ->
            when (itemId) {
                ITEM_NIGHT_MODE -> toggleNightMode(switchView, drawerLayoutContainer)
                ITEM_GHOST -> applyGhostEnabled(checked)
                else -> applyProxyEnabled(checked)
            }
        }
        adapter = newAdapter
        sideMenu = sm
        sm.adapter = newAdapter
        (sm.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        sm.setVerticalScrollBarEnabled(false)
        sm.clipToPadding = false
        sm.setPadding(dp(12f), 0, dp(12f), 0)
        sm.setSelectorRadius(dp(24f))
        if (accountsAtBottom) {
            sm.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = updateBottomFade()
            })
        }
        applySideMenuColors(sm)

        sm.setOnItemClickListener { view, position ->
            handleItemClick(position, view, drawerLayoutContainer, actionBarLayout, newAdapter)
        }
        // #if PLUGINS
        sm.setOnItemLongClickListener { _, position ->
            val itemId = newAdapter.getId(position)
            if (itemId < PluginActions.OPTION_BASE) return@setOnItemLongClickListener false
            val row = PluginActions.rowAt(globalActionRows, itemId) ?: return@setOnItemLongClickListener false
            val dispatched = PluginActions.dispatch(row, ActionSurface.global(UserConfig.selectedAccount), true)
            if (dispatched) drawerLayoutContainer.inu_drawer?.closeDrawer(false)
            dispatched
        }
        // #endif

        val menuFrame = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                measureChild(sm, widthMeasureSpec, heightMeasureSpec)
                val width = resolveSize(sm.measuredWidth, widthMeasureSpec)
                val height = resolveSize(sm.measuredHeight, heightMeasureSpec)
                setMeasuredDimension(width, height)
                val exactW = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
                val exactH = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
                for (i in 0 until childCount) {
                    val child = getChildAt(i)
                    if (child === sm && sm.measuredWidth == width && sm.measuredHeight == height) continue
                    child.measure(exactW, exactH)
                }
            }
        }
        menuFrame.addView(sm, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val fade = ChatActivityFadeView(context)
        fade.setupColorKey(Theme.key_chats_menuBackground)
        fade.setFadeHeightTop(dp(24f))
        fadeView = fade
        menuFrame.addView(fade, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val column = object : LinearLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (!accountsAtBottom || MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.AT_MOST) {
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    return
                }
                measureChildWithMargins(accounts, widthMeasureSpec, 0, heightMeasureSpec, 0)
                val available = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom - accounts.measuredHeight
                menuFrame.measure(
                    getChildMeasureSpec(widthMeasureSpec, paddingLeft + paddingRight, ViewGroup.LayoutParams.MATCH_PARENT),
                    MeasureSpec.makeMeasureSpec(maxOf(0, available), MeasureSpec.AT_MOST),
                )
                setMeasuredDimension(
                    resolveSize(maxOf(accounts.measuredWidth, menuFrame.measuredWidth), widthMeasureSpec),
                    paddingTop + paddingBottom + accounts.measuredHeight + menuFrame.measuredHeight,
                )
            }
        }
        column.orientation = LinearLayout.VERTICAL
        column.addView(menuFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        if (accountsAtBottom) {
            column.addView(accounts, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        drawerColumn = column

        val container = FrameLayout(context)
        sideMenuContainer = container
        val card = if (floating) FrameLayout(context) else null
        drawerCard = card
        if (card != null) {
            card.clipToOutline = true
            card.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            container.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            container.setOnClickListener { drawerLayoutContainer.inu_drawer?.closeDrawer(false) }
        } else {
            container.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        applyDrawerBackground()
        if (!accountsAtBottom) {
            val buttonSize = dp(DrawerThemeButton.SIZE_DP.toFloat())
            val button = DrawerThemeButton(context, drawerLayoutContainer)
            themeButton = button
            container.addView(button, FrameLayout.LayoutParams(buttonSize, buttonSize, Gravity.LEFT or Gravity.BOTTOM))
        }
        applyInsets()
        container.setOnApplyWindowInsetsListener { _, insets ->
            applyInsets()
            insets
        }

        val width = minOf(
            dp(320f),
            minOf(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y) - dp(56f)
        )

        val lp = FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT)
        val controller = DrawerSwipeController(drawerLayoutContainer)
        drawerLayoutContainer.inu_drawer = controller
        controller.setDrawerLayout(container, column, lp, floating)
        controller.setAllowOpenDrawer(true, false)

        installThemeObserver()
        installProxyObserver()
        val activity = context as? Activity
        installUpdateLayout(activity, card ?: container)
        installDestroyHook(activity, actionBarLayout)
    }

    private fun installDestroyHook(activity: Activity?, actionBarLayout: INavigationLayout) {
        destroyCallbacks?.let { cb -> observedApp?.unregisterActivityLifecycleCallbacks(cb) }
        destroyCallbacks = null
        observedApp = null
        val app = activity?.application ?: return
        val activityRef = java.lang.ref.WeakReference(activity)
        val layoutRef = java.lang.ref.WeakReference(actionBarLayout)
        val cb = object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityDestroyed(destroyed: Activity) {
                if (destroyed === activityRef.get()) teardown(layoutRef.get())
            }
            override fun onActivityCreated(a: Activity, s: android.os.Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, s: android.os.Bundle) {}
        }
        destroyCallbacks = cb
        observedApp = app
        app.registerActivityLifecycleCallbacks(cb)
    }

    private val isFloating: Boolean
        get() = InuConfig.DRAWER_BOTTOM_ACCOUNTS.value && InuConfig.DRAWER_ITEMS_AT_BOTTOM.value && InuConfig.DRAWER_FLOATING.value

    private fun applyDrawerBackground() {
        val color = Theme.getColor(Theme.key_chats_menuBackground)
        val card = drawerCard
        if (card == null) {
            sideMenuContainer?.setBackgroundColor(color)
        } else {
            sideMenuContainer?.background = null
            card.background = Theme.createRoundRectDrawable(dp(FLOATING_CORNER_RADIUS_DP), color)
        }
    }

    private fun installUpdateLayout(
        activity: Activity?,
        parent: FrameLayout,
    ) {
        if (activity == null) return
        val wrapper = UpdateLayoutWrapper(activity)
        parent.addView(
            wrapper,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        if (drawerCard == null) {
            // entiny: UpdateLayoutWrapper only propagates padding to existing children, so re-apply on every inset dispatch
            wrapper.setOnApplyWindowInsetsListener { v, insets ->
                val bottom = insets.systemWindowInsetBottom
                if (v.paddingBottom != bottom) {
                    v.setPadding(0, 0, 0, bottom)
                    v.requestLayout()
                }
                insets
            }
            wrapper.setPadding(0, 0, 0, AndroidUtilities.navigationBarHeight)
        }

        val ul = ApplicationLoader.applicationLoaderInstance
            ?.takeUpdateLayout(activity, wrapper) ?: return
        updateLayout = ul
        applyInsets()
        ul.updateAppUpdateViews(UserConfig.selectedAccount, false)

        if (updateObserver == null) {
            val obs = NotificationCenter.NotificationCenterDelegate { id, _, args ->
                val current = updateLayout ?: return@NotificationCenterDelegate
                when (id) {
                    NotificationCenter.appUpdateAvailable -> {
                        val animated = args.getOrNull(0) as? Boolean ?: true
                        current.updateAppUpdateViews(UserConfig.selectedAccount, animated)
                        applyInsets()
                        refreshMenuButton(animated)
                    }

                    NotificationCenter.appUpdateLoading -> {
                        current.updateFileProgress(null)
                        current.updateAppUpdateViews(UserConfig.selectedAccount, true)
                        refreshMenuButton(true)
                    }

                    NotificationCenter.fileLoadProgressChanged -> {
                        val doc = SharedConfig.pendingAppUpdate?.document ?: return@NotificationCenterDelegate
                        val name = args.getOrNull(0) as? String ?: return@NotificationCenterDelegate
                        if (name != FileLoader.getAttachFileName(doc)) return@NotificationCenterDelegate
                        current.updateFileProgress(args)
                        refreshMenuButton(true)
                    }

                    NotificationCenter.fileLoaded, NotificationCenter.fileLoadFailed -> {
                        val name = args.getOrNull(0) as? String ?: return@NotificationCenterDelegate
                        val doc = SharedConfig.pendingAppUpdate?.document ?: return@NotificationCenterDelegate
                        if (name == FileLoader.getAttachFileName(doc)) {
                            current.updateAppUpdateViews(UserConfig.selectedAccount, true)
                            refreshMenuButton(true)
                        }
                    }
                }
            }
            updateObserver = obs
            val global = NotificationCenter.getGlobalInstance()
            global.addObserver(obs, NotificationCenter.appUpdateAvailable)
            global.addObserver(obs, NotificationCenter.appUpdateLoading)
            for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                val nc = NotificationCenter.getInstance(account)
                nc.addObserver(obs, NotificationCenter.fileLoadProgressChanged)
                nc.addObserver(obs, NotificationCenter.fileLoaded)
                nc.addObserver(obs, NotificationCenter.fileLoadFailed)
            }
        }
        refreshMenuButton(false)
    }

    @JvmStatic
    fun createMenuDrawable(): MenuDrawable {
        val drawable = MenuDrawable()
        drawable.setRoundCap()
        menuDrawables.add(drawable)
        applyMenuButtonState(drawable, false)
        return drawable
    }

    private fun currentMenuButtonState(): Pair<Int, Float> = when {
        !SharedConfig.isAppUpdateAvailable() -> MenuDrawable.TYPE_DEFAULT to 0f
        UpdateHelper.isPendingStart || UpdateHelper.isDownloading() ->
            MenuDrawable.TYPE_UDPATE_DOWNLOADING to (UpdateHelper.getDownloadProgress() ?: 0f)
        else -> MenuDrawable.TYPE_UDPATE_AVAILABLE to 0f
    }

    private fun refreshMenuButton(animated: Boolean) {
        if (menuDrawables.isEmpty()) return
        val (type, progress) = currentMenuButtonState()
        for (drawable in menuDrawables) {
            drawable.setType(type, animated)
            drawable.setUpdateDownloadProgress(progress, animated)
        }
    }

    private fun applyMenuButtonState(d: MenuDrawable, animated: Boolean) {
        val (type, progress) = currentMenuButtonState()
        d.setType(type, animated)
        d.setUpdateDownloadProgress(progress, animated)
    }

    private fun updateBottomFade() {
        val list = sideMenu ?: return
        fadeView?.setFadeZoneBottom(if (list.canScrollVertically(1)) dp(BOTTOM_ACCOUNTS_FADE_DP) else 0)
    }

    private fun applyInsets() {
        val updateBanner = if (SharedConfig.isAppUpdateAvailable()) dp(UPDATE_BANNER_HEIGHT_DP) else 0
        val statusBar = AndroidUtilities.statusBarHeight
        if (drawerCard != null) {
            val gap = dp(FLOATING_GAP_DP)
            val topPadding = dp(FLOATING_TOP_PADDING_DP)
            val bottomFade = dp(BOTTOM_ACCOUNTS_FADE_DP)
            sideMenuContainer?.setPadding(gap, statusBar + gap, 0, AndroidUtilities.navigationBarHeight + gap)
            sideMenu?.let { it.setPadding(it.paddingLeft, topPadding, it.paddingRight, 0) }
            fadeView?.setFadeHeightTop(topPadding)
            fadeView?.setFadeZoneTop(topPadding)
            fadeView?.setFadeHeightBottom(bottomFade)
            updateBottomFade()
            drawerColumn?.setPadding(0, 0, 0, dp(FLOATING_BOTTOM_PADDING_DP) + updateBanner)
            return
        }
        val bottomInset = AndroidUtilities.navigationBarHeight + updateBanner
        val accountsAtBottom = InuConfig.DRAWER_BOTTOM_ACCOUNTS.value
        fadeView?.setFadeZoneTop(statusBar)
        val buttonMargin = dp(THEME_BUTTON_MARGIN_DP)
        themeButton?.let { button ->
            val lp = button.layoutParams as FrameLayout.LayoutParams
            lp.leftMargin = buttonMargin
            lp.bottomMargin = bottomInset + buttonMargin
            button.layoutParams = lp
        }
        val bottomFade = if (accountsAtBottom) dp(BOTTOM_ACCOUNTS_FADE_DP) else bottomInset + dp(DrawerThemeButton.SIZE_DP.toFloat()) + buttonMargin * 2
        fadeView?.inu_setFadeHeightBottom(bottomFade, !accountsAtBottom)
        if (accountsAtBottom) updateBottomFade() else fadeView?.setFadeZoneBottom(bottomFade)
        sideMenu?.let {
            it.setPadding(it.paddingLeft, if (accountsAtBottom) statusBar + dp(8f) else statusBar, it.paddingRight, if (accountsAtBottom) 0 else bottomFade)
        }
        drawerColumn?.setPadding(0, 0, 0, if (accountsAtBottom) bottomInset else 0)
    }

    @JvmStatic
    fun getTonalColor(): Int = ColorUtils.blendARGB(
        Theme.getColor(Theme.key_chats_menuBackground),
        Theme.getColor(Theme.key_chats_menuItemText),
        0.08f,
    )

    private fun applySideMenuColors(sm: RecyclerListView) {
        val bg = Theme.getColor(Theme.key_chats_menuBackground)
        sm.setBackgroundColor(bg)
        sm.setGlowColor(bg)
        sm.setSelectorDrawableColor(Theme.getColor(Theme.key_listSelector))
    }

    private fun installThemeObserver() {
        if (themeObserver != null) return
        val obs = NotificationCenter.NotificationCenterDelegate { id, _, _ ->
            if (id == NotificationCenter.didSetNewTheme || id == NotificationCenter.reloadInterface) {
                refreshTheme()
            }
        }
        themeObserver = obs
        NotificationCenter.getGlobalInstance().addObserver(obs, NotificationCenter.didSetNewTheme)
        NotificationCenter.getGlobalInstance().addObserver(obs, NotificationCenter.reloadInterface)
    }

    private fun installProxyObserver() {
        if (proxyObserver != null) return
        val obs = NotificationCenter.NotificationCenterDelegate { id, _, _ ->
            if (id == NotificationCenter.proxySettingsChanged) {
                adapter?.notifyItemById(ITEM_PROXY)
            }
        }
        proxyObserver = obs
        NotificationCenter.getGlobalInstance().addObserver(obs, NotificationCenter.proxySettingsChanged)
    }

    fun toggleNightMode(source: View, drawerLayoutContainer: DrawerLayoutContainer, themeButton: DrawerThemeButton? = null) {
        if (DialogsActivity.switchingTheme) {
            adapter?.notifyItemById(ITEM_NIGHT_MODE)
            return
        }
        DialogsActivity.switchingTheme = true
        val (target, toDark) = pickToggleTheme()
        val post = {
            val pos = IntArray(2)
            source.getLocationInWindow(pos)
            pos[0] += source.measuredWidth / 2
            pos[1] += source.measuredHeight / 2
            NotificationCenter.getGlobalInstance().postNotificationName(
                NotificationCenter.needSetDayNightTheme, target, false, pos, -1, toDark, themeButton,
            )
        }
        if (themeButton != null) themeButton.playSwitch(toDark, post) else post()
        val nav = drawerLayoutContainer.parentActionBarLayout
        Theme.turnOffAutoNight(nav?.lastFragment?.let { BulletinFactory.of(it) }) {
            drawerLayoutContainer.inu_drawer?.closeDrawer(false)
            nav.presentFragment(ThemeActivity(ThemeActivity.THEME_TYPE_NIGHT))
        }
    }

    private fun pickToggleTheme(): Pair<Theme.ThemeInfo?, Boolean> {
        val preferences = InuPrefs.of("themeconfig")
        if (MonetHelper.isMonetActive()) {
            val result = MonetHelper.getToggleTheme()
            val toDark = result?.toDark ?: !Theme.isCurrentThemeDark()
            val target = result?.themeInfo ?: if (toDark) {
                Theme.getTheme("Monet Dark") ?: Theme.getTheme("Dark Blue")
            } else {
                Theme.getTheme("Monet Light") ?: Theme.getTheme("Blue")
            }
            preferences.edit().putString(if (toDark) "lastDarkTheme" else "lastDayTheme", target.key).apply()
            return target to toDark
        }
        var dayThemeName = preferences.getString("lastDayTheme", "Blue")!!
        if (Theme.getTheme(dayThemeName)?.isDark != false || dayThemeName.startsWith("Monet")) dayThemeName = "Blue"
        var nightThemeName = preferences.getString("lastDarkTheme", "Dark Blue")!!
        if (Theme.getTheme(nightThemeName)?.isDark != true || nightThemeName.startsWith("Monet")) nightThemeName = "Dark Blue"
        val activeTheme = Theme.getActiveTheme()
        if (dayThemeName == nightThemeName) {
            if (activeTheme.isDark || dayThemeName == "Dark Blue" || dayThemeName == "Night") {
                dayThemeName = "Blue"
            } else {
                nightThemeName = "Dark Blue"
            }
        }
        val toDark = dayThemeName == activeTheme.key
        return Theme.getTheme(if (toDark) nightThemeName else dayThemeName) to toDark
    }

    internal fun applyProxyEnabled(enabled: Boolean) {
        val proxy = if (enabled) SharedConfig.currentProxy else null
        MessagesController.getGlobalMainSettings().edit()
            .putBoolean("proxy_enabled", enabled && proxy != null)
            .apply()
        if (proxy != null) {
            ConnectionsManager.setProxySettings(true, proxy.settings)
        } else {
            ConnectionsManager.setProxySettings(false, null)
        }
        NotificationCenter.getGlobalInstance()
            .postNotificationName(NotificationCenter.proxySettingsChanged)
    }

    internal fun showGhostBulletin(fragment: BaseFragment, enabled: Boolean, filledWhenOn: Boolean) {
        val icon = if (enabled && filledWhenOn) R.drawable.inu_ghost_filled else R.drawable.inu_ghost
        val text = getString(if (enabled) R.string.InuGhostEnabled else R.string.InuGhostDisabled)
        BulletinFactory.of(fragment).createImageBulletin(icon, text).show()
    }

    private fun applyGhostEnabled(enabled: Boolean) {
        GhostHelper.setGhostMode(enabled)
        adapter?.notifyItemById(ITEM_GHOST)
        val lastFragment = LaunchActivity.instance?.actionBarLayout?.lastFragment ?: return
        if (lastFragment is DialogsActivity) {
            lastFragment.updateStatus(UserConfig.getInstance(lastFragment.currentAccount).currentUser, true)
        }
        showGhostBulletin(lastFragment, enabled, filledWhenOn = false)
    }

    // entiny: rebuilds only the drawer rows so no fragment views get recreated
    fun reloadItems() = refreshTheme()

    private fun refreshTheme() {
        applyDrawerBackground()
        sideMenu?.let { applySideMenuColors(it) }
        adapter?.notifyDataSetChanged()
        accountsView?.refresh()
        // entiny: sync sunDrawable frame on theme change because static drawable persists across rebinding
        themeButton?.updateSunDrawable(Theme.isCurrentThemeDark())
        themeButton?.updateColors()
        fadeView?.updateColors()
    }

    fun dismissStatusPopup() = DrawerStatusDialog.dismiss()

    fun showSelectStatusDialog(cell: DrawerProfileCell, drawerLayoutContainer: DrawerLayoutContainer) =
        DrawerStatusDialog.show(cell, drawerLayoutContainer)

    @JvmStatic
    fun handleItemClick(
        position: Int,
        view: View,
        drawerLayoutContainer: DrawerLayoutContainer,
        nav: INavigationLayout,
        adapter: DrawerLayoutAdapter,
    ) {
        val account = UserConfig.selectedAccount
        val close = { drawerLayoutContainer.inu_drawer?.closeDrawer(false) }

        adapter.getAttachMenuBot(position)?.let { bot ->
            val activity = LaunchActivity.instance ?: return
            LaunchActivity.showAttachMenuBot(activity, account, bot, null, true)
            close()
            return
        }

        val itemId = adapter.getId(position)
        if (itemId == -1) return
        // #if PLUGINS
        if (itemId >= PluginActions.OPTION_BASE) {
            PluginActions.rowAt(globalActionRows, itemId)?.let {
                PluginActions.dispatch(it, ActionSurface.global(account))
            }
            close()
            return
        }
        // #endif

        when (itemId) {
            ITEM_MY_PROFILE -> openMyProfile(drawerLayoutContainer)

            ITEM_NEW_GROUP -> {
                if (MessagesController.getInstance(account).isFrozen) {
                    AccountFrozenAlert.show(account)
                } else {
                    nav.presentFragment(GroupCreateActivity(Bundle()))
                    close()
                }
            }

            ITEM_NEW_CHANNEL -> {
                if (MessagesController.getInstance(account).isFrozen) {
                    AccountFrozenAlert.show(account)
                } else {
                    nav.presentFragment(ChannelCreateActivity(Bundle().apply { putInt("step", 0) }))
                    close()
                }
            }

            ITEM_NEW_MESSAGE -> {
                val top = nav.lastFragment
                val dialogs = if (top is MainTabsActivity) top.currentVisibleFragment else top
                (dialogs as? DialogsActivity)?.openWriteContacts()
                close()
            }

            ITEM_CONTACTS -> {
                nav.presentFragment(ContactsActivity(contactsArgs()))
                close()
            }

            ITEM_CALLS -> {
                nav.presentFragment(CallLogActivity())
                close()
            }

            ITEM_SAVED_MESSAGES -> {
                // entiny: ChatActivity expects user_id parameter for bots instead of dialog_id
                nav.presentFragment(ChatActivity(Bundle().apply { putLong("user_id", UserConfig.getInstance(account).getClientUserId()) }))
                close()
            }

            ITEM_NEWS -> {
                nav.presentFragment(desu.inugram.helpers.feed.FeedHelper.openFeed(false))
                close()
            }

            ITEM_ARCHIVE -> {
                nav.presentFragment(DialogsActivity(archiveArgs()))
                close()
            }

            ITEM_SETTINGS -> {
                nav.presentFragment(SettingsActivity())
                close()
            }

            DrawerLayoutAdapter.ITEM_ENTINY_SETTINGS -> {
                nav.presentFragment(InuSettingsActivity())
                close()
            }

            // #if PLUGINS
            DrawerLayoutAdapter.ITEM_PLUGIN_SETTINGS -> {
                nav.presentFragment(PluginsActivity())
                close()
            }
            // #endif

            DrawerLayoutAdapter.ITEM_RESTART_APP -> {
                close()
                LaunchActivity.instance?.let { desu.inugram.helpers.InuUtils.restartApp(it) }
            }

            ITEM_NIGHT_MODE -> (view as? DrawerSwitchCell)?.toggle()

            ITEM_PROXY -> {
                nav.presentFragment(ProxyListActivity())
                close()
            }

            ITEM_GHOST -> {
                nav.presentFragment(GhostModeSettingsActivity())
                close()
            }

            DrawerLayoutAdapter.ITEM_BOOKMARKS -> {
                if (InuConfig.BOOKMARKS_ENABLED.value) nav.presentFragment(desu.inugram.ui.BookmarksManagerActivity())
                close()
            }

            DrawerLayoutAdapter.ITEM_RECENT_CHATS -> {
                val top = nav.lastFragment
                val target = if (top is MainTabsActivity) top.currentVisibleFragment else top
                close()
                if (target != null) RecentChatsHelper.show(target, target.actionBar)
            }

            else -> close()
        }
    }

    internal fun myProfileArgs(account: Int) = Bundle().apply {
        putLong("user_id", UserConfig.getInstance(account).getClientUserId())
        putBoolean("my_profile", true)
    }

    internal fun contactsArgs() = Bundle().apply { putBoolean("needPhonebook", true) }

    internal fun archiveArgs() = Bundle().apply { putInt("folderId", 1) }

    fun openMyProfile(drawerLayoutContainer: DrawerLayoutContainer) {
        drawerLayoutContainer.parentActionBarLayout.presentFragment(ProfileActivity(myProfileArgs(UserConfig.selectedAccount)))
        drawerLayoutContainer.inu_drawer?.closeDrawer(false)
    }

    private const val THEME_BUTTON_MARGIN_DP = 16f
    private const val UPDATE_BANNER_HEIGHT_DP = 44f
    private const val FLOATING_GAP_DP = 8f
    private const val FLOATING_CORNER_RADIUS_DP = 28f
    private const val FLOATING_TOP_PADDING_DP = 16f
    private const val BOTTOM_ACCOUNTS_FADE_DP = 8f
    private const val FLOATING_BOTTOM_PADDING_DP = 14f
    private const val ITEM_MY_PROFILE = 16
    private const val ITEM_NEW_GROUP = 2
    private const val ITEM_NEW_MESSAGE = 17
    private const val ITEM_CONTACTS = 6
    private const val ITEM_CALLS = 10
    private const val ITEM_SAVED_MESSAGES = 11
    private const val ITEM_SETTINGS = 8
    private const val ITEM_PROXY = DrawerLayoutAdapter.ITEM_PROXY
    private const val ITEM_NIGHT_MODE = DrawerLayoutAdapter.ITEM_NIGHT_MODE
    private const val ITEM_ARCHIVE = DrawerLayoutAdapter.ITEM_ARCHIVE
    private const val ITEM_GHOST = DrawerLayoutAdapter.ITEM_GHOST
    private const val ITEM_NEWS = DrawerLayoutAdapter.ITEM_NEWS
    private const val ITEM_NEW_CHANNEL = DrawerLayoutAdapter.ITEM_NEW_CHANNEL

    @JvmStatic
    fun notifyDataChanged() {
        adapter?.notifyDataSetChanged()
        accountsView?.refresh()
        // #if PLUGINS
        refreshGlobalActionRows()
        // #endif
    }

    // #if PLUGINS
    private var watchingActions = false

    private fun watchGlobalActions() {
        if (watchingActions) return
        watchingActions = true
        PluginActions.watchCounts { refreshGlobalActionRows() }
    }

    internal var globalActionRows: List<ActionRow> = emptyList()
        private set

    private fun refreshGlobalActionRows() {
        if (globalActionRows.isEmpty() && !PluginActions.hasRows(PluginActions.KIND_GLOBAL)) return
        val surface = ActionSurface.global(UserConfig.selectedAccount)
        PluginActions.render(PluginActions.KIND_GLOBAL, surface) { rows ->
            if (rows == globalActionRows) return@render
            globalActionRows = rows
            adapter?.notifyDataSetChanged()
        }
    }
    // #endif

    @JvmStatic
    fun toggleDrawer(parentLayout: INavigationLayout?): Boolean {
        val controller = parentLayout?.drawerLayoutContainer?.inu_drawer ?: return false
        if (controller.isDrawerOpened) controller.closeDrawer(false) else controller.openDrawer(false)
        return true
    }

    @JvmStatic
    fun addDialogsActivityOptions(
        instance: DialogsActivity,
        io: ItemOptions,
        stockItems: Map<DialogsMenuConfig.Item, Runnable>,
        show: Runnable,
    ) = DrawerDialogsMenu.addDialogsActivityOptions(instance, io, stockItems, show)
}
