package desu.inugram

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.WindowManager
import desu.inugram.helpers.network.ReconnectSync
import desu.inugram.helpers.CrashReporter
import desu.inugram.helpers.LoginHelper
import desu.inugram.helpers.ProxyVpnHelper
import desu.inugram.helpers.SafeModeHelper
import desu.inugram.helpers.ShortcutHelper
import desu.inugram.helpers.SplashScreenHelper
import desu.inugram.helpers.UrlCleanerHelper
import desu.inugram.helpers.cloud.CloudSettingsHelper
import desu.inugram.helpers.dialogs.DrawerHelper
import desu.inugram.helpers.dialogs.LinkedChatsHelper
import desu.inugram.helpers.font.FontHelper
import desu.inugram.helpers.maps.MapsHelper
// #if PLUGINS
import desu.inugram.helpers.plugins.PluginManager
import desu.inugram.helpers.plugins.telegram.PluginCompose
import desu.inugram.helpers.plugins.telegram.PluginSentFiles
import desu.inugram.helpers.plugins.platform.PluginNotifications
import desu.inugram.ui.settings.PluginReposActivity
// #endif
import desu.inugram.helpers.security.PasscodeHelper
import desu.inugram.helpers.theme.MonetHelper
import desu.inugram.helpers.theme.NonIslandHelper
import desu.inugram.helpers.update.ApkInstaller
import desu.inugram.helpers.update.UpdateHelper
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import org.telegram.messenger.FlagSecureReason
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLObject
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AnimatedEmojiDrawable
import org.telegram.ui.Components.AnimatedFloat
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.Components.GestureDetector2
import org.telegram.ui.Components.GestureDetectorFixDoubleTap
import org.telegram.ui.LaunchActivity
import org.telegram.ui.LauncherIconController
import java.util.concurrent.atomic.AtomicLongArray
import android.widget.Toast
import desu.inugram.helpers.archive.ArchiveCache
import desu.inugram.helpers.archive.ArchiveFiles
import desu.inugram.helpers.archive.BurnHelper
import desu.inugram.helpers.chat.BlockedMessagesHelper
import desu.inugram.helpers.feed.FeedController
import desu.inugram.helpers.chat.BookmarksHelper
import desu.inugram.helpers.chat.ReadTimeHelper
import desu.inugram.helpers.chat.SelfReactionWipeHelper
import desu.inugram.helpers.chat.TranscribeHelper
import desu.inugram.helpers.chat.TypingSpoofHelper
import desu.inugram.helpers.chat.UserInfoSaverHelper
import desu.inugram.helpers.dialogs.DialogEntriesHelper
import desu.inugram.helpers.dialogs.FolderMembershipHelper
import desu.inugram.helpers.dialogs.HiddenDialogsHelper
import desu.inugram.helpers.dialogs.JoinedChannelRepair
import desu.inugram.helpers.dialogs.PinHelper
import desu.inugram.helpers.dialogs.RecentChatsHelper
import desu.inugram.helpers.media.StoryAutoSaveHelper
import desu.inugram.helpers.search.SearchFromHelper
import desu.inugram.helpers.restrictions.RestrictedFeaturesHelper
import desu.inugram.helpers.restrictions.RestrictedReferenceSender
import desu.inugram.helpers.security.GhostHelper
import desu.inugram.helpers.security.RecentsPrivacyHelper
import desu.inugram.helpers.security.SavedLastSeen
import desu.inugram.helpers.security.PresenceHelper
import org.telegram.tlgen.*


object InuHooks {
    private val generations = AtomicLongArray(UserConfig.MAX_ACCOUNT_COUNT)
    private val readyGenerations = AtomicLongArray(UserConfig.MAX_ACCOUNT_COUNT)
    private val loadingGenerations = LongArray(UserConfig.MAX_ACCOUNT_COUNT) { -1L }

    internal fun slotGeneration(account: Int): Long = generations.get(account)

    internal fun isCurrentSlot(account: Int, generation: Long): Boolean =
        slotGeneration(account) == generation

    internal fun isSlotReady(account: Int): Boolean =
        readyGenerations.get(account) == slotGeneration(account) + 1

    internal fun requireSlotReady(account: Int): Boolean {
        if (isSlotReady(account)) return true
        showSlotLoading(account)
        return false
    }

    internal fun showSlotLoading(account: Int) {
        AndroidUtilities.runOnUIThread {
            reloadSlot(account)
            Toast.makeText(ApplicationLoader.applicationContext, getString(R.string.Loading), Toast.LENGTH_SHORT).show()
        }
    }

    internal fun runSlotStorageAction(
        account: Int,
        onDone: ((Boolean) -> Unit)?,
        generation: Long = slotGeneration(account),
        action: (MessagesStorage, SQLiteDatabase) -> Unit,
    ) {
        fun finish(success: Boolean) {
            if (onDone != null) AndroidUtilities.runOnUIThread {
                onDone(success && isCurrentSlot(account, generation))
            }
        }
        if (!isCurrentSlot(account, generation) || !requireSlotReady(account)) {
            finish(false)
            return
        }
        val storage = MessagesStorage.getInstance(account)
        if (storage == null) {
            finish(false)
            return
        }
        storage.storageQueue.postRunnable {
            val db = storage.database
            if (db == null || !isCurrentSlot(account, generation)) {
                finish(false)
                return@postRunnable
            }
            val result = runCatching { action(storage, db) }.onFailure { FileLog.e(it) }
            finish(result.isSuccess)
        }
    }

    internal inline fun <T> readSlotCache(account: Int, name: String, read: () -> T): T? =
        try {
            read()
        } catch (error: Exception) {
            FileLog.e("Could not load $name for slot $account", error)
            null
        }

    private fun invalidateSlot(account: Int) {
        synchronized(ArchiveCache.cacheLock) {
            generations.incrementAndGet(account)
            ArchiveCache.invalidateSlot(account)
        }
        PinHelper.resetSlot(account)
        HiddenDialogsHelper.resetSlot(account)
        FolderMembershipHelper.resetSlot(account)
        RecentChatsHelper.resetSlot(account)
        BookmarksHelper.resetSlot(account)
        SavedLastSeen.resetSlot(account)
        PresenceHelper.resetSlot(account)
        ReadTimeHelper.resetSlot(account)
        UserInfoSaverHelper.resetSlot(account)
        BlockedMessagesHelper.resetSlot(account)
        FeedController.resetSlot(account)
        DialogEntriesHelper.resetSlot(account)
        ArchiveFiles.resetSlot(account)
        TypingSpoofHelper.resetSlot(account)
        GhostHelper.resetSlot(account)
        SearchFromHelper.resetSlot(account)
        StoryAutoSaveHelper.resetSlot(account)
        SelfReactionWipeHelper.resetSlot(account)
        TranscribeHelper.resetSlot(account)
        RestrictedReferenceSender.resetSlot(account)
        RestrictedFeaturesHelper.resetSlot(account)
        CloudSettingsHelper.resetSlot(account)
        desu.inugram.helpers.translate.TranslateHelper.resetSlot(account)
        desu.inugram.helpers.security.ParanoiaHelper.resetSlot(account)
        desu.inugram.helpers.dialogs.FolderGroups.resetSlot(account)
        // #if PLUGINS
        PluginCompose.resetSlot(account)
        PluginSentFiles.resetSlot(account)
        // #endif
    }

    private val slotObserver = NotificationCenter.NotificationCenterDelegate { id, account, _ ->
        if (id == NotificationCenter.appDidLogout || id == NotificationCenter.onDatabaseReset) ReconnectSync.reset(account)
        when (id) {
            NotificationCenter.appDidLogout -> {
                invalidateSlot(account)
                BurnHelper.clearAccount(account)
                desu.inugram.helpers.chat.LocalEditHelper.clearAccount(account)
                desu.inugram.helpers.profile.LocalProfilePhotos.clearAccount(account)
                desu.inugram.helpers.chat.LocalReactionsHelper.clearAccount(account)
            }
            NotificationCenter.onDatabaseReset -> {
                invalidateSlot(account)
                reloadSlot(account)
            }
            NotificationCenter.onDatabaseOpened -> reloadSlot(account)
            else -> Unit
        }
    }

    private fun reloadSlot(account: Int) {
        val generation = slotGeneration(account)
        val userId = UserConfig.getInstance(account).clientUserId
        if (userId == 0L || isSlotReady(account) || loadingGenerations[account] == generation) return
        val storage = MessagesStorage.getInstance(account) ?: return
        loadingGenerations[account] = generation

        PinHelper.load(account)
        HiddenDialogsHelper.load(account)
        FolderMembershipHelper.load(account)
        RecentChatsHelper.load(account)
        BookmarksHelper.load(account)
        SavedLastSeen.load(account)
        PresenceHelper.load(account)
        storage.storageQueue.postRunnable {
            AndroidUtilities.runOnUIThread {
                if (!isCurrentSlot(account, generation)) return@runOnUIThread
                loadingGenerations[account] = -1L
                if (UserConfig.getInstance(account).clientUserId != userId) return@runOnUIThread
                if (!PinHelper.isLoaded(account) || !HiddenDialogsHelper.isLoaded(account) ||
                    !FolderMembershipHelper.isLoaded(account) || !RecentChatsHelper.isLoaded(account) ||
                    !BookmarksHelper.isLoaded(account) || !PresenceHelper.isLoaded(account)
                ) return@runOnUIThread
                readyGenerations.set(account, generation + 1)
                ArchiveCache.onSlotReady(account, generation)
                MessagesController.getInstance(account).sortDialogs(null)
                val center = NotificationCenter.getInstance(account)
                center.postNotificationName(NotificationCenter.dialogsNeedReload)
                center.postNotificationName(NotificationCenter.dialogFiltersUpdated)
                RecentChatsHelper.notifyChanged()
                PresenceHelper.onSlotReady(account, generation)
                PresenceHelper.pruneIfNeeded(account)
                ArchiveCache.schedulePrune(account)
            }
        }
    }

    @JvmStatic
    fun preInit(context: Context) {
        desu.inugram.helpers.FullWipeHelper.runIfRequested(context)
        CrashReporter.install()
        InuConfig.load(context)
        AndroidUtilities.inu_applyTabletMode(InuConfig.TABLET_MODE.value)
        SafeModeHelper.init(context)
    }

    /**
     * Runs once `ApplicationLoader` has armed its main-thread handler: until it does,
     * [AndroidUtilities.runOnUIThread] drops what it is given instead of posting it.
     */
    @JvmStatic
    fun init(context: Context) {
        // entiny: the report reads LocaleController, which needs the native libraries preInit runs before
        CrashReporter.collectNativeExit(context)
        FontHelper.init(context)
        if (InuConfig.PILL_STACK_GHOST_UNTIL.value != 0L) desu.inugram.helpers.pillstack.PillTimers.restoreGhost()
        syncDoubleTapDelay()
        if (InuConfig.ANIMATION_SPEED.value != 1f) syncAnimationSpeed()
        syncChatInputRowHeight()
        desu.inugram.helpers.archive.ArchiveScope.init()
        (context.applicationContext as? android.app.Application)?.let {
            desu.inugram.helpers.MemoryTrimHelper.init(it)
            RecentsPrivacyHelper.init(it)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MonetHelper.registerOverlayChangeReceiver(context)
            MonetHelper.registerThemeReloadReceiver(context)
        }
        Utilities.globalQueue.postRunnable {
            UpdateHelper.clearPendingIfInstalled()
            ApkInstaller.dismissInstalledNotification()
        }
        Utilities.globalQueue.postRunnable {
            CloudSettingsHelper.syncAutoSyncListener()
            ProxyVpnHelper.init(context)
            desu.inugram.helpers.chat.LocalEditHelper.preload()
            desu.inugram.helpers.chat.LocalReactionsHelper.preload()
            if (InuConfig.STRIP_TRACKING_PARAMS_ON_OPEN.value || InuConfig.STRIP_TRACKING_PARAMS_ON_PASTE.value) {
                UrlCleanerHelper.preload()
            }
        }
        if (BuildConfig.INU_BUILD_TYPE == "debug") SearchRegistry.verifySlugs()
        desu.inugram.helpers.chat.ChannelPreviewHelper.leaveLeftovers()
        // #if PLUGINS
        PluginManager.init(context)
        // #endif
    }

    @JvmStatic
    fun resolveClockFormat(): Boolean = when (InuConfig.CLOCK_FORMAT.value) {
        InuConfig.ClockFormatItem.TWELVE_HOUR -> false
        InuConfig.ClockFormatItem.TWENTY_FOUR_HOUR -> true
        else -> android.text.format.DateFormat.is24HourFormat(
            org.telegram.messenger.ApplicationLoader.applicationContext.createConfigurationContext(
                android.content.res.Resources.getSystem().configuration
            )
        )
    }

    @JvmStatic
    fun syncClockFormat() {
        org.telegram.messenger.LocaleController.is24HourFormat = resolveClockFormat()
        org.telegram.messenger.LocaleController.getInstance().recreateFormatters()
    }

    private val newMessagesObserver = NotificationCenter.NotificationCenterDelegate { id, account, args ->
        if (id != NotificationCenter.didReceiveNewMessages) return@NotificationCenterDelegate
        @Suppress("UNCHECKED_CAST")
        val messages = args[1] as? ArrayList<MessageObject> ?: return@NotificationCenterDelegate
        for (msg in messages) msg.messageOwner?.let { UpdateHelper.onNewMessage(it, account) }
    }

    // entiny: re-assert presence on reconnect because stock resets connection-level online state
    private val connectionStateObserver = NotificationCenter.NotificationCenterDelegate { id, acc, _ ->
        if (id != NotificationCenter.didUpdateConnectionState) return@NotificationCenterDelegate
        ReconnectSync.onState(acc)
        if (org.telegram.tgnet.ConnectionsManager.getInstance(acc).connectionState
            != org.telegram.tgnet.ConnectionsManager.ConnectionStateConnected
        ) return@NotificationCenterDelegate
        GhostHelper.syncPresence(acc)
        JoinedChannelRepair.onConnected(acc)
        desu.inugram.helpers.media.UltraLite.onConnected(acc)
    }

    @JvmStatic
    fun onAppBoot() {
        // #if PLUGINS
        PluginManager.onAppBoot()
        // #endif
    }

    @JvmStatic
    fun onMessagesControllerCreated(messagesController: MessagesController, account: Int) {
        MapsHelper.syncMapProvider(messagesController)
        if (slotGeneration(account) == 0L && UserConfig.getInstance(account).isClientActivated) {
            PinHelper.load(account)
            HiddenDialogsHelper.load(account)
        }
        JoinedChannelRepair.run(account)
        desu.inugram.helpers.security.GhostHelper.syncPresence(account)
        desu.inugram.helpers.badges.BadgeRegistry.init(account)
        AndroidUtilities.runOnUIThread {
            val nc = NotificationCenter.getInstance(account)
            // entiny: drop stale observers before adding because MessagesController can recreate without clearing them
            nc.removeObserver(newMessagesObserver, NotificationCenter.didReceiveNewMessages)
            nc.addObserver(newMessagesObserver, NotificationCenter.didReceiveNewMessages)
            nc.removeObserver(connectionStateObserver, NotificationCenter.didUpdateConnectionState)
            nc.addObserver(connectionStateObserver, NotificationCenter.didUpdateConnectionState)
            nc.addObserver(slotObserver, NotificationCenter.appDidLogout)
            nc.addObserver(slotObserver, NotificationCenter.onDatabaseReset)
            nc.addObserver(slotObserver, NotificationCenter.onDatabaseOpened)
            reloadSlot(account)
        }
    }

    @JvmStatic
    fun syncAnimationSpeed() {
        try {
            Class.forName("android.animation.ValueAnimator")
                .getMethod("setDurationScale", Float::class.javaPrimitiveType)
                .invoke(null, 1f / InuConfig.ANIMATION_SPEED.value)
        } catch (_: Throwable) {
        }
        AnimatedFloat.inu_multiplier = InuConfig.ANIMATION_SPEED.value
    }

    @JvmStatic
    fun onUpdate(update: TLObject?, account: Int) {
        if (update is TLGen_Update_updateUserStatus) {
            SavedLastSeen.record(account, update.user_id, update.status)
            desu.inugram.helpers.security.PresenceHelper.onStatusUpdate(update, account)
        }
        LoginHelper.onUpdate(update, account)
    }

    @JvmStatic
    fun handleIntent(activity: LaunchActivity, intent: Intent?, restore: Boolean): Boolean {
        return PasscodeHelper.tryHandleDeepLink(activity, intent)
            || SearchRegistry.tryHandleDeepLink(activity, intent)
            || tryHandleUpdateDeepLink(activity, intent)
            // #if PLUGINS
            || desu.inugram.helpers.plugins.market.MarketLinks.tryHandleDeepLink(activity, intent)
            || PluginReposActivity.tryHandleDeepLink(activity, intent)
            || PluginNotifications.tryHandleClick(intent, restore)
            // #endif
            || tryHandleFunDeepLink(activity, intent)
            || ShortcutHelper.handleAction(activity, intent)
    }

    private fun tryHandleUpdateDeepLink(activity: LaunchActivity, intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        if (uri.scheme != "tg") return false
        val host = uri.host ?: uri.schemeSpecificPart?.removePrefix("//")?.substringBefore('/')
        if (host != "update") return false
        UpdateHelper.checkForCustomUpdate(true) {
            if (UpdateHelper.pendingBetaUpdate != null) UpdateHelper.revealPendingUpdate()
        }
        return true
    }

    private fun tryHandleFunDeepLink(activity: LaunchActivity, intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        if (uri.scheme != "tg") return false
        val host = uri.host ?: uri.schemeSpecificPart?.removePrefix("//")?.substringBefore('/')
        val (emojiId, text) = when (host) {
            "nya" -> 6323275213672810256L to "meow~"
            "woof" -> 5776133475794950313L to "woof :3"
            else -> return false
        }
        val account = UserConfig.selectedAccount
        if (!UserConfig.getInstance(account).isClientActivated) return true
        AnimatedEmojiDrawable.getDocumentFetcher(account).fetchDocument(emojiId) { document ->
            val fragment = activity.actionBarLayout?.lastFragment ?: return@fetchDocument
            BulletinFactory.of(fragment).createEmojiBulletin(document, text).show()
        }
        return true
    }

    @JvmStatic
    fun onAuthSuccess(account: Int) {
        invalidateSlot(account)
        BurnHelper.clearAccount(account)
        PasscodeHelper.removeForAccount(account)
        desu.inugram.helpers.accounts.BotAccountHelper.ensurePolling()
    }

    @JvmStatic
    fun onResume(launchActivity: LaunchActivity) {
        SplashScreenHelper.sync(launchActivity)
        RecentsPrivacyHelper.sync(launchActivity)
        if (InuConfig.PILL_STACK_GHOST_UNTIL.value != 0L) desu.inugram.helpers.pillstack.PillTimers.restoreGhost()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MonetHelper.refreshMonetThemeIfChanged()
        }
        val bg = Theme.getColor(Theme.key_windowBackgroundWhite)
        launchActivity.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg))
        CrashReporter.maybeShowReportSheet(launchActivity)
        desu.inugram.helpers.accounts.BotAccountHelper.ensurePolling()
        desu.inugram.helpers.LogsHelper.trimIfNeeded()
        ProxyVpnHelper.reconcile()
        DrawerHelper.refreshUpdateState()
        desu.inugram.helpers.security.GhostHelper.syncPresence(org.telegram.messenger.UserConfig.selectedAccount)
        // #if PLUGINS
        PluginManager.onAppInteractive()
        desu.inugram.helpers.plugins.PluginCrashDialog.maybeShow(launchActivity)
        // #endif
    }

    @JvmStatic
    fun onFragmentResume(fragment: BaseFragment) {
        LinkedChatsHelper.onFragmentResume(fragment)
        if (InuConfig.ALLOW_SCREENSHOTS.value) {
            val window = fragment.parentActivity?.window
            if (window != null && window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) {
                FlagSecureReason.inu_update(window)
            }
        }
    }

    @JvmStatic
    fun onFragmentPause(fragment: BaseFragment) {
        LinkedChatsHelper.onFragmentPause(fragment)
    }

    @JvmStatic
    fun syncDoubleTapDelay() {
        val delay = InuConfig.DOUBLE_TAP_DELAY.value
        GestureDetectorFixDoubleTap.GestureDetectorCompatImplBase.DOUBLE_TAP_TIMEOUT = delay
        GestureDetector2.DOUBLE_TAP_TIMEOUT = delay
    }

    @JvmStatic
    fun syncChatInputRowHeight() {
        val height = NonIslandHelper.chatInputRowHeight()
        val delta = (height - 44) / 2
        ChatActivityEnterView.DEFAULT_HEIGHT = height
        ChatActivityEnterView.inu_FIELD_PADDING_TOP = 9 + delta
        ChatActivityEnterView.inu_FIELD_PADDING_BOTTOM = 10 + delta
        ChatActivityEnterView.inu_ICON_PADDING = 7.5f + delta
    }

    @JvmStatic
    fun getCurrentAppIconLicense(): CharSequence {
        val current = LauncherIconController.LauncherIcon.entries
            .firstOrNull { LauncherIconController.isEnabled(it) }
        val resId = when (current) {
            LauncherIconController.LauncherIcon.DEFAULT,
            LauncherIconController.LauncherIcon.OLD -> R.string.InuAppIconLicenseInugram
            else -> if (current?.concept == true) R.string.InuAppIconLicenseConcept else R.string.InuAppIconLicenseTelegram
        }
        return AndroidUtilities.replaceTags(getString(resId))
    }
}
