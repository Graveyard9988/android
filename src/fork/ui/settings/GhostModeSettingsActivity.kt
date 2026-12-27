package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.security.GhostHelper
import desu.inugram.helpers.InuUtils
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class GhostModeSettingsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuGhostMode)

    private val ghostGroup = ExpandableBoolGroup(
        LocaleController.getString(R.string.InuGhostFeatures),
        listOf(
            ExpandableBoolGroup.Option(R.string.InuGhostHideRead, InuConfig.GHOST_HIDE_READ, TOGGLE_HIDE_READ),
            ExpandableBoolGroup.Option(R.string.InuGhostHideVoiceRead, InuConfig.GHOST_HIDE_VOICE_READ, TOGGLE_HIDE_VOICE_READ),
            ExpandableBoolGroup.Option(R.string.InuGhostHideStoryRead, InuConfig.GHOST_HIDE_STORY_READ, TOGGLE_HIDE_STORY_READ),
            ExpandableBoolGroup.Option(R.string.InuGhostHidePostViews, InuConfig.GHOST_HIDE_POST_VIEWS, TOGGLE_HIDE_POST_VIEWS),
            ExpandableBoolGroup.Option(R.string.InuGhostHideTyping, InuConfig.GHOST_HIDE_TYPING, TOGGLE_HIDE_TYPING),
            ExpandableBoolGroup.Option(R.string.InuGhostLiveAnonymous, InuConfig.GHOST_LIVE_ANONYMOUS, TOGGLE_LIVE_ANONYMOUS),
        ),
        sectionId = SECTION_GHOST_MODE,
    ).apply {
        expanded = true
        pinnedValue = { option ->
            when (GhostHelper.lockState(option.config)) {
                GhostHelper.OVERRIDE_ALWAYS -> true
                GhostHelper.OVERRIDE_NEVER -> false
                else -> null
            }
        }
    }

    // entiny: the overrides page, the pill and the drawer change state this page renders (master switch, live fallback availability)
    override fun onResume() {
        super.onResume()
        listView?.adapter?.update(true)
    }

    // entiny: global ghost per chat type; per-chat overrides ignore these
    private val scopeGroup = ExpandableBoolGroup(
        LocaleController.getString(R.string.InuGhostScope),
        listOf(
            ExpandableBoolGroup.Option(R.string.InuGhostScopeUsers, InuConfig.GHOST_SCOPE_USERS),
            ExpandableBoolGroup.Option(R.string.InuGhostScopeGroups, InuConfig.GHOST_SCOPE_GROUPS),
            ExpandableBoolGroup.Option(R.string.InuGhostScopeChannels, InuConfig.GHOST_SCOPE_CHANNELS),
        ),
    )

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(
            UItem.asCheck(TOGGLE_MASTER, LocaleController.getString(R.string.InuGhostModeMaster))
                .setChecked(GhostHelper.isGhostActive())
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuGhostModeInfo)))
        val masterOn = GhostHelper.isGhostActive()
        scopeGroup.enabled = masterOn || InuConfig.GHOST_LOCKS.value.isNotEmpty()
        ghostGroup.addTo(items) {
            notifyGhostChanged()
            listView?.adapter?.update(true)
        }
        scopeGroup.addTo(items) {
            notifyGhostChanged()
            listView?.adapter?.update(true)
        }
        items.add(mkSubPageButton(BUTTON_MANAGE_OVERRIDES, LocaleController.getString(R.string.InuGhostOverrides)))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuGhostOverridesHint)))

        items.add(
            UItem.asButton(
                BUTTON_PRESENCE_MODE,
                LocaleController.getString(R.string.InuGhostPresenceMode),
                presenceModeLabel(),
            ).setEnabled(masterOn)
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuGhostPresenceModeInfo)))
        items.add(
            UItem.asButton(
                BUTTON_LIVE_FALLBACK,
                LocaleController.getString(R.string.InuGhostLiveFallback),
                liveFallbackLabel(),
            ).setEnabled(liveFallbackEnabled())
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuGhostLiveInfo)))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuSettingsSectionSending)))
        items.add(
            UItem.asButton(
                BUTTON_SILENT_SEND,
                LocaleController.getString(R.string.InuGhostSilentSend),
                silentSendLabel(),
            )
        )
        items.add(mkTwoLineCheckItem(TOGGLE_SCHEDULE_SEND, R.string.InuGhostScheduleSend, R.string.InuGhostScheduleSendInfo, InuConfig.GHOST_SCHEDULE_SEND.value))
        items.add(mkTwoLineCheckItem(TOGGLE_OFFLINE_AFTER_SEND, R.string.InuOfflineAfterBackgroundSend, R.string.InuOfflineAfterBackgroundSendInfo, InuConfig.OFFLINE_AFTER_BACKGROUND_SEND.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuGhostOverrideReadTitle)))
        items.add(
            UItem.asCheck(
                TOGGLE_READ_ON_SEND,
                LocaleController.getString(R.string.InuGhostReadOnSend),
            ).setChecked(InuConfig.GHOST_READ_ON_SEND.value)
        )
        items.add(mkTwoLineCheckItem(TOGGLE_MARK_READ_LOCALLY, R.string.InuGhostMarkReadLocally, R.string.InuGhostMarkReadLocallyInfo, InuConfig.GHOST_MARK_READ_LOCALLY.value))
        items.add(mkTwoLineCheckItem(TOGGLE_HIDE_SEEN_MENTIONS, R.string.InuGhostHideSeenMentions, R.string.InuGhostHideSeenMentionsInfo, InuConfig.GHOST_HIDE_SEEN_MENTIONS.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuConfirmationsSection)))
        items.add(mkTwoLineCheckItem(TOGGLE_STORY_ALERT, R.string.InuGhostStoryAlert, R.string.InuGhostStoryAlertInfo, InuConfig.GHOST_STORY_ALERT.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuCategoryAppearance)))
        items.add(mkTwoLineCheckItem(TOGGLE_HIDE_APP_BAR_ICON, R.string.InuGhostHideAppBarIcon, R.string.InuGhostHideAppBarIconInfo, InuConfig.GHOST_HIDE_APP_BAR_ICON.value))
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_HIDE_DIALOG_LIST_ICON,
                R.string.InuGhostHideDialogListIcon,
                R.string.InuGhostHideDialogListIconInfo,
                InuConfig.GHOST_HIDE_DIALOG_LIST_ICON.value,
                slug = "ghost-hide-dialog-list-icon",
            )
        )
        items.add(mkTwoLineCheckItem(TOGGLE_LAUNCHER_SHORTCUT, R.string.InuGhostModeLauncherShortcut, R.string.InuGhostModeLauncherShortcutInfo, InuConfig.GHOST_MODE_LAUNCHER_SHORTCUT.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuStalkerPresence)))
        items.add(mkSubPageButton(BUTTON_PRESENCE_WATCH_LIST, R.drawable.entiny_watch_list, LocaleController.getString(R.string.InuPresenceWatchList)))
        items.add(mkTwoLineCheckItem(TOGGLE_PRESENCE_LOGGER_NOTIFY, R.string.InuPresenceLoggerNotify, R.string.InuPresenceLoggerNotifyInfo, InuConfig.PRESENCE_LOGGER_NOTIFY.value))
        items.add(UItem.asShadow(null))
    }

    // entiny: the main title listens for mainUserInfoChanged, chat list rows only rebind their ghost icon on updateInterfaces
    private fun notifyGhostChanged() {
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged)
        GhostHelper.postInterfacesUpdate()
    }

    private fun liveFallbackEnabled(): Boolean =
        GhostHelper.hides(InuConfig.GHOST_LIVE_ANONYMOUS) || GhostHelper.hasLiveAlwaysOverride()

    private fun liveFallbackLabel(): String = liveFallbackLabels()[InuConfig.GHOST_LIVE_FALLBACK.value.coerceIn(0, 2)]

    private fun liveFallbackLabels(): List<String> = listOf(
        LocaleController.getString(R.string.InuGhostLiveFallbackAsk),
        LocaleController.getString(R.string.InuGhostLiveFallbackJoin),
        LocaleController.getString(R.string.InuGhostLiveFallbackSkip),
    )

    private fun presenceModeLabel(): String = when (InuConfig.GHOST_PRESENCE_MODE.value) {
        InuConfig.GhostPresenceModeItem.HIDDEN -> LocaleController.getString(R.string.InuGhostPresenceModeHidden)
        InuConfig.GhostPresenceModeItem.DELAYED -> LocaleController.getString(R.string.InuGhostPresenceModeDelayed)
        else -> LocaleController.getString(R.string.InuGhostPresenceModeNormal)
    }

    private fun silentSendLabel(): String = when (InuConfig.GHOST_SILENT_SEND.value) {
        InuConfig.GhostSilentModeItem.OFF -> LocaleController.getString(R.string.InuGhostSilentSendOff)
        else -> LocaleController.getString(R.string.InuGhostSilentSendGhost)
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val option = ghostGroup.options.firstOrNull { it.id == item.id }
            ?: return super.onLongClick(item, view, position, x, y)
        val menu = org.telegram.ui.Components.ItemOptions.makeOptions(this, view).setLongPressSelectionEnabled(false)
        val current = GhostHelper.lockState(option.config)
        for (state in GhostHelper.OVERRIDE_DEFAULT..GhostHelper.OVERRIDE_NEVER) {
            menu.addChecked(state == current, GhostHelper.overrideLabel(state)) {
                GhostHelper.setLock(option.config, state)
                notifyGhostChanged()
                listView?.adapter?.update(true)
            }
        }
        if (hasTruncatedText(view)) addFullTextOption(menu, item)
        addCopyLinkOption(menu, item)
        menu.show()
        return true
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (ghostGroup.options.any { it.id == item.id && ghostGroup.pinnedValue(it) != null }) {
            onLongClick(item, view, position, x, y)
            return
        }
        if (ghostGroup.handleClick(item, view) { _ ->
            notifyGhostChanged()
            listView?.adapter?.update(true)
        }) return
        if (scopeGroup.handleClick(item, view) { _ ->
            notifyGhostChanged()
            listView?.adapter?.update(true)
        }) return
        when (item.id) {
            TOGGLE_MASTER -> {
                val new = GhostHelper.toggleGhostMode()
                setCellChecked(view, new)
                listView?.adapter?.update(true)
            }
            BUTTON_PRESENCE_MODE -> if (GhostHelper.isGhostActive()) RadioItemOptions.show(
                this, view,
                listOf(
                    LocaleController.getString(R.string.InuGhostPresenceModeNormal),
                    LocaleController.getString(R.string.InuGhostPresenceModeHidden),
                    LocaleController.getString(R.string.InuGhostPresenceModeDelayed),
                ),
                InuConfig.GHOST_PRESENCE_MODE.value,
            ) { which ->
                InuConfig.GHOST_PRESENCE_MODE.value = which
                GhostHelper.syncPresenceAll()
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged)
                listView?.adapter?.update(true)
            }
            BUTTON_LIVE_FALLBACK -> if (liveFallbackEnabled()) RadioItemOptions.show(
                this, view,
                liveFallbackLabels(),
                InuConfig.GHOST_LIVE_FALLBACK.value,
            ) { which ->
                InuConfig.GHOST_LIVE_FALLBACK.value = which
                listView?.adapter?.update(true)
            }
            BUTTON_SILENT_SEND -> RadioItemOptions.show(
                this, view,
                listOf(
                    LocaleController.getString(R.string.InuGhostSilentSendOff),
                    LocaleController.getString(R.string.InuGhostSilentSendGhost),
                ),
                if (InuConfig.GHOST_SILENT_SEND.value == InuConfig.GhostSilentModeItem.OFF) 0 else 1,
            ) { which ->
                InuConfig.GHOST_SILENT_SEND.value = if (which == 0) InuConfig.GhostSilentModeItem.OFF else InuConfig.GhostSilentModeItem.GHOST
                listView?.adapter?.update(true)
            }
            TOGGLE_OFFLINE_AFTER_SEND -> {
                val new = InuConfig.OFFLINE_AFTER_BACKGROUND_SEND.toggle()
                setCellChecked(view, new)
            }
            TOGGLE_SCHEDULE_SEND -> {
                val new = InuConfig.GHOST_SCHEDULE_SEND.toggle()
                setCellChecked(view, new)
            }
            TOGGLE_STORY_ALERT -> {
                val new = InuConfig.GHOST_STORY_ALERT.toggle()
                setCellChecked(view, new)
            }
            BUTTON_MANAGE_OVERRIDES -> presentFragment(GhostChatOverridesSettingsActivity())
            TOGGLE_READ_ON_SEND -> {
                val new = InuConfig.GHOST_READ_ON_SEND.toggle()
                setCellChecked(view, new)
            }
            TOGGLE_MARK_READ_LOCALLY -> {
                val new = InuConfig.GHOST_MARK_READ_LOCALLY.toggle()
                setCellChecked(view, new)
            }
            TOGGLE_HIDE_SEEN_MENTIONS -> {
                val new = InuConfig.GHOST_HIDE_SEEN_MENTIONS.toggle()
                setCellChecked(view, new)
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_ALL)
            }
            TOGGLE_HIDE_APP_BAR_ICON -> {
                val new = InuConfig.GHOST_HIDE_APP_BAR_ICON.toggle()
                view.updateSettingsCheck(new)
                listView?.adapter?.update(true)
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged)
            }
            TOGGLE_HIDE_DIALOG_LIST_ICON -> {
                view.updateSettingsCheck(InuConfig.GHOST_HIDE_DIALOG_LIST_ICON.toggle())
                listView?.adapter?.update(true)
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.updateInterfaces, 0)
            }
            TOGGLE_LAUNCHER_SHORTCUT -> {
                val new = InuConfig.GHOST_MODE_LAUNCHER_SHORTCUT.toggle()
                setCellChecked(view, new)
                parentActivity?.let { desu.inugram.helpers.ShortcutHelper.sync(it) }
            }
            BUTTON_PRESENCE_WATCH_LIST -> presentFragment(PresenceWatchListSettingsActivity())
            TOGGLE_PRESENCE_LOGGER_NOTIFY -> view.updateSettingsCheck(InuConfig.PRESENCE_LOGGER_NOTIFY.toggle())
        }
    }

    companion object {
        private val TOGGLE_MASTER = InuUtils.generateId()
        private val SECTION_GHOST_MODE = InuUtils.generateId()
        private val TOGGLE_HIDE_READ = InuUtils.generateId()
        private val TOGGLE_READ_ON_SEND = InuUtils.generateId()
        private val TOGGLE_MARK_READ_LOCALLY = InuUtils.generateId()
        private val TOGGLE_HIDE_SEEN_MENTIONS = InuUtils.generateId()
        private val TOGGLE_HIDE_VOICE_READ = InuUtils.generateId()
        private val TOGGLE_HIDE_STORY_READ = InuUtils.generateId()
        private val TOGGLE_HIDE_POST_VIEWS = InuUtils.generateId()
        private val TOGGLE_HIDE_TYPING = InuUtils.generateId()
        private val BUTTON_PRESENCE_MODE = InuUtils.generateId()
        private val TOGGLE_LIVE_ANONYMOUS = InuUtils.generateId()
        private val BUTTON_LIVE_FALLBACK = InuUtils.generateId()
        private val TOGGLE_HIDE_APP_BAR_ICON = InuUtils.generateId()
        private val TOGGLE_HIDE_DIALOG_LIST_ICON = InuUtils.generateId()
        private val TOGGLE_LAUNCHER_SHORTCUT = InuUtils.generateId()
        private val BUTTON_MANAGE_OVERRIDES = InuUtils.generateId()
        private val BUTTON_SILENT_SEND = InuUtils.generateId()
        private val TOGGLE_STORY_ALERT = InuUtils.generateId()
        private val TOGGLE_SCHEDULE_SEND = InuUtils.generateId()
        private val TOGGLE_OFFLINE_AFTER_SEND = InuUtils.generateId()
        private val BUTTON_PRESENCE_WATCH_LIST = InuUtils.generateId()
        private val TOGGLE_PRESENCE_LOGGER_NOTIFY = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "ghost-mode",
            titleRes = R.string.InuGhostMode,
            iconRes = R.drawable.entiny_ghost,
            factory = ::GhostModeSettingsActivity,
            parentTitleRes = R.string.InuRootPrivacy,
            entries = listOf(
                SearchRegistry.Entry("ghost-mode-master", R.string.InuGhostModeMaster, TOGGLE_MASTER),
                SearchRegistry.Entry("ghost-mode-section", R.string.InuGhostMode, SECTION_GHOST_MODE),
                SearchRegistry.Entry("ghost-hide-read", R.string.InuGhostHideRead, TOGGLE_HIDE_READ),
                SearchRegistry.Entry("ghost-read-on-send", R.string.InuGhostReadOnSend, TOGGLE_READ_ON_SEND),
                SearchRegistry.Entry("ghost-mark-read-locally", R.string.InuGhostMarkReadLocally, TOGGLE_MARK_READ_LOCALLY),
                SearchRegistry.Entry("ghost-hide-seen-mentions", R.string.InuGhostHideSeenMentions, TOGGLE_HIDE_SEEN_MENTIONS),
                SearchRegistry.Entry("ghost-hide-voice-read", R.string.InuGhostHideVoiceRead, TOGGLE_HIDE_VOICE_READ),
                SearchRegistry.Entry("ghost-hide-story-read", R.string.InuGhostHideStoryRead, TOGGLE_HIDE_STORY_READ),
                SearchRegistry.Entry("ghost-hide-post-views", R.string.InuGhostHidePostViews, TOGGLE_HIDE_POST_VIEWS),
                SearchRegistry.Entry("ghost-hide-typing", R.string.InuGhostHideTyping, TOGGLE_HIDE_TYPING),
                SearchRegistry.Entry("ghost-live-anonymous", R.string.InuGhostLiveAnonymous, TOGGLE_LIVE_ANONYMOUS),
                SearchRegistry.Entry("ghost-live-fallback", R.string.InuGhostLiveFallback, BUTTON_LIVE_FALLBACK),
                SearchRegistry.Entry("ghost-presence-mode", R.string.InuGhostPresenceMode, BUTTON_PRESENCE_MODE),
                SearchRegistry.Entry("ghost-auto-offline", R.string.InuGhostPresenceModeDelayed, BUTTON_PRESENCE_MODE),
                SearchRegistry.Entry("ghost-silent-send", R.string.InuGhostSilentSend, BUTTON_SILENT_SEND),
                SearchRegistry.Entry("ghost-schedule-send", R.string.InuGhostScheduleSend, TOGGLE_SCHEDULE_SEND),
                SearchRegistry.Entry("offline-after-background-send", R.string.InuOfflineAfterBackgroundSend, TOGGLE_OFFLINE_AFTER_SEND),
                SearchRegistry.Entry("ghost-story-alert", R.string.InuGhostStoryAlert, TOGGLE_STORY_ALERT),
                SearchRegistry.Entry("ghost-hide-app-bar-icon", R.string.InuGhostHideAppBarIcon, TOGGLE_HIDE_APP_BAR_ICON),
                SearchRegistry.Entry("ghost-hide-dialog-list-icon", R.string.InuGhostHideDialogListIcon, TOGGLE_HIDE_DIALOG_LIST_ICON),
                SearchRegistry.Entry("ghost-launcher-shortcut", R.string.InuGhostModeLauncherShortcut, TOGGLE_LAUNCHER_SHORTCUT),
                SearchRegistry.Entry("ghost-chat-overrides", R.string.InuGhostOverrides, BUTTON_MANAGE_OVERRIDES),
                SearchRegistry.Entry("presence-watch-list-open", R.string.InuPresenceWatchList, BUTTON_PRESENCE_WATCH_LIST),
                SearchRegistry.Entry("presence-logger-notify", R.string.InuPresenceLoggerNotify, TOGGLE_PRESENCE_LOGGER_NOTIFY),
            ),
        )
    }
}
