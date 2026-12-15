package desu.inugram.ui.settings.schemas

import org.telegram.ui.Components.UItem
import desu.inugram.helpers.calendar.CalendarRegions
import desu.inugram.helpers.calendar.CalendarPro
import android.os.Build
import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.DialogPreviewHelper
import desu.inugram.helpers.dialogs.DialogsFabHelper
import desu.inugram.helpers.dialogs.DrawerHelper
import desu.inugram.helpers.dialogs.FolderHelper
import desu.inugram.helpers.dialogs.MainTabsHelper
import desu.inugram.helpers.dialogs.RecentChatsHelper
import desu.inugram.helpers.dialogs.UnreadFirstHelper
import desu.inugram.ui.BookmarksManagerActivity
import desu.inugram.ui.settings.*
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.Components.BulletinFactory

internal object InterfaceSchemas {
    val INTERFACE = schema("interface", R.string.InuRootInterface, R.drawable.entiny_appearance) {
        section(R.string.InuLayout) {
            link(R.string.InuChatList, R.drawable.entiny_chat_list, slug = "chat-list-open") { SchemaPageActivity(DIALOGS) }
            link(R.string.InuFolders, R.drawable.settings_folders, slug = "folders-open") { SchemaPageActivity(FOLDERS) }
            link(R.string.InuFeed, R.drawable.inu_news_outline, slug = "feed-open") { FeedExcludedChannelsSettingsActivity() }
            link(R.string.InuBottomTabs, R.drawable.entiny_dock_bottom, slug = "bottom-tabs-open") { SchemaPageActivity(BOTTOM_TABS) }
            link(R.string.InuSideMenu, R.drawable.entiny_side_menu, slug = "side-menu-open") { SchemaPageActivity(SIDE_MENU) }
        }
        section(R.string.InuCategoryAppearance) {
            link(R.string.InuChatHeaderSettings, R.drawable.entiny_chat_header, slug = "chat-header-settings") { ChatHeaderSettingsActivity() }
            link(R.string.InuProfilePage, R.drawable.entiny_profile_accounts, slug = "profile-open") { SchemaPageActivity(AppearanceSchemas.PROFILE) }
            link(R.string.InuStylePage, R.drawable.entiny_appearance, slug = "style-open") { SchemaPageActivity(AppearanceSchemas.STYLE) }
            link(R.string.InuCleanup, R.drawable.entiny_hide_clutter, slug = "cleanup-open") { SchemaPageActivity(AppearanceSchemas.CLEANUP) }
            link(R.string.InuCalendarPro, R.drawable.msg_calendar2, slug = "calendar-pro-open") { SchemaPageActivity(CALENDAR_PRO) }
        }
    }

    val FOLDERS = schema("folders", R.string.InuFolders, R.drawable.settings_folders, R.string.InuRootInterface) {
        section {
            toggle(
                InuConfig.FOLDER_GROUPS, R.string.InuFolderGroups, R.string.InuFolderGroupsInfo,
                onChange = { page, _ -> page.notifyAllAccounts(NotificationCenter.dialogFiltersUpdated) },
            )
            link(
                R.string.InuFolderGroupsManage, R.drawable.settings_folders,
                visible = { InuConfig.FOLDER_GROUPS.value }, slug = "folder-groups-manage", chevron = true,
            ) { FolderGroupsActivity() }
        }
        section(R.string.TopicsLayoutTabs) {
            custom("folders-preview", R.string.InuFolders, build = DialogsSettingsHelper::filterPreviewItem)
            button(
                "folders-display-mode", R.string.InuShowOnTabs,
                value = { DialogsSettingsHelper.foldersDisplayLabel() },
                click = DialogsSettingsHelper::showFoldersDisplayMode,
            )
            toggle(
                InuConfig.TAB_INDICATOR_STROKE, R.string.InuTabIndicatorStroke,
                onChange = { page, _ ->
                    DialogsSettingsHelper.filterPreview(page)?.refreshVisuals()
                    page.notifyAllAccounts(NotificationCenter.dialogFiltersUpdated)
                },
            )
            choice(
                InuConfig.FOLDERS_UNREAD_COUNTER_MODE, R.string.InuFoldersUnreadCounter,
                listOf(
                    R.string.InuFoldersUnreadCounterHide,
                    R.string.InuFoldersUnreadCounterRegular,
                    R.string.InuFoldersUnreadCounterExcludeMuted,
                    R.string.InuFoldersUnreadCounterExcludeMutedNonDms,
                ),
                onChange = { page ->
                    DialogsSettingsHelper.filterPreview(page)?.apply {
                        refreshCounters()
                        refresh()
                    }
                    DialogsSettingsHelper.resetUnreadCounters()
                    page.rebuildAll()
                },
            )
            toggle(
                InuConfig.HIDE_ALL_CHATS_TAB, R.string.InuHideAllChatsTab, R.string.InuHideAllChatsTabInfo,
                onChange = { page, enabled ->
                    DialogsSettingsHelper.filterPreview(page)?.refresh()
                    page.notifyAllAccounts(NotificationCenter.dialogFiltersUpdated)
                    if (enabled && !FolderHelper.shouldSkipDefaultTab(MessagesController.getInstance(UserConfig.selectedAccount).dialogFilters.size)) {
                        BulletinFactory.of(page)
                            .createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.InuHideAllChatsTabKept))
                            .show()
                    }
                },
            )
            toggle(
                InuConfig.FOLDER_TABS_AT_BOTTOM, R.string.InuFolderTabsAtBottom,
                visible = { FolderHelper.canShowTabsAtBottom() },
                onChange = { page, _ -> page.rebuildAll() },
            )
            toggle(InuConfig.REMEMBER_SELECTED_FOLDER, R.string.InuRememberSelectedFolder, R.string.InuRememberSelectedFolderInfo)
            toggle(InuConfig.FOLDERS_INFINITE_SWIPE, R.string.InuFoldersInfiniteSwipe, R.string.InuFoldersInfiniteSwipeInfo)
        }
        section(R.string.InuChatActions) {
            toggle(InuConfig.SUGGEST_FOLDER_AFTER_JOIN, R.string.InuSuggestFolderAfterJoin, R.string.InuSuggestFolderAfterJoinInfo)
            toggle(InuConfig.ADD_TO_FOLDER_IN_FOLDER, R.string.InuAddToFolderInFolder, R.string.InuAddToFolderInFolderInfo)
            toggle(InuConfig.ADD_TO_FOLDER_IN_CHAT, R.string.InuAddToFolderInChat, R.string.InuAddToFolderInChatInfo)
        }
    }

    val DIALOGS = schema("dialogs", R.string.InuChatList, R.drawable.entiny_chat_list, R.string.InuRootInterface) {
        section {
            link(R.string.InuPillStack, R.drawable.entiny_layers, slug = "pill-stack-open") { PillStackSettingsActivity() }
            link(R.string.InuBookmarks, R.drawable.entiny_bookmarks, slug = "bookmarks-open") { BookmarksManagerActivity() }
            toggle(InuConfig.HIDE_DIALOGS_MENU, R.string.InuHideDialogsMenu, onChange = { page, _ -> page.rebuildSoft() })
            link(R.string.InuDialogsMenuOrder, R.drawable.entiny_compact_view, slug = "dialogs-menu-order") { DialogsMenuOrderActivity() }
        }
        section(R.string.InuCategoryAppearance) {
            toggle(InuConfig.IOS_CHAT_LIST, R.string.InuIosChatList)
            button(
                "dialogs-title-text", R.string.InuTitleText,
                value = { DialogsSettingsHelper.titleTextLabel(InuConfig.DIALOGS_TITLE_TEXT.value) },
                click = DialogsSettingsHelper::showTitleText,
            )
            toggle(InuConfig.DIALOGS_TITLE_TEXT_OVERRIDE_ARCHIVE, R.string.InuTitleTextOverrideArchive, R.string.InuTitleTextOverrideArchiveInfo)
            slider(InuConfig.CHAT_LIST_AVATAR_PERCENT, R.string.InuChatListAvatarSize, 60f, 100f, 5f, format = { "${it.toInt()}%" })
            toggle(InuConfig.OLD_MENTION_INDICATOR, R.string.InuOldMentionIndicator, onChange = { page, _ -> page.rebuildAll() })
        }
        section(R.string.Archive) {
            toggle(InuConfig.HIDE_ARCHIVE_FROM_CHAT_LIST, R.string.InuHideArchive, onChange = { page, _ -> page.rebuildAll() })
            toggle(InuConfig.DISABLE_SWIPE_TO_UNARCHIVE, R.string.InuDisableSwipeToUnarchive)
        }
        section(R.string.InuSettingsSectionGestures) {
            button(
                "pull-down-action", R.string.InuPullDownAction,
                value = { DialogsSettingsHelper.pullDownActionLabel(InuConfig.PULL_DOWN_ACTION.value) },
                click = { page, _ -> DialogsSettingsHelper.showPullDownAction(page) },
            )
            toggle(InuConfig.DISABLE_SWIPE_TO_HIDE_GENERAL_TOPIC, R.string.InuDisableSwipeToHideGeneralTopic)
            toggle(InuConfig.DIALOG_AVATAR_OPENS_PROFILE, R.string.InuDialogAvatarOpensProfile, R.string.InuDialogAvatarOpensProfileInfo)
        }
        section(R.string.AccActionChatPreview) {
            toggle(InuConfig.INTERACTIVE_CHAT_PREVIEW, R.string.InuDisableChatPreviewExpand, R.string.InuDisableChatPreviewExpandInfo)
            toggle(InuConfig.CHAT_PREVIEW_BUTTONS, R.string.InuChatPreviewButtons, R.string.InuChatPreviewButtonsInfo)
            toggle(
                InuConfig.HIDE_DIALOG_PREVIEW, R.string.InuHideDialogPreview, R.string.InuHideDialogPreviewInfo,
                onChange = { _, _ -> DialogPreviewHelper.refresh() },
            )
        }
        section(R.string.CommunityChatVisibilitySection) {
            toggle(InuConfig.HIDE_BOT_WEBVIEW_DIALOGS, R.string.InuHideBotWebViewDialogs, onChange = { page, _ -> page.rebuildAll() })
            button(
                "community-display-mode", R.string.InuCommunityDisplayMode, R.drawable.entiny_profile_accounts,
                value = { DialogsSettingsHelper.communityDisplayModeLabel(InuConfig.COMMUNITY_DISPLAY_MODE.value) },
                click = { page, _ -> DialogsSettingsHelper.showCommunityDisplayMode(page) },
            )
            toggle(InuConfig.LINKED_CHATS, R.string.InuLinkedChats, R.string.InuLinkedChatsInfo, experimental = true, onChange = { page, _ -> page.rebuildAll() })
        }
        section(R.string.DownloadsTabs) {
            button(
                "always-show-downloads", R.string.InuAlwaysShowDownloads, R.drawable.inu_download_arrow,
                value = { SchemasActions.downloadsButtonLabel() },
                click = SchemasActions::showDownloadsButtonSelector,
            )
        }
        section(R.string.InuDialogsFab) {
            toggle(InuConfig.DIALOGS_FAB_HIDE, R.string.InuDialogsFabHide, onChange = { page, _ -> page.rebuildAll() })
            button(
                "fab-main-action", R.string.InuDialogsFabMainAction, R.drawable.entiny_add,
                value = { DialogsFabHelper.Action.fromValue(InuConfig.DIALOGS_FAB_MAIN_ACTION.value).label() },
                click = { page, view -> DialogsSettingsHelper.showFabAction(page, view, InuConfig.DIALOGS_FAB_MAIN_ACTION) },
            )
            button(
                "fab-secondary-action", R.string.InuDialogsFabSecondaryAction,
                value = { DialogsFabHelper.Action.fromValue(InuConfig.DIALOGS_FAB_SECONDARY_ACTION.value).label() },
                click = { page, view -> DialogsSettingsHelper.showFabAction(page, view, InuConfig.DIALOGS_FAB_SECONDARY_ACTION) },
            )
            toggle(InuConfig.DIALOGS_FAB_HIDE_ON_SCROLL, R.string.InuDialogsFabHideOnScroll)
            toggle(InuConfig.DIALOGS_FAB_LEFT_SIDE, R.string.InuDialogsFabLeftSide, onChange = { page, _ -> page.rebuildAll() })
        }
        section(R.string.InuUnreadSection) {
            toggle(InuConfig.UNREAD_CHATS_FIRST, R.string.InuUnreadChatsFirst, onChange = { _, _ -> UnreadFirstHelper.refresh() })
            toggle(InuConfig.UNREAD_CHATS_FIRST_PINNED, R.string.InuUnreadChatsFirstPinned, onChange = { _, _ -> UnreadFirstHelper.refresh() })
            toggle(InuConfig.UNREAD_CHATS_ALPHABETICAL, R.string.InuUnreadChatsAlphabetical, R.string.InuUnreadChatsAlphabeticalInfo, onChange = { _, _ -> UnreadFirstHelper.refresh() })
        }
        section {
            toggle(
                InuConfig.RECENT_CHATS_ENABLED, R.string.InuRecentChats, R.string.InuRecentChatsStyleInfo,
                onChange = { page, on ->
                    if (on) RecentChatsHelper.showInMenus()
                    page.refresh()
                    RecentChatsHelper.notifyChanged()
                },
            )
            custom(
                "recent-chats-style", R.string.InuRecentChatsStyle,
                visible = { InuConfig.RECENT_CHATS_ENABLED.value },
                build = { page, id -> RecentChatsPicker.item(page, id, styles = true) },
            )
            custom(
                "recent-chats-limit", R.string.InuRecentChatsLimit,
                visible = { InuConfig.RECENT_CHATS_ENABLED.value },
                build = { page, id -> RecentChatsPicker.item(page, id, styles = false) },
            )
            toggle(
                InuConfig.HIDE_RECENT_CHATS_SHORTCUTS, R.string.InuHideRecentChatsShortcuts, R.string.InuHideRecentChatsShortcutsInfo,
                visible = { InuConfig.RECENT_CHATS_ENABLED.value },
                onChange = { page, _ -> MediaDataController.getInstance(page.currentAccount).buildShortcuts() },
            )
            button(
                "clear-recent-chats", R.string.InuClearRecentChats, R.drawable.entiny_clear_recent_chats,
                visible = { InuConfig.RECENT_CHATS_ENABLED.value },
                red = true,
                value = { page -> RecentChatsHelper.count(page.currentAccount)?.toString() },
                click = { page, _ -> SchemasActions.confirmClearRecentChats(page) },
            )
        }
        section(R.string.InuMutualContactSection) {
            toggle(InuConfig.SHOW_MUTUAL_CONTACT_ICON, R.string.InuShowMutualContactIcon, R.string.InuShowMutualContactIconInfo)
            toggle(
                InuConfig.SHOW_MUTUAL_CONTACT_IN_CHATS, R.string.InuShowMutualContactInChats, R.string.InuShowMutualContactInChatsInfo,
                visible = { InuConfig.SHOW_MUTUAL_CONTACT_ICON.value },
            )
            toggle(
                InuConfig.MUTUAL_CONTACT_ICON_LEFT, R.string.InuMutualContactIconLeft, R.string.InuMutualContactIconLeftInfo,
                visible = { InuConfig.SHOW_MUTUAL_CONTACT_ICON.value },
            )
        }
    }

    val BOTTOM_TABS = schema("bottom-tabs", R.string.InuBottomTabs, R.drawable.entiny_dock_bottom, R.string.InuRootInterface) {
        val visibleWhenShown = { !InuConfig.BOTTOM_TABS_HIDE.value }
        section {
            custom(null, R.string.InuBottomTabs, visible = visibleWhenShown, build = BottomTabsSettings::previewItem)
            toggle(
                InuConfig.BOTTOM_TABS_HIDE, R.string.InuBottomTabsHide, R.string.InuBottomTabsHideInfo,
                onChange = { page, _ ->
                    page.refresh()
                    page.rebuildAll()
                },
            )
        }
        section(visible = visibleWhenShown) {
            button(
                "bottom-tabs-style", R.string.InuBottomTabsStyle,
                value = { BottomTabsSettings.styleLabel() },
                click = BottomTabsSettings::showStyle,
            )
        }
        section(footerRes = R.string.InuBottomTabsOrderInfo, visible = visibleWhenShown) {
            reorder(
                "bottom-tabs-preview", R.string.InuBottomTabsOrder,
                build = { BottomTabsSettings.orderRows(it).build() },
                save = { page, entries -> BottomTabsSettings.orderRows(page).save(entries) },
            )
        }
        section(R.string.InuCategoryAppearance, visible = visibleWhenShown) {
            toggle(
                InuConfig.BOTTOM_TABS_COMPACT_MODE, R.string.InuCompactMode, R.string.InuCompactModeInfo,
                visible = { !MainTabsHelper.isV2 },
                onChange = { page, _ -> BottomTabsSettings.changed(page) },
            )
            slider(
                InuConfig.BOTTOM_TABS_LIFT, R.string.InuBottomTabsLift, 0f, 48f,
                format = { "${it.toInt()} dp" },
                visible = { MainTabsHelper.isCompact && !MainTabsHelper.isMaterial },
                onChanged = BottomTabsSettings::refreshPreview,
                onReleased = { page -> page.showRestart() },
            )
            choice(
                InuConfig.BOTTOM_TABS_WIDTH, R.string.InuBottomTabsWidth,
                listOf(R.string.InuMonetThemeAuto, R.string.InuForwardHeaderModeCompact, R.string.InuBottomTabsWidthStandard, R.string.InuBottomTabsWidthWide),
                visible = { !MainTabsHelper.isMaterial },
                onChange = BottomTabsSettings::changed,
            )
            toggle(InuConfig.BOTTOM_TABS_HIDE_BADGES, R.string.InuBottomTabsHideBadges, onChange = { page, _ -> BottomTabsSettings.changed(page) })
            toggle(InuConfig.BOTTOM_TABS_HIDE_PROFILE_AVATAR, R.string.InuBottomTabsHideProfileAvatar, onChange = { page, _ -> BottomTabsSettings.changed(page) })
            toggle(InuConfig.BOTTOM_TABS_HIDE_FADE, R.string.InuBottomTabsHideFade, onChange = { page, _ -> BottomTabsSettings.changed(page) })
            slider(
                InuConfig.IOS_BOTTOM_BAR_TRANSPARENCY, R.string.InuIosBottomBarTransparency,
                0f, InuConfig.IOS_BOTTOM_BAR_MAX_TRANSPARENCY.toFloat(),
                format = { "${it.toInt()}%" },
                visible = { MainTabsHelper.isIos },
                onChanged = BottomTabsSettings::refreshPreview,
                onReleased = { desu.inugram.helpers.theme.GlassGlareHelper.invalidateLiquidGlass() },
            )
        }
        section(R.string.Search, visible = visibleWhenShown) {
            toggle(
                InuConfig.BOTTOM_TABS_SEARCH_SEPARATE, R.string.InuBottomTabsSeparateSearch, R.string.InuBottomTabsSeparateSearchInfo,
                visible = { !MainTabsHelper.isMaterial },
                onChange = BottomTabsSettings::onSeparateSearchChanged,
            )
            toggle(
                InuConfig.BOTTOM_TABS_HIDE_TOP_SEARCH, R.string.InuBottomTabsHideTopSearch, R.string.InuBottomTabsHideTopSearchInfo,
                onChange = { page, _ -> page.showRestart() },
            )
        }
        section(R.string.InuChatNavigation, visible = visibleWhenShown) {
            toggle(
                InuConfig.BOTTOM_TABS_HIDE_ON_SCROLL, R.string.InuBottomTabsHideOnScroll, R.string.InuBottomTabsHideOnScrollInfo,
                onChange = { page, _ -> BottomTabsSettings.refreshPreview(page) },
            )
            toggle(InuConfig.BOTTOM_TABS_DISABLE_PROFILE_SWIPE, R.string.InuBottomTabsDisableProfileSwipe, R.string.InuBottomTabsDisableProfileSwipeInfo)
            button(
                "start-tab", R.string.InuStartTab,
                value = { BottomTabsSettings.startTabLabel() },
                click = { page, _ -> BottomTabsSettings.showStartTab(page) },
            )
            toggle(
                InuConfig.IOS_CHATS_TAB_RETURNS_TO_FIRST_FOLDER, R.string.InuIosChatsTabFirstFolder, R.string.InuIosChatsTabFirstFolderInfo,
                visible = { MainTabsHelper.isIos },
            )
        }
        section(visible = visibleWhenShown) {
            button(
                "bottom-tabs-reset", R.string.InuMainTabsCustomizeReset, R.drawable.entiny_backup_reset,
                click = { page, _ -> BottomTabsSettings.resetMainTabs(page) },
            )
        }
    }

    val SIDE_MENU = schema("side-menu", R.string.InuSideMenu, R.drawable.entiny_side_menu, R.string.InuRootInterface) {
        section(R.string.InuSideMenu) {
            toggle(
                InuConfig.NAVIGATION_DRAWER, R.string.InuNavigationDrawer, R.string.InuNavigationDrawerInfo,
                onChange = { page, new ->
                    val needsRestart = DrawerHelper.setEnabled(page.getParentLayout(), new)
                    page.rebuildSoft()
                    if (needsRestart) page.showRestart()
                },
            )
            link(R.string.InuDrawerMenuOrder, R.drawable.entiny_side_menu, slug = "drawer-menu-open") { DrawerMenuOrderActivity() }
            toggle(
                InuConfig.DRAWER_BACK_GESTURE, R.string.InuDrawerBackGesture, R.string.InuDrawerBackGestureInfo,
                visible = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && InuConfig.NAVIGATION_DRAWER.value },
                onChange = { page, _ -> page.showRestart() },
            )
        }
        section(R.string.InuAccountsSection) {
            toggle(
                InuConfig.SHOW_DRAWER_ACCOUNTS, R.string.InuShowDrawerAccounts, R.string.InuShowDrawerAccountsInfo,
                visible = { InuConfig.NAVIGATION_DRAWER.value },
                onChange = { _, _ -> DrawerHelper.reloadItems() },
            )
            toggle(
                InuConfig.DRAWER_BOTTOM_ACCOUNTS, R.string.InuDrawerBottomAccounts,
                visible = { InuConfig.NAVIGATION_DRAWER.value },
                onChange = { page, _ ->
                    DrawerHelper.teardown(page.getParentLayout())
                    DrawerHelper.ensureSetup(page.getParentLayout())
                    page.rebuildSoft()
                },
            )
            toggle(
                InuConfig.DRAWER_SHOW_BADGE, R.string.InuDrawerShowBadge, R.string.InuDrawerShowBadgeInfo,
                visible = { InuConfig.NAVIGATION_DRAWER.value },
                onChange = { _, _ -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged) },
            )
        }
        section(R.string.InuLayout) {
            toggle(
                InuConfig.DRAWER_ITEMS_AT_BOTTOM, R.string.InuDrawerItemsAtBottom,
                visible = { InuConfig.NAVIGATION_DRAWER.value && InuConfig.DRAWER_BOTTOM_ACCOUNTS.value },
                onChange = { page, _ ->
                    page.rebuildSoft()
                    page.showRestart()
                },
            )
            toggle(
                InuConfig.DRAWER_FLOATING, R.string.InuDrawerFloating,
                visible = { InuConfig.NAVIGATION_DRAWER.value && InuConfig.DRAWER_BOTTOM_ACCOUNTS.value && InuConfig.DRAWER_ITEMS_AT_BOTTOM.value },
                onChange = { page, _ -> page.showRestart() },
            )
        }
    }

    val CALENDAR_PRO = schema("calendar-pro", R.string.InuCalendarPro, R.drawable.msg_calendar2, R.string.InuRootInterface) {
        section(R.string.InuCalendarSection, R.string.InuCalendarProInfo) {
            custom(
                "calendar-region", R.string.InuCalendarSystem,
                build = { _, id ->
                    val region = CalendarRegions.current()
                    UItem.asButton(
                        id,
                        if (region == null) R.drawable.msg_settings else CalendarRegions.glyphRes(region.calendar),
                        LocaleController.getString(R.string.InuCalendarSystem),
                        if (region == null) LocaleController.getString(R.string.InuCalendarOff) else CalendarRegions.displayName(region),
                    )
                },
                click = { page, _ -> page.presentFragment(SchemaPageActivity(CALENDAR_REGIONS)) },
            )
        }
        section(headerRes = R.string.InuCalendarWordToday, visible = { CalendarRegions.currentCalendar().isNotEmpty() }) {
            custom(
                null, R.string.InuCalendarWordToday,
                build = { _, id ->
                    UItem.asButton(
                        id,
                        LocaleController.getString(R.string.InuCalendarWordToday),
                        CalendarPro.previewToday(
                            CalendarRegions.currentCalendar(), InuConfig.CALENDAR_WEEKDAY.value,
                            InuConfig.CALENDAR_YEAR.value, InuConfig.CALENDAR_DUAL.value,
                        ),
                    )
                },
            )
        }
        section(R.string.InuCalendarOptions) {
            toggle(InuConfig.CALENDAR_WEEKDAY, R.string.InuCalendarWeekday, R.string.InuCalendarWeekdayInfo, onChange = { page, _ -> page.refresh() })
            toggle(InuConfig.CALENDAR_YEAR, R.string.InuCalendarYear, R.string.InuCalendarYearInfo, onChange = { page, _ -> page.refresh() })
            toggle(InuConfig.CALENDAR_DUAL, R.string.InuCalendarDual, R.string.InuCalendarDualInfo, onChange = { page, _ -> page.refresh() })
            toggle(InuConfig.CALENDAR_TODAY, R.string.InuCalendarTodayYesterday, R.string.InuCalendarTodayYesterdayInfo, onChange = { page, _ -> page.refresh() })
        }
    }

    // entiny: the picker behind Calendar Pro, one row per region under its group, a check marks the active one
    val CALENDAR_REGIONS = schema("calendar-regions", R.string.InuCalendarSystem, R.drawable.msg_calendar2, R.string.InuCalendarPro) {
        section { calendarRegionRow(null) }
        for (group in CalendarRegions.Group.values()) {
            section(group.titleRes) {
                for (region in CalendarRegions.REGIONS) if (region.group == group) calendarRegionRow(region)
            }
        }
    }

    private fun SectionBuilder.calendarRegionRow(region: CalendarRegions.Region?) {
        custom(
            null, if (region == null) R.string.InuCalendarOff else R.string.InuCalendarSystem,
            build = { _, id ->
                val selected = CalendarRegions.current()?.id == region?.id
                UItem.asButton(
                    id,
                    if (region == null) R.drawable.entiny_eye_off else CalendarRegions.glyphRes(region.calendar),
                    if (region == null) LocaleController.getString(R.string.InuCalendarOff) else CalendarRegions.displayName(region),
                    if (selected) "✓" else null,
                )
            },
            click = { page, _ -> pickCalendarRegion(page, region) },
        )
    }

    private fun pickCalendarRegion(page: SchemaPageActivity, region: CalendarRegions.Region?) {
        InuConfig.CALENDAR_REGION.value = region?.id ?: CalendarRegions.OFF_ID
        page.refresh()
        val calendar = CalendarRegions.currentCalendar()
        if (calendar.isEmpty()) return
        val sample = CalendarPro.previewToday(calendar, InuConfig.CALENDAR_WEEKDAY.value, InuConfig.CALENDAR_YEAR.value, false)
        if (sample.isEmpty()) return
        BulletinFactory.of(page).createSimpleBulletin(R.raw.contact_check, LocaleController.getString(R.string.InuCalendarApplied), sample).show()
    }
}
