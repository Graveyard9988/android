package desu.inugram.ui.settings

import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.icons.IconPackHelper
import desu.inugram.ui.settings.fonts.FontsSettingsActivity
import desu.inugram.helpers.LocalPremiumHelper
import desu.inugram.helpers.ProxyVpnHelper
import desu.inugram.helpers.proxy.CensorshipHelper
import desu.inugram.helpers.proxy.ProxyRotationHelper
import desu.inugram.helpers.push.UnifiedPushHelper
import desu.inugram.helpers.UrlCleanerHelper
import desu.inugram.helpers.security.BiometricHelper
import desu.inugram.helpers.security.ParanoiaHelper
import desu.inugram.helpers.security.PasscodeHelper
import desu.inugram.helpers.security.SystemAccountHelper
import desu.inugram.helpers.calendar.CalendarPro
import desu.inugram.helpers.calendar.CalendarRegions
import desu.inugram.helpers.chat.BlockedMessagesHelper
import desu.inugram.helpers.chat.DoubleTapAction
import desu.inugram.helpers.chat.DoubleTapActionHelper
import desu.inugram.helpers.chat.DoubleTapContext
import desu.inugram.helpers.chat.SideButtonAction
import desu.inugram.helpers.profile.LocalNameHelper
import desu.inugram.helpers.ShortcutHelper
import desu.inugram.helpers.chat.WebPreviewHelper
import desu.inugram.helpers.dialogs.DialogPreviewHelper
import desu.inugram.helpers.dialogs.DialogsFabHelper
import desu.inugram.helpers.dialogs.DrawerHelper
import desu.inugram.helpers.dialogs.FolderHelper
import desu.inugram.helpers.dialogs.MainTabsHelper
import desu.inugram.helpers.dialogs.UnreadFirstHelper
import desu.inugram.helpers.dialogs.RecentChatsHelper
import desu.inugram.helpers.maps.MapsHelper
import desu.inugram.ui.BookmarksManagerActivity
import desu.inugram.ui.showInputDialog
import desu.inugram.ui.spoof.DeviceSpoofSettingsActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.Utilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FlagSecureReason
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.utils.twidget.WidgetMedia
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextDetailSettingsCell
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.HintsController
import org.telegram.ui.Components.UItem
import org.telegram.ui.GroupCreateActivity
import org.telegram.ui.ProxyListActivity

object Schemas {
    // entiny: pre-schema deeplink slugs (tg://entinySettings/<slug>) that must keep resolving
    val LEGACY_ENTRY_SLUGS: Map<String, List<String>> = mapOf(
        "always-show-downloads" to listOf("hide-downloads-button"),
        "allow-screenshots" to listOf("disable-flag-secure"),
        "anticensor-ws-tunnel" to listOf("ws-tunnel"),
        "blocked-messages-hide-replies" to listOf("blocked-messages-replies"),
        "clown-avatar-blocked" to listOf("blocked-avatars"),
        "clown-avatar-blocked-me" to listOf("blocked-avatars"),
        "clown-avatar-emoji" to listOf("blocked-avatars"),
        "confirm-before-sending" to listOf("confirm-send-sticker", "confirm-send-gif"),
        "disable-call-proximity" to listOf("call-proximity"),
        "dialogs-fab-hide-on-scroll" to listOf("dialogs-fab-offset-for-bottom-bar"),
        "hide-bottom-bar-non-joined" to listOf("hide-join-bar"),
        "hide-reactions-entry" to listOf("hide-reaction-entry"),
        "mention-separator-for-bots" to listOf("mention-separator-bots"),
        "recent-chats-enabled" to listOf("recent-chats-open", "recent-chats-toggle"),
        "save-read-time" to listOf("save-last-seen"),
        "strip-tracking-params-on-paste" to listOf("strip-tracking-params-paste"),
        "hide-archive-from-chat-list" to listOf("hide-archive"),
        "dialogs-title-text" to listOf("title-text"),
        "dialogs-title-text-override-archive" to listOf("title-text-override-archive"),
        "forward-pro-enabled" to listOf("forward-pro-replace"),
        "force-no-vibration" to listOf("mask-server-app-name"),
        "memory-trim" to listOf("lock-max-refresh-rate"),
        "bottom-tabs-open" to listOf("dialogs-bottom-tabs-open"),
        "snowflakes" to listOf("chat-snowflakes", "action-bar-snowflakes"),
        "unlimited-pinned-chats" to listOf("unlimited-pinned-chats-count"),
        "bottom-tabs-style" to listOf("bottom-tabs-v2", "m3-bottom-tabs", "ios-bottom-bar", "ios-bottom-navigation-bar"),
        "ios-chats-tab-returns-to-first-folder" to listOf("ios-chats-tab-first-folder"),
        "bottom-tabs-hide-compact-mode" to listOf("compact-mode", "bottom-tabs-show-titles", "show-tab-titles"),
        "bottom-tabs-search-separate" to listOf("separate-search-tab"),
        "bottom-tabs-reset" to listOf("customize-bottom-tabs"),
        "fab-main-action" to listOf("dialogs-fab-main-action"),
        "fab-secondary-action" to listOf("dialogs-fab-secondary-action"),
        "unified-avatar-radius" to listOf("unified-corner-radius"),
        "optimized-attachment-menu" to listOf("lightweight-attachment-animation"),
        "center-titles" to listOf("center-title-chats", "center-title-dialogs", "center-title-pages"),
        "non-island-ui" to listOf("non-island-folders-bar", "non-island-shared-media-tabs", "non-island-global-search", "non-island-chat-elements", "hide-fade-view"),
        "profile-photo-gradient-fade" to listOf("disable-profile-avatar-blur"),
        "profile-new-design" to listOf(
            "ios-profile-avatar-backdrop", "ios-profile-palette", "ios-profile-tinted-cards", "ios-profile-round-actions",
            "ios-profile-lowercase-labels", "ios-profile-music-react", "ios-profile-avatar-pulse", "ios-profile-gift-bubbles",
        ),
        "hide-stories" to listOf("hide-story-avatars", "disable-overscroll-story", "hide-repost-to-story", "hide-profile-story-button", "hide-profile-stories-tab", "hide-profile-menu-archived-stories"),
        "hide-profile" to listOf("hide-stars-rating", "hide-verification-badge", "hide-profile-colorful-background", "hide-gifts-around-avatar", "hide-profile-icons", "hide-profile-live-actions-button"),
        "hide-gifts" to listOf("hide-profile-gifts-tab", "hide-profile-gift-button", "hide-profile-menu-send-gift", "hide-gift-button-input", "hide-gift-cards-in-chat", "hide-gift-auctions-hint", "hide-giveaways"),
        "hide-premium" to listOf("hide-premium-badge", "hide-collectible-status", "hide-attach-premium-badges", "hide-emoji-premium-upsell", "hide-caption-limit-upsell", "hide-paid-reaction-upsell"),
        "hide-hashtag-suggestions" to listOf("hide-interface"),
        "hide-channels" to listOf("hide-similar-channels-tab", "hide-channel-recommendations", "hide-channel-share-button", "hide-psa-promo-chat"),
        "allow-forward-restricted" to listOf("restricted-content", "allow-copy-restricted"),
        "customize-messages" to listOf("hide-reply-background", "disable-reply-custom-colors", "hide-reply-background-emoji"),
        "auto-disable-proxy-on-vpn" to listOf("proxy-vpn-open"),
        "hide-proxy-sponsor-chat" to listOf("proxy-sponsor-open"),
    )

    val LEGACY_PAGE_SLUGS: Map<String, List<String>> = mapOf(
        "interface" to listOf("appearance", "home", "main-screen", "menus"),
        "dialogs" to listOf("recent-chats"),
        "profile" to listOf("profile-accounts", "user-profile", "ios-profile", "ios-profile-open"),
        "style" to listOf("ios-style", "ios-style-open"),
        "cleanup" to listOf("annoyances"),
        "bottom-tabs" to listOf("ios-bottom-tabs-open", "material3-bottom-tabs-open"),
        "chats-messages" to listOf("chats", "behavior", "messages", "messages-open"),
        "privacy-freedom" to listOf("tos", "stalker-pack", "anti-censorship"),
        "plugins" to listOf("slop-features"),
    )

    private val DOWNLOAD_DIRECTORIES = listOf("entinyGram", "Telegram")

    val INTERFACE = schema("interface", R.string.InuRootInterface, R.drawable.entiny_appearance) {
        section(R.string.InuLayout) {
            link(R.string.InuChatList, R.drawable.entiny_chat_list, slug = "chat-list-open") { SchemaPageActivity(DIALOGS) }
            link(R.string.InuFolders, R.drawable.settings_folders, slug = "folders-open") { SchemaPageActivity(FOLDERS) }
            link(R.string.InuBottomTabs, R.drawable.entiny_dock_bottom, slug = "bottom-tabs-open") { SchemaPageActivity(BOTTOM_TABS) }
            link(R.string.InuSideMenu, R.drawable.entiny_side_menu, slug = "side-menu-open") { SchemaPageActivity(SIDE_MENU) }
        }
        section(R.string.InuCategoryAppearance) {
            link(R.string.InuChatHeaderSettings, R.drawable.entiny_chat_header, slug = "chat-header-settings") { ChatHeaderSettingsActivity() }
            link(R.string.InuProfilePage, R.drawable.entiny_profile_accounts, slug = "profile-open") { SchemaPageActivity(PROFILE) }
            link(R.string.InuStylePage, R.drawable.entiny_appearance, slug = "style-open") { SchemaPageActivity(STYLE) }
            link(R.string.InuCleanup, R.drawable.entiny_hide_clutter, slug = "cleanup-open") { SchemaPageActivity(CLEANUP) }
            link(R.string.InuCalendarPro, R.drawable.msg_calendar2, slug = "calendar-pro-open") { SchemaPageActivity(CALENDAR_PRO) }
        }
    }

    val CHATS = schema("chats-messages", R.string.InuRootChats, R.drawable.entiny_message_menu) {
        section {
            link(R.string.InuMessageDesign, R.drawable.entiny_message_design, slug = "message-design-open") { MessageDesignSettingsActivity() }
            link(R.string.InuMessageInput, R.drawable.msg_edit, slug = "chat-input-open") { SchemaPageActivity(CHAT_INPUT) }
            link(R.string.InuChatGestures, R.drawable.entiny_options_menu, slug = "chat-gestures-open") { SchemaPageActivity(CHAT_GESTURES) }
            link(R.string.InuForwardAndReplies, R.drawable.msg_forward, slug = "chat-forwarding-open") { SchemaPageActivity(CHAT_FORWARDING) }
            link(R.string.InuChatReactionsStickers, R.drawable.entiny_smile, slug = "chat-reactions-stickers-open") { SchemaPageActivity(CHAT_REACTIONS_STICKERS) }
            link(R.string.InuChatLinksSearch, R.drawable.entiny_link, slug = "chat-links-search-open") { SchemaPageActivity(CHAT_LINKS_SEARCH) }
            link(R.string.InuChatFilters, R.drawable.entiny_regex_filter, slug = "chat-filters-open") { SchemaPageActivity(CHAT_FILTERS) }
        }
    }

    val CHAT_INPUT = schema("chat-input", R.string.InuMessageInput, R.drawable.msg_edit, R.string.InuRootChats) {
        section(footerRes = R.string.InuActionButtonStyleInfo) {
            custom(
                null, R.string.InuMessageInput,
                build = ScreenSettingsHelpers::inputBarPreviewItem,
            )
            toggle(
                InuConfig.IOS_INPUT_APPEARANCE, R.string.InuIosInputAppearance,
                onChange = { page, on ->
                    if (on) InuConfig.NON_ISLAND_CHAT_ELEMENTS.value = false
                    InuHooks.syncChatInputRowHeight()
                    ScreenSettingsHelpers.updateInputPreview(page)
                    page.refresh()
                },
            )
            toggle(
                InuConfig.IOS_INPUT_BUTTON_PLACEMENT, R.string.InuIosButtonPlacement,
                onChange = { page, _ ->
                    ScreenSettingsHelpers.updateInputPreview(page)
                    page.refresh()
                },
            )
            custom(
                "action-button-style", R.string.InuActionButtonStyle,
                build = { _, id ->
                    UItem.asButton(id, LocaleController.getString(R.string.InuActionButtonStyle), ScreenSettingsHelpers.actionButtonStyleLabel())
                },
                click = { page, _ -> ScreenSettingsHelpers.showActionButtonStyle(page) },
            )
            toggle(
                InuConfig.COMPACT_INPUT_SIZE, R.string.InuCompactInputSize, R.string.InuCompactInputSizeInfo,
                visible = { InuConfig.IOS_INPUT_APPEARANCE.value },
                onChange = { page, _ ->
                    InuHooks.syncChatInputRowHeight()
                    ScreenSettingsHelpers.updateInputPreview(page)
                },
            )
            custom(
                "commands-near-stickers", R.string.InuCommandsNearStickers,
                visible = { InuConfig.IOS_INPUT_APPEARANCE.value && InuConfig.IOS_INPUT_BUTTON_PLACEMENT.value },
                build = { page, id ->
                    page.twoLineCheck(id, R.string.InuCommandsNearStickers, R.string.InuCommandsNearStickersInfo, InuConfig.IOS_INPUT_COMMANDS_NEAR_STICKERS.value, false)
                },
                click = { page, view ->
                    view.updateSettingsCheck(InuConfig.IOS_INPUT_COMMANDS_NEAR_STICKERS.toggle())
                    ScreenSettingsHelpers.updateInputPreview(page)
                },
            )
        }
        section(R.string.InuTranslateSectionSending) {
            custom(
                "formatting-popup", R.string.InuFormattingPopup,
                build = { page, id ->
                    page.splitCheck(id, R.string.InuFormattingPopup, R.string.InuFormattingPopupInfo, InuConfig.FORMATTING_POPUP.value)
                },
                clickAt = { page, view, x ->
                    val isSwitch = view.isSettingsSwitchClick(x)
                    if (isSwitch) {
                        val new = InuConfig.FORMATTING_POPUP.toggle()
                        view.updateSettingsCheck(new)
                    } else {
                        page.presentFragment(FormattingPopupActivity())
                    }
                },
            )
            slider(InuConfig.CHAT_INPUT_MAX_LINES, R.string.InuChatInputMaxLines, 5f, 15f)
            toggle(InuConfig.CALCULATOR, R.string.InuCalculator, R.string.InuCalculatorInfo)
        }
        section(R.string.InuSettingsSectionKeyboard) {
            toggle(InuConfig.HIDE_KEYBOARD_ON_SCROLL, R.string.InuHideKeyboardOnScroll)
            toggle(InuConfig.KEEP_KEYBOARD_WHILE_TYPING, R.string.InuKeepKeyboardWhileTyping, R.string.InuKeepKeyboardWhileTypingInfo)
        }
        section(R.string.InuSettingsSectionSending) {
            toggle(InuConfig.DISABLE_LINK_PREVIEWS, R.string.InuDisableLinkPreviews, R.string.InuDisableLinkPreviewsInfo)
            toggle(InuConfig.MERGE_MESSAGES, R.string.InuMergeMessages, R.string.InuMergeMessagesInfo)
        }
        section(R.string.InuAnnoyancesChats) {
            group("hide-bottom-bar", R.string.InuHideBottomBar) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuHideBottomBar),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHideBottomBarJoined, InuConfig.HIDE_BOTTOM_BAR_JOINED),
                        ExpandableBoolGroup.Option(R.string.InuHideBottomBarNonJoinedGroups, InuConfig.HIDE_BOTTOM_BAR_NON_JOINED_GROUPS),
                        ExpandableBoolGroup.Option(R.string.InuHideBottomBarReplies, InuConfig.HIDE_BOTTOM_BAR_REPLIES),
                        ExpandableBoolGroup.Option(R.string.InuHideBottomBarPinned, InuConfig.HIDE_BOTTOM_BAR_PINNED),
                    ),
                    sectionId = id,
                )
            }
            toggle(InuConfig.HIDE_BOTTOM_BAR_NON_JOINED, R.string.InuHideJoinBar, R.string.InuHideJoinBarInfo)
            toggle(InuConfig.CLASSIC_CHANNEL_BUTTON, R.string.InuClassicChannelButton, R.string.InuClassicChannelButtonInfo)
            toggle(InuConfig.HIDE_SEND_AS_PICKER, R.string.InuHideSendAsPicker, R.string.InuHideSendAsPickerInfo)
            toggle(InuConfig.HIDE_HASHTAG_SUGGESTIONS, R.string.InuHideHashtagSuggestions)
            toggle(InuConfig.HIDE_RICH_EDITOR_BUTTON, R.string.InuHideRichEditorButton)
        }
        section(R.string.FilterBots) {
            toggle(InuConfig.DISABLE_BOT_DRAFT_TOP, R.string.InuDisableBotDraftTop)
            group("hide-bot-slash", R.string.InuHideBotSlash) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuHideBotSlash),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHideBotSlashGroups, InuConfig.HIDE_BOT_SLASH_GROUPS),
                        ExpandableBoolGroup.Option(R.string.InuHideBotSlashBots, InuConfig.HIDE_BOT_SLASH_BOTS),
                    ),
                    sectionId = id,
                )
            }
            toggle(InuConfig.HIDE_BOT_WEBVIEW_INPUT, R.string.InuHideBotWebViewInput)
        }
    }

    val CHAT_GESTURES = schema("chat-gestures", R.string.InuChatGestures, R.drawable.entiny_options_menu, R.string.InuRootChats) {
        section(R.string.InuMenus) {
            link(R.string.InuChatMenuOrder, R.drawable.entiny_options_menu, slug = "chat-menu-order") { ChatMenuOrderActivity() }
            link(R.string.InuMessageMenuOrder, R.drawable.entiny_message_menu, slug = "message-menu-order") { MessageMenuOrderActivity() }
            toggle(
                InuConfig.IOS_MESSAGE_MENU, R.string.InuIosMessageMenu,
                onChange = { page, _ -> page.refresh() },
            )
            choice(
                InuConfig.IOS_MESSAGE_MENU_TRIGGER, R.string.InuMessageMenuTrigger,
                listOf(
                    R.string.InuMessageMenuTriggerTap,
                    R.string.InuMessageMenuTriggerLongPress,
                    R.string.InuMessageMenuTriggerBoth,
                ),
                visible = { InuConfig.IOS_MESSAGE_MENU.value },
            )
            toggle(
                InuConfig.IOS_MESSAGE_MENU_SWIPE, R.string.InuMessageMenuSwipe, R.string.InuMessageMenuSwipeInfo,
                visible = { InuConfig.IOS_MESSAGE_MENU.value },
            )
            custom(
                "selection-process-text", R.string.InuSelectionProcessText,
                build = { page, id ->
                    page.splitCheck(id, R.string.InuSelectionProcessText, R.string.InuSelectionProcessTextInfo, InuConfig.SELECTION_PROCESS_TEXT.value)
                },
                clickAt = { page, view, x ->
                    val isSwitch = view.isSettingsSwitchClick(x)
                    if (isSwitch) {
                        val new = InuConfig.SELECTION_PROCESS_TEXT.toggle()
                        view.updateSettingsCheck(new)
                    } else {
                        page.presentFragment(ProcessTextActivity())
                    }
                },
            )
        }
        section(R.string.InuDoubleTapActions, R.string.InuDoubleTapInfo) {
            custom(
                "double-tap-incoming", R.string.InuIncomingMessages,
                build = { _, id ->
                    UItem.asButton(id, LocaleController.getString(R.string.InuIncomingMessages), DoubleTapAction.fromValue(InuConfig.DOUBLE_TAP_ACTION_INCOMING.value, DoubleTapContext.INCOMING).label())
                },
                click = { page, view -> showDoubleTapSelector(page, view, DoubleTapContext.INCOMING) },
            )
            custom(
                "double-tap-outgoing", R.string.InuOutgoingMessages,
                build = { _, id ->
                    UItem.asButton(id, LocaleController.getString(R.string.InuOutgoingMessages), DoubleTapAction.fromValue(InuConfig.DOUBLE_TAP_ACTION_OUTGOING.value, DoubleTapContext.OUTGOING).label())
                },
                click = { page, view -> showDoubleTapSelector(page, view, DoubleTapContext.OUTGOING) },
            )
            custom(
                "double-tap-channel", R.string.InuChannelMessages,
                build = { _, id ->
                    UItem.asButton(id, LocaleController.getString(R.string.InuChannelMessages), channelActionLabel())
                },
                click = { page, view -> showDoubleTapSelector(page, view, DoubleTapContext.CHANNEL) },
            )
            slider(
                InuConfig.DOUBLE_TAP_DELAY, R.string.InuDelay, 75f, 300f,
                format = { "${it.toInt()} ms" },
                onChanged = { InuHooks.syncDoubleTapDelay() },
            )
        }
        section(R.string.InuChatNavigation) {
            toggle(InuConfig.DISABLE_PULL_TO_NEXT, R.string.InuDisablePullToNext)
            toggle(InuConfig.CHAT_ALWAYS_SHOW_DOWN, R.string.InuChatAlwaysShowDown, R.string.InuChatAlwaysShowDownInfo)
            toggle(InuConfig.PINNED_JUMP_RETURN, R.string.InuPinnedJumpReturn, R.string.InuPinnedJumpReturnInfo)
            toggle(InuConfig.CHAT_TWO_FINGER_SELECT, R.string.InuChatTwoFingerSelect, R.string.InuChatTwoFingerSelectInfo)
            toggle(InuConfig.SHORTER_SWIPE_GESTURES, R.string.InuShorterSwipeGestures, R.string.InuShorterSwipeGesturesInfo)
            toggle(InuConfig.KEEP_CHATS_IN_STACK, R.string.InuKeepChatsInStack, R.string.InuKeepChatsInStackInfo)
            toggle(InuConfig.DISABLE_INTRO_STICKER, R.string.InuDisableIntroSticker, R.string.InuDisableIntroStickerInfo)
        }
        section(R.string.InuChatActions) {
            group("delete-for-both", R.string.InuDeleteForBoth) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuDeleteForBoth),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuDeleteForBothMessages, InuConfig.DELETE_FOR_BOTH_MESSAGES),
                        ExpandableBoolGroup.Option(R.string.InuDeleteForBothDms, InuConfig.DELETE_FOR_BOTH_DMS),
                        ExpandableBoolGroup.Option(R.string.InuDeleteForBothGroups, InuConfig.DELETE_FOR_BOTH_GROUPS),
                    ),
                    sectionId = id,
                )
            }
            toggle(InuConfig.CHAT_EXPORT, R.string.InuChatExport, R.string.InuChatExportInfo, experimental = true)
            toggle(InuConfig.MESSAGE_SHOT, R.string.InuMessageShot, R.string.InuMessageShotInfo)
        }
    }

    val CHAT_FORWARDING = schema("chat-forwarding", R.string.InuForwardAndReplies, R.drawable.msg_forward, R.string.InuRootChats) {
        section(R.string.InuForwardAndReplies) {
            link(R.string.InuForwardPro, R.drawable.msg_forward, slug = "forward-pro-open") { SchemaPageActivity(FORWARD_PRO) }
            toggle(InuConfig.SELECTION_TOP_NO_QUOTE, R.string.InuSelectionTopNoQuote, R.string.InuSelectionTopNoQuoteInfo)
            toggle(InuConfig.SELECTION_BOTTOM_NO_QUOTE, R.string.InuSelectionBottomNoQuote, R.string.InuSelectionBottomNoQuoteInfo)
            toggle(InuConfig.CHAT_REMEMBER_ALL_REPLIES, R.string.InuChatRememberAllReplies)
            toggle(InuConfig.REPLY_SWIPE_BOTH_WAYS, R.string.InuReplySwipeBothWays, R.string.InuReplySwipeBothWaysInfo)
        }
        section(R.string.InuSideButtonAction, R.string.InuSideButtonActionInfo) {
            custom(
                "side-button-action", R.string.InuSideButtonAction,
                build = { _, id ->
                    UItem.asButton(id, LocaleController.getString(R.string.InuSideButtonAction), SideButtonAction.fromValue(InuConfig.SIDE_BUTTON_ACTION.value).label())
                },
                click = { page, view ->
                    val actions = SideButtonAction.entries
                    RadioItemOptions.show(
                        page, view,
                        actions.map { it.label() },
                        actions.indexOfFirst { it.value == InuConfig.SIDE_BUTTON_ACTION.value }.coerceAtLeast(0),
                    ) { which ->
                        InuConfig.SIDE_BUTTON_ACTION.value = actions.getOrNull(which)?.value ?: return@show
                        page.refresh()
                    }
                },
            )
        }
    }

    val CHAT_REACTIONS_STICKERS = schema("chat-reactions-stickers", R.string.InuChatReactionsStickers, R.drawable.entiny_smile, R.string.InuRootChats) {
        section(R.string.InuStickerShape) {
            custom("sticker-shape", R.string.InuStickerShape, build = ScreenSettingsHelpers::stickerShapeItem)
            custom("sticker-size", R.string.InuStickerSize, build = ScreenSettingsHelpers::stickerSizeItem)
            custom(
                "sticker-time-mode", R.string.InuStickerTimeMode,
                build = { _, id ->
                    UItem.asButton(id, LocaleController.getString(R.string.InuStickerTimeMode), ScreenSettingsHelpers.stickerTimeModeLabel())
                },
                click = ScreenSettingsHelpers::showStickerTimeMode,
            )
        }
        section(R.string.InuStickers) {
            toggle(InuConfig.SHOW_ALL_RECENT_STICKERS, R.string.InuShowAllRecentStickers)
            toggle(InuConfig.SUGGEST_CUSTOM_EMOJI_AFTER, R.string.InuSuggestCustomEmojiAfter, R.string.InuSuggestCustomEmojiAfterInfo)
            toggle(InuConfig.SORT_ALBUMS_BY_SIZE, R.string.InuSortAlbumsBySize, R.string.InuSortAlbumsBySizeInfo)
            toggle(
                InuConfig.USE_SYSTEM_EMOJI, R.string.InuUseSystemEmoji, R.string.InuUseSystemEmojiInfo,
                onChange = { _, value ->
                    SharedConfig.useSystemEmoji = value
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.emojiLoaded)
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
                },
            )
            toggle(InuConfig.HIDE_TRENDING_STICKERS, R.string.InuHideTrendingStickers)
            toggle(InuConfig.HIDE_GROUP_STICKER_PACK, R.string.InuHideGroupStickerPack)
        }
        section(R.string.InuReactions) {
            link(R.string.InuPinnedReactions, R.drawable.entiny_smile, slug = "pinned-reactions") { PinnedReactionsActivity() }
            slider(InuConfig.REACTIONS_IN_ROW, R.string.InuReactionsInRow, 6f, InuConfig.REACTIONS_IN_ROW.maxFit().toFloat(), step = 1f)
            toggle(InuConfig.REACTION_BAR_BELOW, R.string.InuReactionBarBelow, R.string.InuReactionBarBelowInfo, experimental = true)
            toggle(InuConfig.INSTANT_MARK_REACTIONS_READ, R.string.InuInstantMarkReactionsRead)
            toggle(InuConfig.HIDE_REACTIONS_DISPLAY, R.string.InuHideReactionsDisplay, R.string.InuHideReactionsDisplayInfo)
            toggle(InuConfig.HIDE_REACTIONS_SET, R.string.InuHideReactionsSet, R.string.InuHideReactionsSetInfo)
            toggle(InuConfig.HIDE_REACTIONS_BADGES, R.string.InuHideReactionsBadges, R.string.InuHideReactionsBadgesInfo)
            toggle(InuConfig.HIDE_REACTIONS_ENTRY, R.string.InuHideReactionEntry, R.string.InuHideReactionEntryInfo)
            toggle(InuConfig.CONFIRM_REACTION_NON_MEMBER, R.string.InuConfirmReactionNonMember, R.string.InuConfirmReactionNonMemberInfo)
        }
        section(R.string.InuConfirmationsSection) {
            group("confirm-before-sending", R.string.InuConfirmBeforeSending) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuConfirmBeforeSending),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuConfirmSendSticker, InuConfig.CONFIRM_SEND_STICKER),
                        ExpandableBoolGroup.Option(R.string.InuConfirmSendGif, InuConfig.CONFIRM_SEND_GIF),
                    ),
                    sectionId = id,
                ).apply { expanded = true }
            }
        }
    }

    val CHAT_LINKS_SEARCH = schema("chat-links-search", R.string.InuChatLinksSearch, R.drawable.entiny_link, R.string.InuRootChats) {
        section(R.string.InuLinksAndBrowser) {
            toggle(InuConfig.CONFIRM_INTERNAL_LINKS, R.string.InuConfirmInternalLinks, R.string.InuConfirmInternalLinksInfo)
            toggle(InuConfig.SKIP_LINK_CONFIRM, R.string.InuSkipLinkConfirm, R.string.InuSkipLinkConfirmInfo)
            toggle(InuConfig.DISABLE_BROWSER_SWIPE_COLLAPSE, R.string.InuDisableBrowserSwipeCollapse)
            link(
                R.string.InuWebPreviewReplacements,
                badge = {
                    if (InuConfig.WEB_PREVIEW_REPLACEMENTS_ENABLED.value) WebPreviewHelper.load().size.toString()
                    else null
                },
                value = {
                    if (InuConfig.WEB_PREVIEW_REPLACEMENTS_ENABLED.value) null
                    else LocaleController.getString(R.string.SlowmodeOff)
                },
                slug = "web-preview-replacements",
            ) { WebPreviewReplacementsActivity() }
        }
        section(R.string.InuMentionsAndSearch) {
            custom(
                "mention-separator", R.string.InuMentionSeparator,
                build = { _, id ->
                    UItem.asButton(id, LocaleController.getString(R.string.InuMentionSeparator), mentionSeparatorLabel(InuConfig.MENTION_SEPARATOR.value))
                },
                click = { page, view ->
                    RadioItemOptions.show(
                        page, view,
                        listOf(
                            LocaleController.getString(R.string.InuMentionSepComma),
                            LocaleController.getString(R.string.InuMentionSepPeriod),
                            LocaleController.getString(R.string.InuMentionSepColon),
                            LocaleController.getString(R.string.InuMentionSepSpace),
                            LocaleController.getString(R.string.InuMentionSepCustom),
                        ),
                        MENTION_SEPARATORS.indexOf(InuConfig.MENTION_SEPARATOR.value).let { if (it < 0) 4 else it },
                    ) { which ->
                        if (which == 4) {
                            showInputDialog(
                                page,
                                LocaleController.getString(R.string.InuMentionSeparator),
                                LocaleController.getString(R.string.InuMentionSepCustomHint),
                                InuConfig.MENTION_SEPARATOR.value.ifEmpty { null },
                            ) { text ->
                                InuConfig.MENTION_SEPARATOR.value = if (text.isEmpty() || text == " ") "" else text
                                page.refresh()
                                true
                            }
                        } else {
                            InuConfig.MENTION_SEPARATOR.value = MENTION_SEPARATORS[which]
                            page.refresh()
                        }
                    }
                },
            )
            toggle(
                InuConfig.MENTION_SEPARATOR_FOR_BOTS, R.string.InuMentionSeparatorBots, R.string.InuMentionSeparatorBotsInfo,
                visible = { InuConfig.MENTION_SEPARATOR.value.isNotEmpty() },
            )
            toggle(InuConfig.SEARCH_FROM_GLOBAL, R.string.InuSearchFromGlobal, R.string.InuSearchFromGlobalInfo)
            toggle(InuConfig.SEND_TO_DISCUSS_WITHOUT_JOIN, R.string.InuSendToDiscussWithoutJoin, R.string.InuSendToDiscussWithoutJoinInfo)
        }
        section(R.string.InuMapsHeader) {
            val providers = buildList {
                add(InuConfig.MapProviderItem.GOOGLE to R.string.InuMapProviderGoogle)
                if (MapsHelper.hasOsmdroid) add(InuConfig.MapProviderItem.OSM_LITE to R.string.InuMapProviderOsmLite)
            }
            choice(
                InuConfig.MAP_PROVIDER, R.string.InuMapProvider,
                providers.map { it.second },
                providers.map { it.first }.toIntArray(),
                visible = { providers.size > 1 },
            ) { ApplicationLoader.inu_resetMapsProvider() }
            choice(
                InuConfig.MAP_PREVIEW_PROVIDER, R.string.InuMapPreviewProvider,
                listOf(R.string.Default, R.string.InuMapPreviewProviderTelegram, R.string.InuMapPreviewProviderGoogle, R.string.Disable),
                intArrayOf(
                    InuConfig.MapPreviewProviderItem.DEFAULT,
                    InuConfig.MapPreviewProviderItem.TELEGRAM,
                    InuConfig.MapPreviewProviderItem.GOOGLE,
                    InuConfig.MapPreviewProviderItem.DISABLED,
                ),
            ) { page -> MapsHelper.syncMapProvider(page.messagesController) }
        }
    }

    val CHAT_FILTERS = schema("chat-filters", R.string.InuChatFilters, R.drawable.entiny_regex_filter, R.string.InuRootChats) {
        section {
            link(R.string.InuRegexFilter, R.drawable.entiny_regex_filter, slug = "regex-filter-open") { RegexFilterSettingsActivity() }
        }
        section(R.string.InuBlockedMessagesSection) {
            choice(
                InuConfig.BLOCKED_MESSAGES_MODE, R.string.InuBlockedMessagesMode,
                listOf(R.string.InuBlockedMessagesModeOff, R.string.InuBlockedMessagesModeSpoiler, R.string.InuBlockedMessagesModeHide),
                onChange = { page -> page.refresh() },
            )
            custom(
                "blocked-messages-extra", R.string.InuBlockedMessagesExtra,
                visible = { BlockedMessagesHelper.isEnabled() },
                build = { page, id ->
                    UItem.asButton(
                        id,
                        R.drawable.entiny_user_x,
                        LocaleController.getString(R.string.InuBlockedMessagesExtra),
                        LocaleController.formatString(R.string.InuBlockedMessagesExtraCount, BlockedMessagesHelper.getExtraHidden(page.currentAccount).size),
                    )
                },
                click = { page, _ -> openBlockedExtraPicker(page) },
            )
            toggle(
                InuConfig.BLOCKED_MESSAGES_HIDE_REPLIES, R.string.InuBlockedMessagesHideReplies, R.string.InuBlockedMessagesHideRepliesInfo,
                visible = { BlockedMessagesHelper.isEnabled() },
                onChange = { page, _ -> BlockedMessagesHelper.notifyChanged(page.currentAccount) },
            )
        }
        section {
            toggle(
                InuConfig.ZALGO_FILTER, R.string.InuZalgoFilter, R.string.InuZalgoFilterInfo,
                onChange = { _, _ -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface) },
            )
        }
    }

    val FORWARD_PRO = schema("forward-pro", R.string.InuForwardPro, R.drawable.msg_forward) {
        section {
            toggle(InuConfig.FORWARD_PRO_ENABLED, R.string.InuForwardProEnabled)
        }
        section(R.string.InuForwardProEntryPoints) {
            toggle(InuConfig.FORWARD_PRO_MENU, R.string.InuForwardProMenu)
            toggle(InuConfig.FORWARD_PRO_SELECTION_BOTTOM, R.string.InuForwardProSelectionBottom)
            toggle(InuConfig.FORWARD_PRO_SELECTION_TOP, R.string.InuForwardProSelectionTop)
            toggle(InuConfig.FORWARD_PRO_PROFILE, R.string.InuForwardProProfile)
            toggle(InuConfig.FORWARD_PRO_SEARCH, R.string.InuForwardProSearch)
        }
        section(R.string.InuForwardProControls) {
            toggle(InuConfig.FORWARD_PRO_EDIT, R.string.InuForwardProEdit)
            slider(InuConfig.FORWARD_PRO_EDITOR_MAX_LINES, R.string.InuForwardProEditorMaxLines, 3f, 24f, step = 1f)
            toggle(InuConfig.FORWARD_PRO_SENDER, R.string.InuForwardProSender)
            toggle(InuConfig.FORWARD_PRO_CAPTION, R.string.InuForwardProCaption)
            toggle(InuConfig.FORWARD_PRO_LINKS, R.string.InuForwardProLinks)
            toggle(InuConfig.FORWARD_PRO_SILENT, R.string.InuForwardProSilent)
        }
        section {
            toggle(InuConfig.FORWARD_PRO_HAPTICS, R.string.InuForwardProHaptics)
            toggle(InuConfig.FORWARD_PRO_NOTICE, R.string.InuForwardProNotice)
        }
    }

    val MEDIA = schema("media-calls", R.string.InuMediaAndCalls, R.drawable.entiny_phone) {
        section {
            link(R.string.InuMediaPhotosVideo, R.drawable.msg_photos, slug = "media-photos-video-open") { SchemaPageActivity(MEDIA_PHOTOS_VIDEO) }
            link(R.string.InuCameraSound, R.drawable.entiny_camera, slug = "camera-sound-open") { CameraSoundSettingsActivity() }
            link(R.string.InuMediaVoiceMusic, R.drawable.entiny_voice_to_text, slug = "media-voice-music-open") { SchemaPageActivity(MEDIA_VOICE_MUSIC) }
            link(R.string.InuCallsSection, R.drawable.entiny_phone, slug = "media-calls-open") { SchemaPageActivity(MEDIA_CALLS) }
        }
    }

    val MEDIA_PHOTOS_VIDEO = schema("media-photos-video", R.string.InuMediaPhotosVideo, R.drawable.msg_photos, R.string.InuMediaAndCalls) {
        section(R.string.InuSettingsSectionSending) {
            toggle(InuConfig.ALWAYS_SEND_VIDEOS_HD, R.string.InuAlwaysSendVideosHd, R.string.InuAlwaysSendVideosHdInfo)
            toggle(InuConfig.SEND_VIDEO_2K, R.string.InuSendVideo2k, R.string.InuSendVideo2kInfo)
            toggle(InuConfig.SEND_MP4_DOCUMENT_AS_VIDEO, R.string.InuSendMp4DocumentAsVideo, R.string.InuSendMp4DocumentAsVideoInfo)
        }
        section(R.string.InuMediaVideoGif) {
            toggle(InuConfig.GIF_SEEKBAR, R.string.InuGifSeekbar, R.string.InuGifSeekbarInfo)
            toggle(InuConfig.ALTERNATIVE_GIF_BEHAVIOR, R.string.InuAlternativeGifBehavior, R.string.InuAlternativeGifBehaviorInfo)
            toggle(InuConfig.PLAY_ORIGINAL_VIDEO, R.string.InuPlayOriginalVideo, R.string.InuPlayOriginalVideoInfo)
            toggle(
                InuConfig.PLAY_ORIGINAL_VIDEO_INLINE,
                R.string.InuPlayOriginalVideoInline, R.string.InuPlayOriginalVideoInlineInfo,
                visible = { InuConfig.PLAY_ORIGINAL_VIDEO.value },
            )
            toggle(InuConfig.DISABLE_MOTION_PHOTOS, R.string.InuDisableMotionPhotos, R.string.InuDisableMotionPhotosInfo)
            toggle(InuConfig.DISABLE_VOLUME_PLAY_VIDEO, R.string.InuDisableVolumePlayVideo, R.string.InuDisableVolumePlayVideoInfo)
        }
        section(R.string.InuCategoryAppearance) {
            toggle(InuConfig.VIEWER_FORCE_ROTATION, R.string.InuViewerForceRotation, R.string.InuViewerForceRotationInfo)
            toggle(
                InuConfig.HDR_IMAGES, R.string.InuHdrImages, R.string.InuHdrImagesInfo,
                visible = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            )
        }
        section(R.string.InuMediaSaving) {
            toggle(InuConfig.ATTACH_SAVED_MESSAGES, R.string.InuAttachSavedMessages, R.string.InuAttachSavedMessagesInfo)
            toggle(InuConfig.SAVE_SELECTED_FILES, R.string.InuSaveSelectedFiles, R.string.InuSaveSelectedFilesInfo)
            toggle(InuConfig.DISABLE_QUICK_SHARE, R.string.InuDisableQuickShare, R.string.InuDisableQuickShareInfo)
        }
    }

    val MEDIA_VOICE_MUSIC = schema("media-voice-music", R.string.InuMediaVoiceMusic, R.drawable.entiny_voice_to_text, R.string.InuMediaAndCalls) {
        section(R.string.InuVoiceMessages) {
            toggle(InuConfig.CONFIRM_SEND_VOICE, R.string.InuConfirmSendVoice, R.string.InuConfirmSendVoiceInfo)
            toggle(InuConfig.KEEP_SCREEN_ON_RECORDING, R.string.InuKeepScreenOnRecording, R.string.InuKeepScreenOnRecordingInfo)
            toggle(InuConfig.QUIET_VOICE_WHEN_LOCKED, R.string.InuQuietVoiceWhenLocked, R.string.InuQuietVoiceWhenLockedInfo)
            toggle(InuConfig.STREAM_VOICE_MESSAGES, R.string.InuStreamVoiceMessages)
            toggle(InuConfig.VOICE_ENHANCE, R.string.InuVoiceEnhance, R.string.InuVoiceEnhanceInfo)
        }
        section(R.string.InuMediaVoice) {
            toggle(InuConfig.VOICE_SKIP_IN_SESSION, R.string.InuVoiceSkipInSession, R.string.InuVoiceSkipInSessionInfo)
            toggle(InuConfig.REMEMBER_SHORT_POSITION, R.string.InuRememberShortPosition, R.string.InuRememberShortPositionInfo)
            toggle(InuConfig.DISABLE_NEXT_VOICE_AUTOPLAY, R.string.InuDisableNextVoiceAutoplay, R.string.InuDisableNextVoiceAutoplayInfo)
            toggle(InuConfig.DISABLE_NEXT_MUSIC_AUTOPLAY, R.string.InuDisableNextMusicAutoplay, R.string.InuDisableNextMusicAutoplayInfo)
            toggle(InuConfig.DISABLE_NEXT_AUDIO_PRELOAD, R.string.InuDisableNextAudioPreload, R.string.InuDisableNextAudioPreloadInfo)
            toggle(InuConfig.DISABLE_PROFILE_MUSIC_AUTOPLAY, R.string.InuDisableProfileMusicAutoplay, R.string.InuDisableProfileMusicAutoplayInfo)
        }
    }

    val MEDIA_CALLS = schema("media-calls-settings", R.string.InuCallsSection, R.drawable.entiny_phone, R.string.InuMediaAndCalls) {
        section(R.string.InuCallsSection) {
            toggle(InuConfig.CALL_CONFIRMATION, R.string.InuCallConfirmation)
            toggle(InuConfig.HD_BLUETOOTH_CALL_AUDIO, R.string.InuHdBluetoothCallAudio, R.string.InuHdBluetoothCallAudioInfo)
            toggle(InuConfig.CALL_ROTATION, R.string.InuCallRotation, R.string.InuCallRotationInfo)
            toggle(InuConfig.DISABLE_CALL_PROXIMITY, R.string.InuDisableCallProximity, R.string.InuDisableCallProximityInfo)
            toggle(InuConfig.DISABLE_CALL_RATING, R.string.InuDisableCallRating, R.string.InuDisableCallRatingInfo)
        }
    }

    val PROFILE = schema("profile", R.string.InuProfilePage, R.drawable.entiny_profile_accounts, R.string.InuRootInterface) {
        section(R.string.InuCategoryAppearance) {
            custom(
                "profile-new-design", R.string.InuNewProfileDesign,
                build = { _, id -> UItem.asCheck(id, LocaleController.getString(R.string.InuNewProfileDesign)).setChecked(SharedConfig.profileNewDesign) },
                click = { page, _ ->
                    SharedConfig.toggleProfileNewDesign()
                    page.refresh()
                },
            )
            toggle(InuConfig.PROFILE_PHOTO_GRADIENT_FADE, R.string.InuProfilePhotoGradientFade)
            toggle(InuConfig.REDUCE_PROFILE_MOTION, R.string.InuReduceProfileMotion)
            toggle(InuConfig.DISABLE_PROFILE_SCROLL_SNAP, R.string.InuDisableProfileScrollSnap)
            toggle(InuConfig.PROFILE_PREFER_MEDIA_TAB, R.string.InuProfilePreferMediaTab)
            toggle(InuConfig.SHOW_PROFILE_GIFT_BUTTON, R.string.InuShowProfileGiftButton)
            toggle(InuConfig.HIDE_PROFILE_BALANCE, R.string.InuHideProfileBalance)
        }
        section(R.string.InuUserProfile) {
            choice(
                InuConfig.PROFILE_ID_MODE, R.string.InuProfileIdMode,
                listOf(R.string.InuProfileIdModeOff, R.string.InuProfileIdModeTelegram, R.string.InuProfileIdModeBotApi),
            )
            toggle(InuConfig.SHOW_PROFILE_REG_DATE, R.string.InuShowProfileRegDate)
            toggle(InuConfig.DISABLE_CHAT_TITLE_PHONE, R.string.InuDisableChatTitlePhone)
            toggle(InuConfig.OPEN_BY_USER_ID, R.string.InuOpenByUserId, R.string.InuOpenByUserIdInfo)
            link(
                R.string.InuLocalNames,
                badge = {
                    if (InuConfig.LOCAL_NAMES.value) LocalNameHelper.count(UserConfig.selectedAccount).toString()
                    else null
                },
                value = {
                    if (InuConfig.LOCAL_NAMES.value) null
                    else LocaleController.getString(R.string.PasswordOff)
                },
                slug = "local-names",
            ) { LocalNamesSettingsActivity() }
            link(R.string.InuProfileInfoRowsOrder, R.drawable.entiny_profile_info_order, slug = "profile-info-rows-order") { ProfileInfoMenuOrderActivity() }
        }
        section(R.string.InuAccountsSection) {
            toggle(InuConfig.SETTINGS_SHOW_ACCOUNTS, R.string.InuSettingsShowAccounts)
            toggle(
                InuConfig.ACCOUNT_SWITCH_SHORTCUT, R.string.InuAccountSwitchShortcut, R.string.InuAccountSwitchShortcutInfo,
                visible = { UserConfig.getActivatedAccountsCount() > 1 },
                onChange = { page, _ -> page.parentActivity?.let { ShortcutHelper.sync(it) } },
            )
            link(R.string.InuProfileSettingsRowsOrder, R.drawable.entiny_profile_settings_order, slug = "profile-settings-rows-order") { ProfileSettingsMenuOrderActivity() }
        }
        section {
            group("hide-profile", R.string.InuAnnoyancesProfile) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuAnnoyancesProfile),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHideStarsRating, InuConfig.HIDE_STARS_RATING),
                        ExpandableBoolGroup.Option(R.string.InuHideVerificationBadge, InuConfig.HIDE_VERIFICATION_BADGE),
                        ExpandableBoolGroup.Option(R.string.InuHideProfileColorfulBackground, InuConfig.HIDE_PROFILE_COLORFUL_BACKGROUND),
                        ExpandableBoolGroup.Option(R.string.InuHideGiftsAroundAvatar, InuConfig.HIDE_GIFTS_AROUND_AVATAR),
                        ExpandableBoolGroup.Option(R.string.InuHideProfileIcons, InuConfig.HIDE_PROFILE_ICONS),
                        ExpandableBoolGroup.Option(R.string.InuHideProfileLiveActionsButton, InuConfig.HIDE_PROFILE_LIVE_ACTIONS_BUTTON),
                    ),
                    sectionId = id,
                )
            }
        }
    }

    val PRIVACY = schema("privacy-freedom", R.string.InuRootPrivacy, R.drawable.entiny_privacy) {
        section {
            link(R.string.InuGhostMode, R.drawable.entiny_ghost, slug = "ghost-mode-open") { GhostModeSettingsActivity() }
            link(R.string.InuAntiDeletion, R.drawable.entiny_saved_messages, slug = "anti-deletion-open") { AntiDeletionSettingsActivity() }
            link(R.string.InuPrivacySecurity, R.drawable.entiny_account_passcode, slug = "privacy-security-open") { SchemaPageActivity(PRIVACY_SECURITY) }
            link(R.string.InuPrivacyAnonymity, R.drawable.entiny_eye_off, slug = "privacy-anonymity-open") { SchemaPageActivity(PRIVACY_ANONYMITY) }
        }
    }

    val PRIVACY_SECURITY = schema("privacy-security", R.string.InuPrivacySecurity, R.drawable.entiny_account_passcode, R.string.InuRootPrivacy) {
        section {
            link(R.string.InuPerAccountPasscode, R.drawable.entiny_account_passcode, visible = { !PasscodeHelper.isSettingsHidden() }, slug = "account-passcode-open") { PasscodeSettingsActivity() }
            link(R.string.InuParanoiaMode, R.drawable.entiny_paranoia, visible = { !ParanoiaHelper.isParanoia() }, slug = "paranoia-open") { ParanoiaActivity() }
        }
        section(R.string.InuBiometricConfirm, visible = { BiometricHelper.isSupported() }) {
            toggle(InuConfig.BIOMETRIC_CONFIRM_DELETE_CHAT, R.string.InuBiometricConfirmDeleteChat, R.string.InuBiometricConfirmDeleteChatInfo)
            toggle(InuConfig.BIOMETRIC_CONFIRM_LOGOUT, R.string.InuBiometricConfirmLogout, R.string.InuBiometricConfirmLogoutInfo)
            toggle(InuConfig.BIOMETRIC_ALLOW_DEVICE_CREDENTIAL, R.string.InuBiometricAllowDeviceCredential, R.string.InuBiometricAllowDeviceCredentialInfo)
            toggle(
                InuConfig.BIOMETRIC_LOCK_ARCHIVE, R.string.InuBiometricLockArchive, R.string.InuBiometricLockArchiveInfo,
                onChange = { page, _ -> page.refresh() },
            )
            toggle(
                InuConfig.BIOMETRIC_LOCK_ARCHIVE_EVERY_TIME, R.string.InuBiometricLockArchiveEveryTime, R.string.InuBiometricLockArchiveEveryTimeInfo,
                visible = { InuConfig.BIOMETRIC_LOCK_ARCHIVE.value },
            )
        }
        section(0, R.string.InuBiometricExplicitConfirmationInfo, visible = { BiometricHelper.isSupported() && BiometricHelper.hasPassiveBiometricSensor() }) {
            group("biometric-require-confirmation", R.string.InuBiometricExplicitConfirmation) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuBiometricExplicitConfirmation),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuBiometricRequireConfirmationPasscode, InuConfig.BIOMETRIC_REQUIRE_CONFIRMATION_PASSCODE),
                        ExpandableBoolGroup.Option(R.string.InuBiometricRequireConfirmationBots, InuConfig.BIOMETRIC_REQUIRE_CONFIRMATION_BOTS),
                        ExpandableBoolGroup.Option(R.string.InuBiometricRequireConfirmationActions, InuConfig.BIOMETRIC_REQUIRE_CONFIRMATION_ACTIONS),
                    ),
                    sectionId = id,
                )
            }
        }
    }

    val PRIVACY_ANONYMITY = schema("privacy-anonymity", R.string.InuPrivacyAnonymity, R.drawable.entiny_eye_off, R.string.InuRootPrivacy) {
        section {
            link(R.string.InuDeviceSpoof, R.drawable.entiny_device_spoof, slug = "device-spoof-open") { DeviceSpoofSettingsActivity() }
            link(R.string.InuTypingSpoof, R.drawable.entiny_typing_status, slug = "typing-spoof-open") { TypingSpoofQuickListSettingsActivity() }
        }
        section(R.string.PrivacyTitle) {
            toggle(InuConfig.HIDE_MY_PHONE_NUMBER, R.string.InuHideMyPhoneNumber)
            toggle(
                InuConfig.HIDE_SYSTEM_ACCOUNT, R.string.InuHideSystemAccount, R.string.InuHideSystemAccountInfo,
                onChange = { _, _ -> SystemAccountHelper.onToggled() },
            )
            toggle(InuConfig.NO_JOINED_NOTIFICATIONS, R.string.InuNoJoinedNotifications, R.string.InuNoJoinedNotificationsInfo)
            toggle(InuConfig.STREAMER_MODE, R.string.InuStreamerMode, R.string.InuStreamerModeInfo, onChange = { page, _ ->
                page.parentActivity?.window?.let { FlagSecureReason.inu_update(it) }
            })
        }
        section(R.string.InuRootChats) {
            toggle(InuConfig.PREVIEW_PRIVATE_CHANNELS, R.string.InuPreviewPrivateChannels, R.string.InuPreviewPrivateChannelsInfo)
            toggle(InuConfig.DISABLE_SENSITIVE, R.string.InuDisableSensitive, R.string.InuDisableSensitiveInfo)
        }
        section(R.string.DataSettings) {
            toggle(InuConfig.DISABLE_DRAFT_UPLOAD, R.string.InuDisableDraftUpload, R.string.InuDisableDraftUploadInfo)
            toggle(
                InuConfig.DONT_AUTOPLAY_WIDGETS, R.string.InuDontAutoplayWidgets, R.string.InuDontAutoplayWidgetsInfo,
                onChange = { _, new -> if (new) WidgetMedia.inu_onAutoplayDisabled() },
            )
            toggle(InuConfig.DISABLE_TELEMETRY, R.string.InuDisableTelemetry, R.string.InuDisableTelemetryInfo)
            toggle(InuConfig.FORCE_RELAY_CALLS, R.string.InuForceRelayCalls, R.string.InuForceRelayCallsInfo)
        }
        section(R.string.InuStripTrackingParams) {
            toggle(InuConfig.STRIP_TRACKING_PARAMS_ON_OPEN, R.string.InuStripTrackingParamsOnOpen, onChange = { page, _ -> page.refresh() })
            toggle(InuConfig.STRIP_TRACKING_PARAMS_ON_PASTE, R.string.InuStripTrackingParamsOnPaste, onChange = { page, _ -> page.refresh() })
            toggle(
                InuConfig.RESOLVE_TRACKABLE_REDIRECTS, R.string.InuResolveTrackableRedirects, R.string.InuResolveTrackableRedirectsInfo,
                visible = { InuConfig.STRIP_TRACKING_PARAMS_ON_OPEN.value || InuConfig.STRIP_TRACKING_PARAMS_ON_PASTE.value },
            )
            custom(
                "strip-tracking-params-source", R.string.InuStripTrackingParamsSourceRow,
                build = { page, id -> UItem.asCustom(id, trackingSourceRow(page, id)) },
            )
        }
    }

    val RESTRICTED = schema("restricted-features", R.string.InuRestrictedFeatures, R.drawable.entiny_permissions) {
        section(R.string.InuContentProtectionBypass) {
            toggle(InuConfig.SAVE_ANY_STORY, R.string.InuSaveAnyStory, R.string.InuSaveAnyStoryInfo)
            toggle(InuConfig.AUTO_SAVE_STORIES, R.string.InuAutoSaveStories, R.string.InuAutoSaveStoriesInfo)
            toggle(
                InuConfig.ALLOW_FORWARD_RESTRICTED, R.string.InuRestrictedContentMode, R.string.InuAllowForwardRestrictedInfo,
                onChange = { page, on ->
                    val ctx = page.parentActivity
                    if (on && ctx != null) {
                        page.showDialog(
                            AlertDialog.Builder(ctx, page.resourceProvider)
                                .setTitle(LocaleController.getString(R.string.InuRestrictedContentMode))
                                .setMessage(LocaleController.getString(R.string.InuAllowForwardRestrictedWarning))
                                .setPositiveButton(LocaleController.getString(R.string.OK), null)
                                .create()
                        )
                    }
                },
            )
            toggle(InuConfig.ALLOW_SCREENSHOTS, R.string.InuDisableFlagSecure, R.string.InuDisableFlagSecureInfo, onChange = { page, _ -> page.rebuildSoft() })
            toggle(InuConfig.SUPPRESS_SCREENSHOT_NOTIFICATION, R.string.InuSuppressScreenshotNotification, R.string.InuSuppressScreenshotNotificationInfo, visible = { InuConfig.ALLOW_SCREENSHOTS.value })
            toggle(InuConfig.BYPASS_GIF_RESTRICTIONS, R.string.InuBypassGifRestrictions, R.string.InuBypassGifRestrictionsInfo)
        }
        section(R.string.InuPremiumUnlock) {
            toggle(
                InuConfig.LOCAL_PREMIUM, R.string.InuLocalPremium, R.string.InuLocalPremiumInfo,
                onChange = { page, on ->
                    val account = page.currentAccount
                    val userConfig = UserConfig.getInstance(account)
                    if (on) {
                        LocalPremiumHelper.seedRealPremium(userConfig.getCurrentUser(), account)
                        LocalPremiumHelper.applyToSelfUser(userConfig.getCurrentUser(), account)
                    } else {
                        LocalPremiumHelper.clearSelfUser(userConfig.getCurrentUser(), account)
                    }
                    NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.currentUserPremiumStatusChanged)
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.premiumStatusChangedGlobal)
                },
            )
            toggle(InuConfig.LOCAL_CUSTOM_EMOJI, R.string.InuLocalCustomEmoji, R.string.InuLocalCustomEmojiInfo)
            toggle(InuConfig.LOCAL_REACTIONS, R.string.InuLocalReactions, R.string.InuLocalReactionsInfo)
        }
        section(R.string.InuUnlimitedLimits) {
            toggle(InuConfig.UNLIMITED_PINNED_CHATS, R.string.InuUnlimitedPinnedChats, R.string.InuUnlimitedPinnedChatsInfo)
            toggle(InuConfig.UNLIMITED_FAVORITE_STICKERS, R.string.InuUnlimitedFavoriteStickers, R.string.InuUnlimitedFavoriteStickersInfo)
            toggle(InuConfig.UNLIMITED_FOLDER_CHATS, R.string.InuUnlimitedFolderChats, R.string.InuUnlimitedFolderChatsInfo)
            toggle(InuConfig.LOCAL_FOLDERS, R.string.InuLocalFolders, R.string.InuLocalFoldersInfo)
        }
        section(R.string.InuAdBlockSection) {
            toggle(InuConfig.HIDE_SPONSORED_MESSAGES, R.string.InuHideSponsoredMessages, R.string.InuHideSponsoredMessagesInfo)
            toggle(InuConfig.HIDE_PROXY_SPONSOR_CHAT, R.string.InuHideProxySponsorChat, R.string.InuHideProxySponsorChatInfo)
            toggle(InuConfig.HIDE_BUSINESS_BOT_BANNER, R.string.InuHideBusinessBotBanner, R.string.InuHideBusinessBotBannerInfo)
        }
    }

    val AI_TRANSLATOR = schema("ai-translator", R.string.InuAiAndTranslator, R.drawable.entiny_ai_translation) {
        section {
            link(R.string.InuTranslator, R.drawable.entiny_translator, slug = "open-translator") { TranslatorSettingsActivity() }
            link(R.string.InuAiChatTitle, R.drawable.entiny_ai_translation, slug = "ai-settings-open") { AiSettingsActivity() }
        }
        section(R.string.InuAnnoyancesAi) {
            group("hide-ai-features", R.string.InuHideAiFeatures) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuHideAiFeatures),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHideMessageSummary, InuConfig.HIDE_MESSAGE_SUMMARY),
                        ExpandableBoolGroup.Option(R.string.InuHideIvSummary, InuConfig.HIDE_IV_SUMMARY),
                    ),
                    sectionId = id,
                )
            }
        }
    }

    val FOLDERS = schema("folders", R.string.InuFolders, R.drawable.settings_folders, R.string.InuRootInterface) {
        section(R.string.TopicsLayoutTabs) {
            custom(
                "folders-preview", R.string.InuFolders,
                build = { page, id -> DialogsSettingsHelper.filterPreviewItem(page, id) },
            )
            custom(
                "folders-display-mode", R.string.InuShowOnTabs,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuShowOnTabs), DialogsSettingsHelper.foldersDisplayLabel()) },
                click = { page, view -> DialogsSettingsHelper.showFoldersDisplayMode(page, view) },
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
                    DialogsSettingsHelper.filterPreview(page)?.refreshCounters()
                    DialogsSettingsHelper.filterPreview(page)?.refresh()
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
            link(R.string.InuDialogsMenuOrder, R.drawable.entiny_compact_view, slug = "dialogs-menu-order") { DialogsMenuOrderActivity() }
        }
        section(R.string.InuCategoryAppearance) {
            toggle(InuConfig.IOS_CHAT_LIST, R.string.InuIosChatList)
            custom(
                "dialogs-title-text", R.string.InuTitleText,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuTitleText), DialogsSettingsHelper.titleTextLabel(InuConfig.DIALOGS_TITLE_TEXT.value)) },
                click = { page, view -> DialogsSettingsHelper.showTitleText(page, view) },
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
            custom(
                "pull-down-action", R.string.InuPullDownAction,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuPullDownAction), DialogsSettingsHelper.pullDownActionLabel(InuConfig.PULL_DOWN_ACTION.value)) },
                click = { page, _ -> DialogsSettingsHelper.showPullDownAction(page) },
            )
            toggle(InuConfig.DISABLE_SWIPE_TO_HIDE_GENERAL_TOPIC, R.string.InuDisableSwipeToHideGeneralTopic)
            toggle(InuConfig.DIALOG_AVATAR_OPENS_PROFILE, R.string.InuDialogAvatarOpensProfile, R.string.InuDialogAvatarOpensProfileInfo)
        }
        section(R.string.AccActionChatPreview) {
            toggle(InuConfig.INTERACTIVE_CHAT_PREVIEW, R.string.InuDisableChatPreviewExpand, R.string.InuDisableChatPreviewExpandInfo)
            toggle(InuConfig.CHAT_PREVIEW_BUTTONS, R.string.InuChatPreviewButtons, R.string.InuChatPreviewButtonsInfo)
            toggle(InuConfig.CHAT_PREVIEW_SHEET, R.string.InuChatPreviewSheet, R.string.InuChatPreviewSheetInfo)
            toggle(
                InuConfig.HIDE_DIALOG_PREVIEW, R.string.InuHideDialogPreview, R.string.InuHideDialogPreviewInfo,
                onChange = { _, _ -> DialogPreviewHelper.refresh() },
            )
        }
        section(R.string.CommunityChatVisibilitySection) {
            toggle(InuConfig.HIDE_BOT_WEBVIEW_DIALOGS, R.string.InuHideBotWebViewDialogs, onChange = { page, _ -> page.rebuildAll() })
            custom(
                "community-display-mode", R.string.InuCommunityDisplayMode,
                build = { _, id ->
                    UItem.asButton(
                        id,
                        R.drawable.entiny_profile_accounts,
                        LocaleController.getString(R.string.InuCommunityDisplayMode),
                        DialogsSettingsHelper.communityDisplayModeLabel(InuConfig.COMMUNITY_DISPLAY_MODE.value),
                    )
                },
                click = { page, _ -> DialogsSettingsHelper.showCommunityDisplayMode(page) },
            )
            toggle(InuConfig.LINKED_CHATS, R.string.InuLinkedChats, R.string.InuLinkedChatsInfo, experimental = true, onChange = { page, _ -> page.rebuildAll() })
        }
        section(R.string.DownloadsTabs) {
            custom(
                "always-show-downloads", R.string.InuAlwaysShowDownloads,
                build = { _, id ->
                    val mode = if (InuConfig.HIDE_DOWNLOADS_BUTTON.value) 2 else if (InuConfig.ALWAYS_SHOW_DOWNLOADS.value) 1 else 0
                    val labels = listOf(R.string.InuMonetThemeAuto, R.string.InuAlwaysShowDownloadsInfo, R.string.InuHideDownloadsButtonInfo)
                    UItem.asButton(id, R.drawable.inu_download_arrow, LocaleController.getString(R.string.InuAlwaysShowDownloads), LocaleController.getString(labels[mode]))
                },
                click = { page, view ->
                    val mode = if (InuConfig.HIDE_DOWNLOADS_BUTTON.value) 2 else if (InuConfig.ALWAYS_SHOW_DOWNLOADS.value) 1 else 0
                    RadioItemOptions.show(page, view, listOf(R.string.InuMonetThemeAuto, R.string.InuAlwaysShowDownloadsInfo, R.string.InuHideDownloadsButtonInfo).map { LocaleController.getString(it) }, mode) { which ->
                        InuConfig.ALWAYS_SHOW_DOWNLOADS.value = which == 1
                        InuConfig.HIDE_DOWNLOADS_BUTTON.value = which == 2
                        page.refresh()
                    }
                },
            )
        }
        section(R.string.InuDialogsFab) {
            toggle(InuConfig.DIALOGS_FAB_HIDE, R.string.InuDialogsFabHide, onChange = { page, _ -> page.rebuildAll() })
            custom(
                "fab-main-action", R.string.InuDialogsFabMainAction,
                build = { _, id ->
                    UItem.asButton(
                        id,
                        R.drawable.entiny_add,
                        LocaleController.getString(R.string.InuDialogsFabMainAction),
                        DialogsFabHelper.Action.fromValue(InuConfig.DIALOGS_FAB_MAIN_ACTION.value).label(),
                    )
                },
                click = { page, view -> DialogsSettingsHelper.showFabAction(page, view, InuConfig.DIALOGS_FAB_MAIN_ACTION) },
            )
            custom(
                "fab-secondary-action", R.string.InuDialogsFabSecondaryAction,
                build = { _, id ->
                    UItem.asButton(
                        id,
                        LocaleController.getString(R.string.InuDialogsFabSecondaryAction),
                        DialogsFabHelper.Action.fromValue(InuConfig.DIALOGS_FAB_SECONDARY_ACTION.value).label(),
                    )
                },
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
        section(R.string.InuRecentChats, R.string.InuRecentChatsStyleInfo) {
            toggle(
                InuConfig.RECENT_CHATS_ENABLED, R.string.InuRecentChats,
                onChange = { page, on ->
                    if (on) RecentChatsHelper.showInMenus()
                    page.refresh()
                    RecentChatsHelper.notifyChanged()
                },
            )
            choice(
                InuConfig.RECENT_CHATS_STYLE, R.string.InuRecentChatsStyle,
                listOf(
                    R.string.InuRecentChatsStylePopup,
                    R.string.InuRecentChatsStyleSidebar,
                    R.string.InuRecentChatsStylePage,
                    R.string.InuRecentChatsStyleStrip,
                ),
                visible = { InuConfig.RECENT_CHATS_ENABLED.value },
                onChange = { RecentChatsHelper.notifyChanged() },
            )
            custom(
                "recent-chats-limit", R.string.InuRecentChatsLimit,
                visible = { InuConfig.RECENT_CHATS_ENABLED.value },
                build = { _, id ->
                    UItem.asButton(id, LocaleController.getString(R.string.InuRecentChatsLimit), recentLimitLabel(InuConfig.RECENT_CHATS_LIMIT.value))
                },
                click = { page, view ->
                    RadioItemOptions.show(
                        page, view,
                        RECENT_LIMITS.map { recentLimitLabel(it) },
                        RECENT_LIMITS.indexOf(InuConfig.RECENT_CHATS_LIMIT.value).coerceAtLeast(0),
                    ) { which -> InuConfig.RECENT_CHATS_LIMIT.value = RECENT_LIMITS[which] }
                },
            )
            toggle(
                InuConfig.HIDE_RECENT_CHATS_SHORTCUTS, R.string.InuHideRecentChatsShortcuts, R.string.InuHideRecentChatsShortcutsInfo,
                visible = { InuConfig.RECENT_CHATS_ENABLED.value },
                onChange = { page, _ -> MediaDataController.getInstance(page.currentAccount).buildShortcuts() },
            )
            custom(
                "clear-recent-chats", R.string.InuClearRecentChats,
                visible = { InuConfig.RECENT_CHATS_ENABLED.value },
                build = { _, id ->
                    UItem.asButton(id, R.drawable.entiny_clear_recent_chats, LocaleController.getString(R.string.InuClearRecentChats)).also { it.red = true }
                },
                click = { page, _ ->
                    val ctx = page.parentActivity
                    if (ctx != null) {
                        AlertDialog.Builder(ctx, page.resourceProvider)
                            .setTitle(LocaleController.getString(R.string.InuClearRecentChats))
                            .setMessage(LocaleController.getString(R.string.InuClearRecentChatsAlert))
                            .setPositiveButton(LocaleController.getString(R.string.ClearButton).uppercase()) { _, _ ->
                                RecentChatsHelper.clearRecentDialogs(page.currentAccount)
                            }
                            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                            .makeRed(AlertDialog.BUTTON_POSITIVE)
                            .show()
                    }
                },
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
        section {
            custom(
                null, R.string.InuBottomTabs,
                visible = { !InuConfig.BOTTOM_TABS_HIDE.value },
                build = BottomTabsSettings::previewItem,
            )
            toggle(
                InuConfig.BOTTOM_TABS_HIDE, R.string.InuBottomTabsHide, R.string.InuBottomTabsHideInfo,
                onChange = { page, _ ->
                    page.refresh()
                    page.rebuildAll()
                },
            )
        }
        section(visible = { !InuConfig.BOTTOM_TABS_HIDE.value }) {
            custom(
                "bottom-tabs-style", R.string.InuBottomTabsStyle,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuBottomTabsStyle), BottomTabsSettings.styleLabel()) },
                click = BottomTabsSettings::showStyle,
            )
        }
        section(footerRes = R.string.InuBottomTabsOrderInfo, visible = { !InuConfig.BOTTOM_TABS_HIDE.value }) {
            reorder(
                "bottom-tabs-preview", R.string.InuBottomTabsOrder,
                build = { BottomTabsSettings.orderRows(it).build() },
                save = { page, entries -> BottomTabsSettings.orderRows(page).save(entries) },
            )
        }
        section(R.string.InuCategoryAppearance, visible = { !InuConfig.BOTTOM_TABS_HIDE.value }) {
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
                onChange = { page -> BottomTabsSettings.changed(page) },
            )
            toggle(
                InuConfig.BOTTOM_TABS_HIDE_BADGES, R.string.InuBottomTabsHideBadges,
                onChange = { page, _ -> BottomTabsSettings.changed(page) },
            )
            toggle(
                InuConfig.BOTTOM_TABS_HIDE_PROFILE_AVATAR, R.string.InuBottomTabsHideProfileAvatar,
                onChange = { page, _ -> BottomTabsSettings.changed(page) },
            )
            toggle(
                InuConfig.BOTTOM_TABS_HIDE_FADE, R.string.InuBottomTabsHideFade,
                onChange = { page, _ -> BottomTabsSettings.changed(page) },
            )
            slider(
                InuConfig.IOS_BOTTOM_BAR_TRANSPARENCY, R.string.InuIosBottomBarTransparency,
                0f, InuConfig.IOS_BOTTOM_BAR_MAX_TRANSPARENCY.toFloat(),
                format = { "${it.toInt()}%" },
                visible = { MainTabsHelper.isIos },
                onChanged = BottomTabsSettings::refreshPreview,
                onReleased = { desu.inugram.helpers.theme.GlassGlareHelper.invalidateLiquidGlass() },
            )
        }
        section(R.string.Search, visible = { !InuConfig.BOTTOM_TABS_HIDE.value }) {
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
        section(R.string.InuChatNavigation, visible = { !InuConfig.BOTTOM_TABS_HIDE.value }) {
            toggle(
                InuConfig.BOTTOM_TABS_HIDE_ON_SCROLL, R.string.InuBottomTabsHideOnScroll, R.string.InuBottomTabsHideOnScrollInfo,
                onChange = { page, _ -> BottomTabsSettings.refreshPreview(page) },
            )
            toggle(
                InuConfig.BOTTOM_TABS_DISABLE_PROFILE_SWIPE, R.string.InuBottomTabsDisableProfileSwipe, R.string.InuBottomTabsDisableProfileSwipeInfo,
            )
            custom(
                "start-tab", R.string.InuStartTab,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuStartTab), BottomTabsSettings.startTabLabel()) },
                click = { page, _ -> BottomTabsSettings.showStartTab(page) },
            )
            toggle(
                InuConfig.IOS_CHATS_TAB_RETURNS_TO_FIRST_FOLDER, R.string.InuIosChatsTabFirstFolder, R.string.InuIosChatsTabFirstFolderInfo,
                visible = { MainTabsHelper.isIos },
            )
        }
        section(visible = { !InuConfig.BOTTOM_TABS_HIDE.value }) {
            custom(
                "bottom-tabs-reset", R.string.InuMainTabsCustomizeReset,
                build = { _, id -> UItem.asButton(id, R.drawable.entiny_backup_reset, LocaleController.getString(R.string.InuMainTabsCustomizeReset)) },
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
            toggle(
                InuConfig.DRAWER_KEEP_OPTIONS_MENU, R.string.InuDrawerKeepOptionsMenu, R.string.InuDrawerKeepOptionsMenuInfo,
                visible = { InuConfig.NAVIGATION_DRAWER.value },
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

    val SYSTEM = schema("system", R.string.InuRootSystem, R.drawable.entiny_app_controls) {
        section {
            link(R.string.InuBackupSettings, R.drawable.entiny_cloud, slug = "backup-settings-open") { BackupSettingsActivity() }
            link(R.string.InuCacheManagement, R.drawable.entiny_trash, slug = "additional-cache-management") { CacheManagementSettingsActivity() }
            link(R.string.InuPerformanceAndAnimations, R.drawable.entiny_activity, slug = "performance-animations-open") { SchemaPageActivity(PERFORMANCE) }
            link(R.string.InuLogsAndDebug, R.drawable.entiny_terminal, slug = "debug-open") { DebugSettingsActivity() }
        }
    }

    val PERFORMANCE = schema("performance-animations", R.string.InuPerformanceAndAnimations, R.drawable.entiny_activity, R.string.InuRootSystem) {
        section(R.string.InuDeviceSection) {
            toggle(InuConfig.FORCE_NO_VIBRATION, R.string.InuForceNoVibration, R.string.InuForceNoVibrationInfo)
            toggle(InuConfig.MEMORY_TRIM, R.string.InuMemoryTrim, R.string.InuMemoryTrimInfo)
            custom(
                "performance-class", R.string.InuPerformanceClass,
                build = { _, id ->
                    UItem.asButton(
                        id,
                        LocaleController.getString(R.string.InuPerformanceClass),
                        performanceClassLabel(SharedConfig.getDevicePerformanceClass()),
                    )
                },
                click = { page, _ -> showPerformanceClassSelector(page) },
            )
            custom(
                "text-classifier-mode", R.string.InuTextClassifierMode,
                visible = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.P },
                build = { _, id ->
                    UItem.asButton(
                        id,
                        LocaleController.getString(R.string.InuTextClassifierMode),
                        textClassifierModeLabel(InuConfig.TEXT_CLASSIFIER_MODE.value),
                    )
                },
                click = { page, _ -> showTextClassifierModeSelector(page) },
            )
        }
        section(R.string.InuMotion, R.string.InuAnimationSpeedInfo) {
            toggle(InuConfig.SPRING_ANIMATIONS, R.string.InuSpringAnimations)
            toggle(InuConfig.DISABLE_SCRIM_BLUR, R.string.InuDisableScrimBlur, R.string.InuDisableScrimBlurInfo, onChange = { page, _ -> page.refresh() })
            slider(
                InuConfig.SCRIM_BLUR_STRENGTH, R.string.InuScrimBlurStrength, 20f, 150f, 5f,
                format = { "${it.toInt()}%" },
                visible = { !InuConfig.DISABLE_SCRIM_BLUR.value },
            )
            toggle(InuConfig.REDUCE_MENU_MOTION, R.string.InuReduceMenuMotion, R.string.InuReduceMenuMotionInfo)
            toggle(InuConfig.SIMPLE_ATTACH_POPUP_ANIMATION, R.string.InuSimpleAttachPopupAnimation)
            toggle(InuConfig.OPTIMIZED_ATTACHMENT_MENU, R.string.InuOptimizedAttachmentMenu, R.string.InuOptimizedAttachmentMenuInfo)
            choice(
                InuConfig.PREDICTIVE_BACK_MODE, R.string.InuPredictiveBack,
                listOf(R.string.InuPredictiveBackOff, R.string.InuPredictiveBackStock, R.string.InuPredictiveBackMaterial3),
                visible = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
                onChange = { page -> page.showRestart() },
            )
            custom(
                "animation-speed", R.string.InuAnimationSpeed,
                build = { page, id ->
                    val cell = page.remember(id) {
                        SliderCell(
                            page.context!!, min = 0.5f, max = 3f,
                            defaultValue = InuConfig.ANIMATION_SPEED.default,
                            initialValue = if (InuConfig.ANIMATION_SPEED.value >= 3f) 3f else InuConfig.ANIMATION_SPEED.value,
                            step = 0.05f,
                            title = LocaleController.getString(R.string.InuAnimationSpeed),
                            format = {
                                if (it >= 3f) LocaleController.getString(R.string.InuAnimationSpeedInstant)
                                else String.format("%.2fx", it)
                            },
                            onChanged = {
                                InuConfig.ANIMATION_SPEED.value = if (it >= 3f) 9999f else it
                                InuHooks.syncAnimationSpeed()
                            },
                        )
                    }
                    cell.updateColors()
                    UItem.asCustom(id, cell)
                },
            )
        }
    }

    val NETWORK = schema("network-notifications", R.string.InuNetworkAndNotifications, R.drawable.entiny_network_notifications) {
        section {
            link(R.string.InuNotificationsPage, R.drawable.entiny_service_notification, slug = "notifications-open") { SchemaPageActivity(NOTIFICATIONS) }
            link(R.string.InuDownloadsPage, R.drawable.entiny_download_folder, slug = "downloads-open") { SchemaPageActivity(DOWNLOADS) }
            link(R.string.InuProxyPage, R.drawable.entiny_proxy, slug = "proxy-open") { SchemaPageActivity(PROXY) }
        }
    }

    val NOTIFICATIONS = schema("notifications", R.string.InuNotificationsPage, R.drawable.entiny_service_notification, R.string.InuNetworkAndNotifications) {
        section(R.string.InuNotificationsPage) {
            choice(
                InuConfig.NOTIFICATION_ICON, R.string.InuNotificationIcon,
                listOf(R.string.InuNotificationIconTelegram, R.string.InuNotificationIconEntinygram, R.string.InuNotificationIconOldEntinygram),
                values = intArrayOf(
                    InuConfig.NotificationIconItem.TELEGRAM,
                    InuConfig.NotificationIconItem.ENTINYGRAM,
                    InuConfig.NotificationIconItem.OLD_ENTINYGRAM,
                ),
                onChange = { page -> page.showRestart() },
            )
            toggle(InuConfig.DISABLE_CHAT_BUBBLES, R.string.InuDisableChatBubbles)
        }
        section(R.string.InuPushHeader) {
            custom(
                "additional-unified-push", R.string.InuUnifiedPush,
                build = { page, id ->
                    page.twoLineCheck(id, R.string.InuUnifiedPush, R.string.InuUnifiedPushInfo, UnifiedPushHelper.isEnabled(), true)
                },
                click = { page, _ -> PushSettingsHelper.toggleUnifiedPush(page) },
            )
            custom(
                "additional-background-service", R.string.InuBackgroundService,
                build = { page, id ->
                    page.twoLineCheck(id, R.string.InuBackgroundService, R.string.InuBackgroundServiceInfo, InuConfig.FOREGROUND_PUSH_SERVICE.value, false)
                },
                click = { page, view -> PushSettingsHelper.toggleBackgroundService(page, view) },
            )
            custom(
                "background-service-channel", R.string.InuBackgroundServiceHideNotification,
                visible = { InuConfig.FOREGROUND_PUSH_SERVICE.value && Build.VERSION.SDK_INT >= 26 },
                build = { _, id ->
                    UItem.asButton(
                        id,
                        R.drawable.entiny_service_notification,
                        LocaleController.getString(R.string.InuBackgroundServiceHideNotification),
                        LocaleController.getString(R.string.InuBackgroundServiceHideNotificationInfo),
                    )
                },
                click = { page, _ -> PushSettingsHelper.openServiceChannelSettings(page) },
            )
            custom(
                "unified-push-distributor", R.string.InuUnifiedPushDistributor,
                visible = { UnifiedPushHelper.isEnabled() },
                build = { _, id ->
                    UItem.asButton(
                        id,
                        R.drawable.entiny_push_distributor,
                        LocaleController.getString(R.string.InuUnifiedPushDistributor),
                        UnifiedPushHelper.currentDistributor()?.let(PushSettingsHelper::appLabel)
                            ?: LocaleController.getString(R.string.InuUnifiedPushNoDistributor),
                    )
                },
                click = { page, view -> PushSettingsHelper.pickDistributor(page, view) },
            )
            custom(
                "additional-unified-push-gateway", R.string.InuUnifiedPushGateway,
                visible = { UnifiedPushHelper.isEnabled() },
                build = { _, id ->
                    val gw = UnifiedPushHelper.getGateway()
                    val subtitle = when {
                        gw.isEmpty() -> LocaleController.getString(R.string.InuUnifiedPushGatewayDirect)
                        gw == UnifiedPushHelper.DEFAULT_GATEWAY -> "${LocaleController.getString(R.string.InuUnifiedPushGatewayDefault)} ($gw)"
                        else -> gw
                    }
                    UItem.asButton(id, R.drawable.entiny_push_gateway, LocaleController.getString(R.string.InuUnifiedPushGateway), subtitle)
                },
                click = { page, _ -> PushSettingsHelper.editGateway(page) },
            )
        }
    }

    val DOWNLOADS = schema("downloads", R.string.InuDownloadsPage, R.drawable.entiny_download_folder, R.string.InuNetworkAndNotifications) {
        section(R.string.InuFasterDownloadsSection) {
            toggle(InuConfig.FASTER_DOWNLOADS, R.string.InuFasterDownloads)
            toggle(InuConfig.FASTER_UPLOADS, R.string.InuFasterUploads)
        }
        section(R.string.InuDownloadsPage) {
            custom(
                "download-directory", R.string.InuDownloadDirectory,
                build = { _, id ->
                    UItem.asButton(id, R.drawable.entiny_download_folder, LocaleController.getString(R.string.InuDownloadDirectory), InuConfig.DOWNLOAD_DIRECTORY.value)
                },
                click = { page, view ->
                    RadioItemOptions.show(
                        page, view, DOWNLOAD_DIRECTORIES,
                        DOWNLOAD_DIRECTORIES.indexOf(InuConfig.DOWNLOAD_DIRECTORY.value),
                    ) { which ->
                        InuConfig.DOWNLOAD_DIRECTORY.value = DOWNLOAD_DIRECTORIES[which]
                        org.telegram.messenger.ImageLoader.getInstance().checkMediaPaths()
                        BulletinFactory.of(page)
                            .createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.InuDownloadDirectoryApplied))
                            .show()
                    }
                },
            )
            toggle(InuConfig.SAVE_FILENAME_DATE, R.string.InuSaveFilenameDate, R.string.InuSaveFilenameDateInfo)
        }
    }

    val PROXY = schema("proxy", R.string.InuProxyPage, R.drawable.entiny_proxy, R.string.InuNetworkAndNotifications) {
        notice(R.string.InuProxyDisclaimer)
        section {
            custom(
                "proxy-list-open", R.string.ProxySettings,
                build = { _, id -> UItem.asButton(id, R.drawable.entiny_proxy_list, LocaleController.getString(R.string.ProxySettings)) },
                click = { page, _ -> page.presentFragment(ProxyListActivity()) },
            )
            toggle(
                InuConfig.AUTO_DISABLE_PROXY_ON_VPN, R.string.InuAutoDisableProxyOnVpn,
                onChange = { _, _ -> ProxyVpnHelper.reconcile() },
            )
        }
        section(R.string.InuProxyListHeader) {
            toggle(InuConfig.PROXY_LIST_TOOLS, R.string.InuProxyListTools, R.string.InuProxyListToolsInfo)
            toggle(InuConfig.PROXY_LIST_MENU, R.string.InuProxyListMenu, R.string.InuProxyListMenuInfo)
            toggle(InuConfig.PROXY_CONNECT_CHOICE, R.string.InuProxyConnectChoice, R.string.InuProxyConnectChoiceInfo)
        }
        section(R.string.InuProxyLinksHeader) {
            toggle(InuConfig.PROXY_LINK_ALERT, R.string.InuProxyLinkAlert, R.string.InuProxyLinkAlertInfo)
        }
        section(R.string.InuProxyRotationHeader) {
            toggle(
                InuConfig.PROXY_AGGRESSIVE_ROTATION, R.string.InuProxyAggressiveRotation, R.string.InuProxyAggressiveRotationInfo,
                onChange = { _, _ -> ProxyRotationHelper.onToggle() },
            )
        }
        section(R.string.InuProxyTunnelHeader) {
            toggle(
                InuConfig.ANTICENSOR_WS_TUNNEL, R.string.InuWsTunnel, R.string.InuWsTunnelInfo,
                onChange = { _, on -> CensorshipHelper.setTunnelEnabled(on) },
            )
            toggle(
                InuConfig.LEAK_GUARD, R.string.InuLeakGuard, R.string.InuLeakGuardInfo,
                onChange = { _, on -> CensorshipHelper.setLeakGuardEnabled(on) },
            )
        }
    }

    private val AVATAR_PREVIEW_KEY = InuUtils.generateId()

    val STYLE = schema("style", R.string.InuStylePage, R.drawable.entiny_appearance, R.string.InuRootInterface) {
        section {
            custom(
                null, 0,
                build = { page, _ ->
                    UItem.asCustom(page.remember(AVATAR_PREVIEW_KEY) { AvatarCornerPreviewCell(page.context!!) }.also { it.updatePreview() })
                },
            )
            toggle(
                InuConfig.UNIFIED_AVATAR_RADIUS, R.string.InuUnifiedCornerRadius, R.string.InuUnifiedCornerRadiusInfo,
                onChange = { page, _ -> page.peek<AvatarCornerPreviewCell>(AVATAR_PREVIEW_KEY)?.updatePreview() },
            )
            toggle(
                InuConfig.HIDE_DIVIDERS, R.string.InuHideDividers, R.string.InuHideDividersInfo,
                onChange = { page, _ ->
                    page.rebuildAll()
                    page.rebuildSoft()
                },
            )
            toggle(InuConfig.ACCENT_ICONS, R.string.InuAccentIcons) { page, _ -> page.rebuildAll() }
            toggle(InuConfig.COMPACT_SETTINGS, R.string.InuCompactSettings) { page, _ -> page.rebuildAll() }
        }
        section(R.string.InuDesignStyle) {
            link(R.string.InuMaterial3, R.drawable.entiny_material_three, value = { LocaleController.getString(R.string.InuMaterial3SettingsInfo) }, slug = "material3-open", chevron = true) { Material3SettingsActivity() }
            group("non-island-ui", R.string.InuNonIslandUI, infoRes = R.string.InuNonIslandHint, onChange = { page, changed ->
                if (InuConfig.NON_ISLAND_HEADERS in changed) page.rebuildAll()
                if (InuConfig.NON_ISLAND_PHOTO_VIEWER in changed && org.telegram.ui.PhotoViewer.hasInstance()) org.telegram.ui.PhotoViewer.getInstance().destroyPhotoViewer()
                else if (InuConfig.NON_ISLAND_FOLDERS_BAR in changed || InuConfig.NON_ISLAND_GLOBAL_SEARCH in changed || InuConfig.HIDE_FADE_VIEW in changed) page.rebuildSoft()
                if (InuConfig.NON_ISLAND_CHAT_ELEMENTS in changed) {
                    if (InuConfig.NON_ISLAND_CHAT_ELEMENTS.value) InuConfig.IOS_INPUT_APPEARANCE.value = false
                    InuHooks.syncChatInputRowHeight()
                }
            }) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuNonIslandUI),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuNonIslandFoldersBar, InuConfig.NON_ISLAND_FOLDERS_BAR),
                        ExpandableBoolGroup.Option(R.string.InuNonIslandSharedMediaTabs, InuConfig.NON_ISLAND_SHARED_MEDIA_TABS),
                        ExpandableBoolGroup.Option(R.string.InuNonIslandGlobalSearch, InuConfig.NON_ISLAND_GLOBAL_SEARCH),
                        ExpandableBoolGroup.Option(R.string.InuNonIslandChatElements, InuConfig.NON_ISLAND_CHAT_ELEMENTS),
                        ExpandableBoolGroup.Option(R.string.InuNonIslandHeaders, InuConfig.NON_ISLAND_HEADERS),
                        ExpandableBoolGroup.Option(R.string.InuNonIslandPhotoViewer, InuConfig.NON_ISLAND_PHOTO_VIEWER),
                        ExpandableBoolGroup.Option(R.string.InuHideFadeView, InuConfig.HIDE_FADE_VIEW),
                    ),
                    sectionId = id,
                )
            }
            group("snowflakes", R.string.InuSnowflakes, onChange = { page, _ -> page.showRestartBulletin() }) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuSnowflakes),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuChatSnowflakes, InuConfig.CHAT_SNOWFLAKES),
                        ExpandableBoolGroup.Option(R.string.InuActionBarSnowflakes, InuConfig.ACTION_BAR_SNOWFLAKES),
                    ),
                    sectionId = id,
                )
            }
        }
        section(R.string.InuLiquidGlass) {
            custom(null, R.string.InuLiquidGlass, build = ScreenSettingsHelpers::glassPreviewItem)
            custom(
                "disable-glass-glare", R.string.InuGlassGlare,
                build = { _, id ->
                    UItem.asButton(id, LocaleController.getString(R.string.InuGlassGlare), ScreenSettingsHelpers.glassGlareLabel())
                },
                click = { page, _ -> ScreenSettingsHelpers.showGlassGlare(page) },
            )
            custom("liquid-glass-angle", R.string.InuLiquidGlassAngle, build = { page, id -> ScreenSettingsHelpers.glassSliderItem(page, id, R.string.InuLiquidGlassAngle, InuConfig.LIQUID_GLASS_ANGLE, 0..360, "°") })
            custom("liquid-glass-intensity", R.string.InuLiquidGlassIntensity, build = { page, id -> ScreenSettingsHelpers.glassSliderItem(page, id, R.string.InuLiquidGlassIntensity, InuConfig.LIQUID_GLASS_INTENSITY, 0..150) })
            custom("liquid-glass-tint", R.string.InuLiquidGlassTint, build = { page, id -> ScreenSettingsHelpers.glassSliderItem(page, id, R.string.InuLiquidGlassTint, InuConfig.LIQUID_GLASS_TINT, 0..100) })
            custom("liquid-glass-blur", R.string.InuLiquidGlassBlur, build = { page, id -> ScreenSettingsHelpers.glassSliderItem(page, id, R.string.InuLiquidGlassBlur, InuConfig.LIQUID_GLASS_BLUR, 10..200) })
            custom(
                "liquid-glass-reset", R.string.InuLiquidGlassReset,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuLiquidGlassReset)) },
                click = { page, _ -> ScreenSettingsHelpers.resetGlass(page) },
            )
        }
        section(R.string.InuTypographyAndIcons) {
            link(R.string.InuFonts, R.drawable.entiny_fonts, slug = "font") { FontsSettingsActivity() }
            toggle(InuConfig.SYSTEM_MESSAGE_FONT_SCALE, R.string.InuSystemMessageFontScale, R.string.InuSystemMessageFontScaleInfo)
            link(
                R.string.InuIconReplacement, R.drawable.entiny_icon_pack,
                value = { IconPackHelper.getActivePacksSummary() },
                slug = "icon-replacement",
                chevron = true,
            ) { IconPacksActivity() }
        }
        section(R.string.InuLayout, R.string.InuTabletModeInfo) {
            choice(
                InuConfig.TABLET_MODE, R.string.InuTabletMode,
                listOf(R.string.InuTabletModeAuto, R.string.InuTabletModeOn, R.string.InuTabletModeOff),
                onChange = { page ->
                    page.refresh()
                    page.showRestart()
                },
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

    val CLEANUP = schema("cleanup", R.string.InuCleanup, R.drawable.entiny_hide_clutter, R.string.InuRootInterface) {
        section(R.string.InuMenus) {
            link(R.string.InuMenuItemsVisibility, R.drawable.entiny_options_menu, slug = "menu-items-visibility") { MenuItemVisibilityActivity() }
        }
        section {
            group("hide-stories", R.string.InuAnnoyancesStories, onChange = { page, _ -> page.notifyAllAccounts(NotificationCenter.storiesUpdated) }) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuAnnoyancesStories),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHideStories, InuConfig.HIDE_STORIES),
                        ExpandableBoolGroup.Option(R.string.InuHideStoryAvatars, InuConfig.HIDE_STORY_AVATARS),
                        ExpandableBoolGroup.Option(R.string.InuDisableOverscrollStory, InuConfig.DISABLE_OVERSCROLL_STORY),
                        ExpandableBoolGroup.Option(R.string.InuHideRepostToStory, InuConfig.HIDE_REPOST_TO_STORY),
                        ExpandableBoolGroup.Option(R.string.InuHideProfileStoryButton, InuConfig.HIDE_PROFILE_STORY_BUTTON),
                        ExpandableBoolGroup.Option(R.string.InuHideProfileStoriesTab, InuConfig.HIDE_PROFILE_STORIES_TAB),
                    ),
                    sectionId = id,
                )
            }
            group("hide-gifts", R.string.InuAnnoyancesGifts, onChange = { page, changed -> if (InuConfig.HIDE_GIFT_CARDS_IN_CHAT in changed || InuConfig.HIDE_GIVEAWAYS in changed) page.showRestart() }) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuAnnoyancesGifts),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHideProfileGiftsTab, InuConfig.HIDE_PROFILE_GIFTS_TAB),
                        ExpandableBoolGroup.Option(R.string.InuHideProfileGiftButton, InuConfig.HIDE_PROFILE_GIFT_BUTTON),
                        ExpandableBoolGroup.Option(R.string.InuHideGiftButtonInput, InuConfig.HIDE_GIFT_BUTTON_INPUT),
                        ExpandableBoolGroup.Option(R.string.InuHideGiftCardsInChat, InuConfig.HIDE_GIFT_CARDS_IN_CHAT),
                        ExpandableBoolGroup.Option(R.string.InuHideGiftAuctionsHint, InuConfig.HIDE_GIFT_AUCTIONS_HINT),
                        ExpandableBoolGroup.Option(R.string.InuHideGiveaways, InuConfig.HIDE_GIVEAWAYS),
                    ),
                    sectionId = id,
                )
            }
            group("hide-premium", R.string.InuAnnoyancesPremium) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuAnnoyancesPremium),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHidePremiumBadge, InuConfig.HIDE_PREMIUM_BADGE),
                        ExpandableBoolGroup.Option(R.string.InuHideCollectibleStatus, InuConfig.HIDE_COLLECTIBLE_STATUS),
                        ExpandableBoolGroup.Option(R.string.InuHideAttachPremiumBadges, InuConfig.HIDE_ATTACH_PREMIUM_BADGES),
                        ExpandableBoolGroup.Option(R.string.InuHideEmojiPremiumUpsell, InuConfig.HIDE_EMOJI_PREMIUM_UPSELL),
                        ExpandableBoolGroup.Option(R.string.InuHideCaptionLimitUpsell, InuConfig.HIDE_CAPTION_LIMIT_UPSELL),
                        ExpandableBoolGroup.Option(R.string.InuHidePaidReactionUpsell, InuConfig.HIDE_PAID_REACTION_UPSELL),
                    ),
                    sectionId = id,
                )
            }
            group("hide-channels", R.string.InuAnnoyancesChannels, onChange = { page, changed -> if (InuConfig.HIDE_CHANNEL_RECOMMENDATIONS in changed) page.showRestart() }) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuAnnoyancesChannels),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHideSimilarChannelsTab, InuConfig.HIDE_SIMILAR_CHANNELS_TAB),
                        ExpandableBoolGroup.Option(R.string.InuHideChannelRecommendations, InuConfig.HIDE_CHANNEL_RECOMMENDATIONS),
                        ExpandableBoolGroup.Option(R.string.InuHideChannelShareButton, InuConfig.HIDE_CHANNEL_SHARE_BUTTON),
                        ExpandableBoolGroup.Option(R.string.InuHidePsaPromoChat, InuConfig.HIDE_PSA_PROMO_CHAT),
                    ),
                    sectionId = id,
                )
            }
        }
        section(R.string.InuAnnoyancesHints) {
            group("hide-suggestions", R.string.InuHideSuggestions) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuHideSuggestions),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHideSuggestionBirthdaySetup, InuConfig.HIDE_SUGGESTION_BIRTHDAY_SETUP),
                        ExpandableBoolGroup.Option(R.string.InuHideSuggestionBirthdayContacts, InuConfig.HIDE_SUGGESTION_BIRTHDAY_CONTACTS),
                        ExpandableBoolGroup.Option(R.string.InuHideSuggestionPassword, InuConfig.HIDE_SUGGESTION_PASSWORD),
                        ExpandableBoolGroup.Option(R.string.InuHideSuggestionPhone, InuConfig.HIDE_SUGGESTION_PHONE),
                        ExpandableBoolGroup.Option(R.string.InuHideSuggestionPremium, InuConfig.HIDE_SUGGESTION_PREMIUM),
                        ExpandableBoolGroup.Option(R.string.InuHideSuggestionCustom, InuConfig.HIDE_SUGGESTION_CUSTOM),
                    ),
                    sectionId = id,
                )
            }
            toggle(InuConfig.HIDE_CACHE_HINT, R.string.InuHideCacheHint)
            toggle(InuConfig.DISABLE_CONTACTS_PERMISSION_NAG, R.string.InuDisableContactsPermissionNag, R.string.InuDisableContactsPermissionNagInfo)
            toggle(InuConfig.DISABLE_LOCKSCREEN_PERMISSION_NAG, R.string.InuDisableLockscreenPermissionNag, R.string.InuDisableLockscreenPermissionNagInfo)
            custom(
                "clear-hints", R.string.InuClearHints,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuClearHints)) },
                click = { page, _ -> clearHints(page) },
            )
        }
    }

    private fun clearHints(page: SchemaPageActivity) {
        SharedConfig.dayNightWallpaperSwitchHint = 99
        SharedConfig.increaseTextSelectionHintShowed()
        SharedConfig.increaseDayNightWallpaperSiwtchHint()
        SharedConfig.increaseScheduledOrNoSoundHintShowed()
        SharedConfig.increaseScheduledHintShowed()
        SharedConfig.incrementCallEncryptionHintDisplayed(99)
        SharedConfig.forwardingOptionsHintHintShowed()
        SharedConfig.setStickersReorderingHintUsed(true)
        SharedConfig.removeTextSelectionHint()
        SharedConfig.replyingOptionsHintHintShowed()
        SharedConfig.removeScheduledOrNoSoundHint()
        SharedConfig.removeScheduledHint()
        SharedConfig.removeLockRecordAudioVideoHint()
        SharedConfig.setStoriesReactionsLongPressHintUsed(true)
        SharedConfig.setStoriesIntroShown(true)
        SharedConfig.updateMessageSeenHintCount(0)
        SharedConfig.updateEmojiInteractionsHintCount(0)
        SharedConfig.updateDayNightThemeSwitchHintCount(0)
        SharedConfig.updateStealthModeSendMessageConfirm(0)
        MessagesController.getGlobalMainSettings().edit {
            putInt("channelsuggesthint2", 99)
            putInt("hidecallshint", 99)
            putInt("savedsearchhint", 99)
            putInt("savedhint", 99)
            putInt("voicepausehint", 99)
            putInt("aihintshown", 99)
            putInt("voiceoncehint", 99)
            putInt("viewoncehint", 99)
            putInt("multistorieshint", 99)
            putInt("taptostoryhighlighthint", 99)
            putInt("searchpostsnew", 99)
            putInt("storydualhint", 99)
            putInt("storysvddualhint", 99)
            putInt("storyhint2", 99)
            putInt("proximityhint", 99)
            putInt("transcribeButtonPressed", 99)
            putInt("taptostorysoundhint", 99)
            putInt("showchattagsinfo", 0)
            putInt("speedhint", -15)
            putBoolean("monetizationadshint", true)
            putBoolean("groupEmojiPackHintShown", true)
            putBoolean("seekSpeedHintShowed", true)
            putBoolean("storyprvhint", true)
            putBoolean("gifhint", true)
            putBoolean("archivehint_l", true)
            putBoolean("reminderhint", true)
            putBoolean("bganimationhint", true)
            putBoolean("themehint", true)
            putBoolean("filterhint", true)
            putBoolean("bizbothint", true)
            putBoolean("privacyAlertShowed", true)
            putBoolean("archivehint", false)
            putBoolean("storyhint", false)
            putBoolean("trimvoicehint", false)
        }
        HintsController.Hint.ChannelGiftHint.doNotShowAgain()
        HintsController.Hint.AccountSwitchHint.doNotShowAgain()
        HintsController.Hint.RoundHintChannel2.doNotShowAgain()
        HintsController.Hint.ChannelSuggestHint.doNotShowAgain()
        HintsController.Hint.GroupEmojiPackHintShown.doNotShowAgain()
        HintsController.Hint.RoundHint2.doNotShowAgain()
        InuConfig.VOICE_HINT_SHOWN.value = true;
        BulletinFactory.of(page)
            .createSimpleBulletin(
                R.raw.chats_infotip,
                LocaleController.getString(R.string.InuClearHintsDone)
            )
            .show()

    }

    private val MENTION_SEPARATORS = listOf(", ", ". ", ": ", "")

    private fun mentionSeparatorLabel(value: String): String = when (value) {
        ", " -> LocaleController.getString(R.string.InuMentionSepComma)
        ". " -> LocaleController.getString(R.string.InuMentionSepPeriod)
        ": " -> LocaleController.getString(R.string.InuMentionSepColon)
        "" -> LocaleController.getString(R.string.InuMentionSepSpace)
        else -> value.trim()
    }

    private fun openBlockedExtraPicker(page: SchemaPageActivity) {
        val args = Bundle().apply {
            putBoolean("isNeverShare", true)
            putInt("chatAddType", 2)
            putBoolean("inu_allowChannels", true)
        }
        val fragment = GroupCreateActivity(args)
        fragment.select(ArrayList(BlockedMessagesHelper.getExtraHidden(page.currentAccount)), false, false)
        fragment.setDelegate { _, _, ids ->
            BlockedMessagesHelper.setExtraHidden(page.currentAccount, ids)
            page.refresh()
        }
        page.presentFragment(fragment)
    }

    private fun showDoubleTapSelector(page: SchemaPageActivity, anchor: View, context: DoubleTapContext) {
        val actions = DoubleTapAction.available(context)
        val config = when (context) {
            DoubleTapContext.INCOMING -> InuConfig.DOUBLE_TAP_ACTION_INCOMING
            DoubleTapContext.OUTGOING -> InuConfig.DOUBLE_TAP_ACTION_OUTGOING
            DoubleTapContext.CHANNEL -> InuConfig.DOUBLE_TAP_ACTION_CHANNEL
        }
        val inheritable = context == DoubleTapContext.CHANNEL
        val offset = if (inheritable) 1 else 0
        val labels = ArrayList<CharSequence>()
        if (inheritable) labels.add(LocaleController.getString(R.string.InuSameAsIncoming))
        actions.mapTo(labels) { it.label() }
        val selected = if (inheritable && config.value == DoubleTapActionHelper.INHERIT_INCOMING) {
            0
        } else {
            actions.indexOfFirst { it.value == config.value }.coerceAtLeast(0) + offset
        }
        RadioItemOptions.show(page, anchor, labels, selected) { which ->
            config.value = if (inheritable && which == 0) {
                DoubleTapActionHelper.INHERIT_INCOMING
            } else {
                actions.getOrNull(which - offset)?.value ?: return@show
            }
        }
    }

    private fun channelActionLabel(): CharSequence {
        val value = InuConfig.DOUBLE_TAP_ACTION_CHANNEL.value
        if (value == DoubleTapActionHelper.INHERIT_INCOMING) return LocaleController.getString(R.string.InuSameAsIncoming)
        return DoubleTapAction.fromValue(value, DoubleTapContext.CHANNEL).label()
    }

    private fun trackingSourceRow(page: SchemaPageActivity, key: Int): TextDetailSettingsCell {
        val cell = page.remember(key) {
            TextDetailSettingsCell(page.context!!).also { c ->
                c.setBackground(
                    Theme.createSelectorWithBackgroundDrawable(
                        Theme.getColor(Theme.key_windowBackgroundWhite),
                        Theme.getColor(Theme.key_listSelector),
                    )
                )
                c.setOnClickListener { showStripTrackingParamsOptions(page, key, it) }
                c.setOnLongClickListener { showStripTrackingParamsOptions(page, key, it); true }
                if (UrlCleanerHelper.lastUpdated == null) {
                    Utilities.globalQueue.postRunnable {
                        UrlCleanerHelper.preload()
                        if (UrlCleanerHelper.lastUpdated != null) AndroidUtilities.runOnUIThread { page.refresh() }
                    }
                }
            }
        }
        cell.setTextAndValue(
            LocaleController.getString(R.string.InuStripTrackingParamsSourceRow),
            LocaleController.formatString(R.string.InuStripTrackingParamsSource, UrlCleanerHelper.lastUpdated ?: "?"),
            false,
        )
        return cell
    }

    private fun showStripTrackingParamsOptions(page: SchemaPageActivity, key: Int, anchor: View) {
        val scrim = (anchor.parent as? View) ?: anchor
        val opts = ItemOptions.makeOptions(page, scrim)
            .setLongPressSelectionEnabled(false)
            .add(R.drawable.msg_download, LocaleController.getString(R.string.InuStripTrackingParamsUpdate)) {
                fetchLatestStripTrackingParams(page)
            }
        if (UrlCleanerHelper.isUsingOverride) {
            opts.add(R.drawable.msg_delete, LocaleController.getString(R.string.InuStripTrackingParamsRevert)) {
                UrlCleanerHelper.resetToBundled()
                Utilities.globalQueue.postRunnable {
                    UrlCleanerHelper.preload()
                    AndroidUtilities.runOnUIThread { page.refresh() }
                }
            }
        }
        opts.show()
    }

    private fun fetchLatestStripTrackingParams(page: SchemaPageActivity) {
        Utilities.globalQueue.postRunnable {
            val result = runCatching { UrlCleanerHelper.fetchLatest() }
            UrlCleanerHelper.preload()
            AndroidUtilities.runOnUIThread {
                page.refresh()
                val bulletin = BulletinFactory.of(page)
                result.fold(
                    onSuccess = { updated ->
                        val msg = if (updated) R.string.InuStripTrackingParamsUpdated else R.string.InuStripTrackingParamsAlreadyLatest
                        bulletin.createSimpleBulletin(R.raw.contact_check, LocaleController.getString(msg)).show()
                    },
                    onFailure = { err ->
                        bulletin.createSimpleBulletin(
                            R.raw.error,
                            LocaleController.getString(R.string.InuStripTrackingParamsUpdateFailed),
                            err.message ?: "",
                        ).show()
                    },
                )
            }
        }
    }

    private val RECENT_LIMITS = listOf(25, 100, 500, 0)

    private fun recentLimitLabel(limit: Int): String =
        if (limit <= 0) LocaleController.getString(R.string.InuRecentChatsLimitUnlimited) else limit.toString()

    private fun performanceClassLabel(value: Int): String = when (value) {
        SharedConfig.PERFORMANCE_CLASS_HIGH -> LocaleController.getString(R.string.InuPerformanceClassHigh)
        SharedConfig.PERFORMANCE_CLASS_AVERAGE -> LocaleController.getString(R.string.InuPerformanceClassAverage)
        else -> LocaleController.getString(R.string.InuPerformanceClassLow)
    }

    private fun textClassifierModeLabel(value: Int): String = when (value) {
        InuConfig.TextClassifierModeItem.NATIVE -> LocaleController.getString(R.string.InuTextClassifierModeNative)
        InuConfig.TextClassifierModeItem.OFF -> LocaleController.getString(R.string.InuTextClassifierModeOff)
        else -> LocaleController.getString(R.string.InuTextClassifierModeImproved)
    }

    private fun showPerformanceClassSelector(page: SchemaPageActivity) {
        val context = page.context ?: return
        val measuredClass = SharedConfig.measureDevicePerformanceClass()
        val values = intArrayOf(
            SharedConfig.PERFORMANCE_CLASS_HIGH,
            SharedConfig.PERFORMANCE_CLASS_AVERAGE,
            SharedConfig.PERFORMANCE_CLASS_LOW,
        )
        page.showDialog(
            RadioDialogBuilder(context, page.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuPerformanceClass))
                .setSubtitle(LocaleController.getString(R.string.InuPerformanceClassInfo))
                .setItems(
                    values.map {
                        RadioDialogBuilder.Item(
                            performanceClassLabel(it),
                            if (it == measuredClass) LocaleController.getString(R.string.InuPerformanceClassMeasured) else null,
                        )
                    },
                    values.indexOf(SharedConfig.getDevicePerformanceClass()),
                ) { _, which ->
                    val newClass = values[which]
                    SharedConfig.overrideDevicePerformanceClass(if (newClass == measuredClass) -1 else newClass)
                    page.refresh()
                }.create()
        )
    }

    private fun showTextClassifierModeSelector(page: SchemaPageActivity) {
        val context = page.context ?: return
        val values = intArrayOf(
            InuConfig.TextClassifierModeItem.NATIVE,
            InuConfig.TextClassifierModeItem.IMPROVED,
            InuConfig.TextClassifierModeItem.OFF,
        )
        val items = listOf(
            RadioDialogBuilder.Item(LocaleController.getString(R.string.InuTextClassifierModeNative)),
            RadioDialogBuilder.Item(
                LocaleController.getString(R.string.InuTextClassifierModeImproved),
                LocaleController.getString(R.string.InuTextClassifierModeImprovedInfo),
            ),
            RadioDialogBuilder.Item(
                LocaleController.getString(R.string.InuTextClassifierModeOff),
                LocaleController.getString(R.string.InuTextClassifierModeOffInfo),
            ),
        )
        page.showDialog(
            RadioDialogBuilder(context, page.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuTextClassifierMode))
                .setSubtitle(LocaleController.getString(R.string.InuTextClassifierModeInfo))
                .setItems(items, values.indexOf(InuConfig.TEXT_CLASSIFIER_MODE.value).coerceAtLeast(0)) { _, which ->
                    val newValue = values[which]
                    if (InuConfig.TEXT_CLASSIFIER_MODE.value == newValue) return@setItems
                    InuConfig.TEXT_CLASSIFIER_MODE.value = newValue
                    page.refresh()
                    page.showRestart()
                }.create()
        )
    }
}
