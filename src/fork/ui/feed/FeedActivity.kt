package desu.inugram.ui.feed

import android.content.Context
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.DrawerHelper
import desu.inugram.helpers.dialogs.FolderHelper
import desu.inugram.helpers.dialogs.MainTabsHelper
import desu.inugram.helpers.feed.FeedConfig
import desu.inugram.helpers.feed.FeedController
import desu.inugram.helpers.feed.FeedHelper
import desu.inugram.helpers.feed.FeedMessageUtils
import desu.inugram.ui.settings.FeedExcludedChannelsSettingsActivity
import me.vkryl.android.animator.BoolAnimator
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.ChatActivityContainer
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.MainTabsActivity
import org.telegram.utils.glass.source.GlassSourceRenderNode

// entiny: feed as an embedded ChatActivity in search mode, ported from exteraless (https://github.com/exteraless/exteraless)
class FeedActivity @JvmOverloads constructor(
    private val hasMainTabs: Boolean = false,
) : BaseFragment(), NotificationCenter.NotificationCenterDelegate, MainTabsActivity.TabFragmentDelegate {

    private var chatContainer: ChatActivityContainer? = null
    private var embeddedChatCreated = false
    private var lastSelectionKey = ""
    private var lastConfigGeneration = 0
    private var lastWindowInsets: WindowInsetsCompat? = null
    private var pendingParentGlassPosition: RectF? = null
    private var pendingParentGlassCaptured: Runnable? = null
    private var resumedOnce = false
    private var uiActiveHeld = false
    private var uiResumedHeld = false
    private var viewportFullyVisible = false

    private val mainTabsScrollHidden = BoolAnimator(
        0,
        { _, _, _, _ ->
            val stack = parentLayout?.fragmentStack ?: return@BoolAnimator
            for (f in stack) {
                if (f is MainTabsActivity) f.inu_onTabsScrollHiddenChanged()
            }
        },
        CubicBezierInterpolator.EASE_OUT_QUINT,
        350L,
    )

    private val loadNewPosts = Runnable {
        if (uiResumedHeld) chat?.inu_feedHost?.loadNewerFeed(true)
    }

    private val needReloadListener: (Boolean) -> Unit = { truncated ->
        chat?.inu_feedHost?.onFeedChannelsChanged(truncated)
        updateFeedSubtitle()
    }

    private val chat: ChatActivity? get() = chatContainer?.chatActivity

    override fun onFragmentCreate(): Boolean {
        viewportFullyVisible = !hasMainTabs
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.didReceiveNewMessages)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.reactionsDidLoad)
        FeedController.getInstance(currentAccount).addNeedReloadListener(needReloadListener)
        lastSelectionKey = FeedConfig.getInstance(currentAccount).selectionKey
        lastConfigGeneration = FeedConfig.getInstance(currentAccount).generation
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        AndroidUtilities.cancelRunOnUIThread(loadNewPosts)
        destroyEmbeddedChat()
        uiResumedHeld = false
        if (uiActiveHeld) {
            uiActiveHeld = false
            FeedController.getInstance(currentAccount).setUiActive(false)
        }
        Bulletin.removeDelegate(this)
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.didReceiveNewMessages)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.reactionsDidLoad)
        FeedController.peekInstance(currentAccount)?.removeNeedReloadListener(needReloadListener)
        super.onFragmentDestroy()
    }

    override fun createView(context: Context): View {
        destroyEmbeddedChat()
        lastWindowInsets = null
        actionBar.setAddToContainer(false)
        actionBar.visibility = View.GONE

        val rootLayout = FrameLayout(context)
        fragmentView = rootLayout
        rootLayout.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite))
        if (hasMainTabs) {
            ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets -> extendInsetsByTabsHeight(insets) }
        }
        rootLayout.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                val insets = lastWindowInsets
                if (insets != null) ViewCompat.dispatchApplyWindowInsets(view, insets) else view.requestApplyInsets()
                invalidateEmbeddedActionBar()
            }

            override fun onViewDetachedFromWindow(view: View) {}
        })

        val chatLayout = FrameLayout(context)
        rootLayout.addView(chatLayout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.FILL))

        val chatArgs = Bundle().apply {
            putInt("chatMode", ChatActivity.MODE_SEARCH)
            putInt("searchType", FeedMessageUtils.SEARCH_TYPE_FEED)
            putBoolean(ARG_HAS_MAIN_TABS, hasMainTabs)
        }
        val container = object : ChatActivityContainer(context, parentLayout, chatArgs) {
            private var activityCreated = false

            override fun initChatActivity() {
                if (activityCreated) return
                activityCreated = true
                embeddedChatCreated = true
                chatActivity.reversed = InuConfig.FEED_NEWEST_ON_TOP.value
                super.initChatActivity()
                chatActivity.inu_feedHost?.attachGlassRoot()
                chatActivity.inu_feedHost?.setChannelsChangedCallback { updateFeedSubtitle() }
                updateFeedViewportActive(viewportFullyVisible)
                applyFloatingWindowLayout()
                setupChatActionBar()
                setupChatTitle()
                attachHideTabsOnScroll(chatActivity)
                chatActivity.inu_feedHost?.setParentGlass(pendingParentGlassPosition, pendingParentGlassCaptured)
                val insets = lastWindowInsets
                val view = fragmentView
                if (insets != null && view != null) ViewCompat.dispatchApplyWindowInsets(view, insets)
            }
        }
        chatContainer = container
        container.chatActivity.isInsideContainer = false
        if (!uiResumedHeld) container.onPause()
        chatLayout.addView(container, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.FILL))

        if (!uiActiveHeld) {
            uiActiveHeld = true
            FeedController.getInstance(currentAccount).setUiActive(true)
        }

        Bulletin.addDelegate(this, object : Bulletin.Delegate {
            override fun getBottomOffset(tag: Int): Int = chat?.inu_feedHost?.getBulletinBottomOffset() ?: 0

            override fun getTopOffset(tag: Int): Int =
                chat?.inu_feedHost?.getBulletinTopOffset()
                    ?: (AndroidUtilities.statusBarHeight + ActionBar.getCurrentActionBarHeight())
        })
        return rootLayout
    }

    private fun attachHideTabsOnScroll(chatActivity: ChatActivity) {
        if (!hasMainTabs) return
        val list = chatActivity.chatListView ?: return
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (chatActivity.getActionBar()?.isActionModeShowed == true) {
                    inu_setMainTabsScrollHidden(false)
                    return
                }
                val atNewest = !recyclerView.canScrollVertically(if (chatActivity.reversed) -1 else 1)
                if (atNewest) {
                    inu_setMainTabsScrollHidden(false)
                } else if (recyclerView.scrollState != RecyclerView.SCROLL_STATE_IDLE && kotlin.math.abs(dy) > 1) {
                    inu_setMainTabsScrollHidden(if (chatActivity.reversed) dy > 0 else dy < 0)
                }
            }
        })
    }

    private fun extendInsetsByTabsHeight(windowInsets: WindowInsetsCompat): WindowInsetsCompat {
        lastWindowInsets = windowInsets
        val tabsHeight = if (MainTabsHelper.isHidden) 0 else AndroidUtilities.dp(MainTabsHelper.mainTabsHeightWithMargins.toFloat())
        if (tabsHeight == 0) return windowInsets
        val types = WindowInsetsCompat.Type.systemBars()
        val nav = WindowInsetsCompat.Type.navigationBars()
        return WindowInsetsCompat.Builder(windowInsets)
            .setInsets(types, extendBottom(windowInsets.getInsets(types), tabsHeight))
            .setInsets(nav, extendBottom(windowInsets.getInsets(nav), tabsHeight))
            .setInsetsIgnoringVisibility(types, extendBottom(windowInsets.getInsetsIgnoringVisibility(types), tabsHeight))
            .setInsetsIgnoringVisibility(nav, extendBottom(windowInsets.getInsetsIgnoringVisibility(nav), tabsHeight))
            .build()
    }

    private fun extendBottom(insets: Insets, extra: Int): Insets =
        Insets.of(insets.left, insets.top, insets.right, insets.bottom + extra)

    private fun applyFloatingWindowLayout() {
        val layout = parentLayout
        val chatActivity = chat ?: return
        if (layout == null || !layout.isLayersLayout) return
        chatActivity.getActionBar()?.setOccupyStatusBar(false)
        chatActivity.avatarContainer?.setOccupyStatusBar(false)
        chatActivity.contentView?.setOccupyStatusBar(false)
    }

    private fun setupChatActionBar() {
        val chatActivity = chat ?: return
        val chatActionBar = chatActivity.getActionBar() ?: return
        val drawerButton = hasMainTabs && InuConfig.NAVIGATION_DRAWER.value
        if (drawerButton) {
            chatActionBar.setBackButtonDrawable(DrawerHelper.createMenuDrawable())
            chatActionBar.setBackButtonContentDescription(LocaleController.getString(R.string.InuNavigationDrawer))
        }
        val menu = chatActionBar.createMenu()
        if (menu.getItem(MENU_MARK_ALL_READ) == null) {
            menu.addItem(MENU_MARK_ALL_READ, R.drawable.msg_markread, chatActivity.themeDelegate)
                .contentDescription = LocaleController.getString(R.string.InuFeedMarkAllRead)
        }
        if (menu.getItem(MENU_FEED_FOLDER) == null) {
            menu.addItem(MENU_FEED_FOLDER, R.drawable.msg_folders, chatActivity.themeDelegate)
                .contentDescription = LocaleController.getString(R.string.InuFeedFolder)
        }
        if (menu.getItem(MENU_FEED_SETTINGS) == null) {
            menu.addItem(MENU_FEED_SETTINGS, R.drawable.msg_settings, chatActivity.themeDelegate)
                .contentDescription = LocaleController.getString(R.string.InuFeedManageChannels)
        }
        val chatItemClick = chatActionBar.actionBarMenuOnItemClick
        chatActionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun canOpenMenu(): Boolean = chatItemClick == null || chatItemClick.canOpenMenu()

            override fun onItemClick(id: Int) {
                if (id == -1 && hasMainTabs && !chatActionBar.isActionModeShowed) {
                    if (drawerButton) DrawerHelper.toggleDrawer(parentLayout)
                    return
                }
                when (id) {
                    MENU_MARK_ALL_READ -> showMarkAllReadDialog()
                    MENU_FEED_FOLDER -> showFolderPicker(menu.getItem(MENU_FEED_FOLDER) ?: return)
                    MENU_FEED_SETTINGS -> presentFragment(FeedExcludedChannelsSettingsActivity())
                    else -> chatItemClick?.onItemClick(id)
                }
            }
        })
    }

    private fun setupChatTitle() {
        val avatarContainer = chat?.avatarContainer ?: return
        avatarContainer.setTitle(LocaleController.getString(R.string.InuFeed))
        FeedHelper.applyFeedAvatar(avatarContainer, currentAccount)
        avatarContainer.setOnClickListener { showFolderPicker(avatarContainer) }
        updateFeedSubtitle()
    }

    private fun updateFeedSubtitle() {
        val controller = FeedController.getInstance(currentAccount)
        setFeedSubtitle(controller.includedChannelCount)
        controller.loadChannels { _, includedCount -> setFeedSubtitle(includedCount) }
    }

    private fun setFeedSubtitle(channelCount: Int) {
        val avatarContainer = chat?.avatarContainer ?: return
        val channels = LocaleController.formatPluralString("Channels", channelCount)
        val folderName = currentFolderName()
        avatarContainer.setSubtitle(if (folderName != null) "$folderName • $channels" else channels)
        avatarContainer.subtitleTextView?.visibility = View.VISIBLE
    }

    private fun currentFolderName(): String? {
        val config = FeedConfig.getInstance(currentAccount)
        config.categories.selected?.let { return it.title }
        val filterId = config.folderFilterId
        if (filterId == 0) return null
        val filter = MessagesController.getInstance(currentAccount).dialogFilters?.firstOrNull { it.id == filterId } ?: return null
        if (filter.isDefault) return null
        return FolderHelper.getTabInfo(filter).first.takeIf { it.isNotEmpty() }
    }

    private fun pickableFolders(): List<MessagesController.DialogFilter> =
        MessagesController.getInstance(currentAccount).dialogFilters?.filter { !it.isDefault }.orEmpty()

    private fun showFolderPicker(anchor: View) {
        val folders = pickableFolders()
        val config = FeedConfig.getInstance(currentAccount)
        val categories = config.categories.categories.filterNot { it.hidden }
        if (folders.isEmpty() && categories.isEmpty()) {
            presentFragment(FeedExcludedChannelsSettingsActivity())
            return
        }
        val current = config.folderFilterId
        val selectedCategory = config.categories.selected?.id
        val options = ItemOptions.makeOptions(this, anchor)
        options.setGravity(Gravity.LEFT)
        if (current != 0 || selectedCategory != null) {
            options.add(R.drawable.msg_channel, LocaleController.getString(R.string.InuFeedAllChannels)) { selectFolder(0) }
        }
        for (category in categories) {
            if (category.id == selectedCategory) continue
            options.add(R.drawable.msg_folders, category.title) { selectCategory(category.id) }
        }
        for (filter in folders) {
            if (selectedCategory == null && filter.id == current) continue
            val info = FolderHelper.getTabInfo(filter)
            val name = info.first.takeIf { it.isNotEmpty() } ?: continue
            options.add(FolderHelper.getTabIcon(info.second), name) { selectFolder(filter.id) }
        }
        options.add(R.drawable.msg_settings, LocaleController.getString(R.string.InuFeedManageChannels)) {
            presentFragment(FeedExcludedChannelsSettingsActivity())
        }
        options.show()
    }

    private fun selectCategory(id: String) {
        chat?.inu_feedHost?.saveScrollPosition()
        FeedConfig.getInstance(currentAccount).selectCategory(id)
        reloadSelection()
    }

    private fun reloadSelection() {
        val config = FeedConfig.getInstance(currentAccount)
        lastSelectionKey = config.selectionKey
        lastConfigGeneration = config.generation
        chat?.clearSelectionMode()
        chat?.inu_feedHost?.reloadFeed()
        updateFeedSubtitle()
        NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.updateInterfaces, 0)
    }

    private fun selectFolder(filterId: Int) {
        val config = FeedConfig.getInstance(currentAccount)
        chat?.inu_feedHost?.saveScrollPosition()
        config.setFolder(filterId)
        reloadSelection()
    }

    private fun showMarkAllReadDialog() {
        val activity = parentActivity ?: return
        val builder = AlertDialog.Builder(activity, resourceProvider)
        builder.setTitle(LocaleController.getString(R.string.InuFeedMarkAllRead))
        builder.setMessage(LocaleController.getString(R.string.InuFeedMarkAllReadConfirm))
        builder.setPositiveButton(LocaleController.getString(R.string.MarkAsRead)) { _, _ ->
            markAllRead()
            BulletinFactory.of(this)
                .createSimpleBulletin(R.raw.contact_check, LocaleController.getString(R.string.InuFeedMarkAllReadDone))
                .show()
        }
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null)
        showDialog(builder.create())
    }

    fun markAllRead() {
        val host = chat?.inu_feedHost
        if (host == null) FeedController.getInstance(currentAccount).markAllRead() else host.markAllRead()
    }

    private fun destroyEmbeddedChat() {
        val chatActivity = chat
        if (chatActivity != null) {
            if (embeddedChatCreated && lastSelectionKey == FeedConfig.getInstance(currentAccount).selectionKey) {
                chatActivity.inu_feedHost?.saveScrollPosition()
            }
            chatActivity.inu_feedHost?.setChannelsChangedCallback(null)
            chatActivity.inu_feedHost?.setParentGlass(null, null)
            chatActivity.inu_feedHost?.detachGlassRoot()
            if (embeddedChatCreated) chatActivity.onFragmentDestroy()
        }
        embeddedChatCreated = false
        chatContainer = null
    }

    private fun updateFeedViewportActive(active: Boolean) {
        chat?.inu_feedHost?.setViewportActive(active)
    }

    private fun reattachCurrentFeedVideoTexture() {
        chat?.inu_feedHost?.reattachCurrentVideoTexture()
    }

    private fun invalidateEmbeddedActionBar() {
        val chatActionBar = chat?.getActionBar() ?: return
        chatActionBar.invalidate()
        for (i in 0 until chatActionBar.childCount) chatActionBar.getChildAt(i).invalidate()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (id == NotificationCenter.reactionsDidLoad) {
            // Rows bound before the reaction catalog arrived have counts but no icon requests.
            val list = chat?.chatListView ?: return
            val catalog = MediaDataController.getInstance(currentAccount).reactionsMap
            for (i in 0 until list.childCount) {
                val cell = list.getChildAt(i) as? ChatMessageCell ?: continue
                if (cell.messageObject == null) continue
                val buttons = cell.reactionsLayoutInBubble.reactionButtons
                if (buttons.any { catalog.containsKey(it.key) && it.imageReceiver.imageKey == null }) {
                    cell.forceResetMessageObject()
                }
            }
            return
        }
        if (id == NotificationCenter.didReceiveNewMessages) {
            val scheduled = args[2] as Boolean
            if (scheduled || chatContainer == null || !FeedController.getInstance(currentAccount).isIncludedChannelPost(args[0] as Long)) return
            AndroidUtilities.cancelRunOnUIThread(loadNewPosts)
            AndroidUtilities.runOnUIThread(loadNewPosts, LOAD_NEW_POSTS_DELAY)
        }
    }

    override fun onResume() {
        super.onResume()
        chatContainer?.let {
            it.onResume()
            updateFeedViewportActive(viewportFullyVisible)
        }
        uiResumedHeld = true
        fragmentView?.let {
            val insets = lastWindowInsets
            if (insets != null) ViewCompat.dispatchApplyWindowInsets(it, insets) else it.requestApplyInsets()
        }
        reattachCurrentFeedVideoTexture()
        invalidateEmbeddedActionBar()
        chat?.inu_feedHost?.setParentGlass(pendingParentGlassPosition, pendingParentGlassCaptured)

        val generation = FeedConfig.getInstance(currentAccount).generation
        if (lastSelectionKey != FeedConfig.getInstance(currentAccount).selectionKey) {
            reloadSelection()
        } else if (generation != lastConfigGeneration) {
            lastConfigGeneration = generation
            chat?.inu_feedHost?.applyConfigChange()
        } else if (resumedOnce) {
            chat?.inu_feedHost?.let {
                it.reconcileFeedList()
                it.refreshUnreadDivider()
                if (FeedController.getInstance(currentAccount).messages.isNotEmpty()) it.loadNewerFeed(true)
            }
        }
        resumedOnce = true
        updateFeedSubtitle()
    }

    override fun onPause() {
        chat?.inu_feedHost?.saveScrollPosition()
        super.onPause()
        chatContainer?.let {
            updateFeedViewportActive(false)
            it.onPause()
        }
        uiResumedHeld = false
    }

    override fun onBecomeFullyVisible() {
        super.onBecomeFullyVisible()
        viewportFullyVisible = true
        updateFeedViewportActive(true)
        reattachCurrentFeedVideoTexture()
        invalidateEmbeddedActionBar()
    }

    override fun onBecomeFullyHidden() {
        viewportFullyVisible = false
        updateFeedViewportActive(false)
        super.onBecomeFullyHidden()
    }

    override fun onTransitionAnimationStart(isOpen: Boolean, backward: Boolean) {
        invalidateEmbeddedActionBar()
        if (hasMainTabs) {
            viewportFullyVisible = false
            updateFeedViewportActive(false)
        }
        super.onTransitionAnimationStart(isOpen, backward)
    }

    override fun onTransitionAnimationProgress(isOpen: Boolean, progress: Float) {
        super.onTransitionAnimationProgress(isOpen, progress)
        invalidateEmbeddedActionBar()
    }

    override fun onTransitionAnimationEnd(isOpen: Boolean, backward: Boolean) {
        super.onTransitionAnimationEnd(isOpen, backward)
        invalidateEmbeddedActionBar()
        if (hasMainTabs) {
            viewportFullyVisible = isOpen
            updateFeedViewportActive(isOpen)
        }
    }

    override fun canBeginSlide(): Boolean {
        val chatActivity = chat ?: return super.canBeginSlide()
        return chatActivity.canBeginSlide()
    }

    override fun onBackPressed(invoked: Boolean): Boolean {
        val chatActivity = chat
        val bar = chatActivity?.getActionBar()
        if (chatActivity != null && bar != null && bar.isActionModeShowed) {
            if (invoked) chatActivity.clearSelectionMode()
            return false
        }
        return super.onBackPressed(invoked)
    }

    override fun isLightStatusBar(): Boolean = chat?.isLightStatusBar ?: !Theme.isCurrentThemeDark()

    override fun isSupportEdgeToEdge(): Boolean = true

    override fun drawEdgeNavigationBar(): Boolean = false

    override fun setParentGlass(position: RectF?, onCaptured: Runnable?) {
        pendingParentGlassPosition = if (position != null) RectF(position) else null
        pendingParentGlassCaptured = onCaptured
        chat?.inu_feedHost?.setParentGlass(pendingParentGlassPosition, pendingParentGlassCaptured)
    }

    override fun canParentTabsSlide(ev: MotionEvent, forward: Boolean): Boolean =
        chat?.getActionBar()?.isActionModeShowed != true

    override fun onParentScrollToTop() {
        inu_setMainTabsScrollHidden(false)
        chat?.onPageDownClicked()
    }

    override fun onParentTabAppear() {
        inu_setMainTabsScrollHidden(false)
        reattachCurrentFeedVideoTexture()
        chat?.inu_feedHost?.setParentGlass(pendingParentGlassPosition, pendingParentGlassCaptured)
    }

    override fun getGlassSource(): GlassSourceRenderNode? = chat?.inu_feedHost?.getGlassSource()

    override fun getFrostedGlassSource(): GlassSourceRenderNode? = chat?.inu_feedHost?.getFrostedGlassSource()

    override fun inu_getMainTabsScrollHiddenFactor(): Float = mainTabsScrollHidden.floatValue

    override fun inu_setMainTabsScrollHidden(hidden: Boolean) {
        mainTabsScrollHidden.setValue(hidden && hasMainTabs && MainTabsHelper.isHideOnScroll, true)
    }

    companion object {
        private const val ARG_HAS_MAIN_TABS = "hasMainTabs"
        private const val MENU_FEED_SETTINGS = 75
        private const val MENU_MARK_ALL_READ = 76
        private const val MENU_FEED_FOLDER = 77
        private const val LOAD_NEW_POSTS_DELAY = 1000L
    }
}
