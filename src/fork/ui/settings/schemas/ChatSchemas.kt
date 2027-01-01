package desu.inugram.ui.settings.schemas

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.chat.BlockedMessagesHelper
import desu.inugram.helpers.chat.DoubleTapAction
import desu.inugram.helpers.chat.DoubleTapContext
import desu.inugram.helpers.chat.SideButtonAction
import desu.inugram.helpers.chat.WebPreviewHelper
import desu.inugram.helpers.maps.MapsHelper
import desu.inugram.ui.settings.*
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.utils.twidget.WidgetMedia

internal object ChatSchemas {
    val CHATS = schema("chats-messages", R.string.InuRootChats, R.drawable.entiny_message_menu) {
        section {
            link(R.string.InuMessageDesign, R.drawable.entiny_message_design, slug = "message-design-open") { MessageDesignSettingsActivity() }
            link(R.string.InuMessageInput, R.drawable.entiny_message_input, slug = "chat-input-open") { SchemaPageActivity(CHAT_INPUT) }
            link(R.string.InuChatGestures, R.drawable.entiny_chat_gestures, slug = "chat-gestures-open") { SchemaPageActivity(CHAT_GESTURES) }
            link(R.string.InuForwardAndReplies, R.drawable.entiny_forward, slug = "chat-forwarding-open") { SchemaPageActivity(CHAT_FORWARDING) }
            link(R.string.InuChatReactionsStickers, R.drawable.entiny_smile, slug = "chat-reactions-stickers-open") { SchemaPageActivity(CHAT_REACTIONS_STICKERS) }
            link(R.string.InuChatLinksSearch, R.drawable.entiny_link, slug = "chat-links-search-open") { SchemaPageActivity(CHAT_LINKS_SEARCH) }
            link(R.string.InuConfirmationsSection, R.drawable.entiny_circle_check, slug = "confirmations-open") { SchemaPageActivity(CHAT_CONFIRMATIONS) }
            link(R.string.InuChatFilters, R.drawable.entiny_regex_filter, slug = "chat-filters-open") { SchemaPageActivity(CHAT_FILTERS) }
        }
    }

    val CHAT_INPUT = schema("chat-input", R.string.InuMessageInput, R.drawable.entiny_message_input, R.string.InuRootChats) {
        preview(view = ScreenSettingsHelpers::inputBarPreview)
        tab(R.string.InuCategoryAppearance) {
            section(footerRes = R.string.InuActionButtonStyleInfo) {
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
                button(
                    "action-button-style", R.string.InuActionButtonStyle,
                    value = { ScreenSettingsHelpers.actionButtonStyleLabel() },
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
        }
        tab(R.string.InuSettingsTabBehavior) {
            section(R.string.InuTranslateSectionSending) {
                splitCheck("formatting-popup", R.string.InuFormattingPopup, R.string.InuFormattingPopupInfo, InuConfig.FORMATTING_POPUP) {
                    FormattingPopupActivity()
                }
                slider(InuConfig.CHAT_INPUT_MAX_LINES, R.string.InuChatInputMaxLines, 5f, 15f)
                toggle(InuConfig.PASTE_PHOTO_IN_EDIT, R.string.InuPastePhotoInEdit)
                toggle(InuConfig.CALCULATOR, R.string.InuCalculator, R.string.InuCalculatorInfo)
                toggle(InuConfig.MATH_FORMULAS, R.string.InuMathFormulas)
            }
            section(R.string.InuSettingsSectionKeyboard) {
                toggle(InuConfig.HIDE_KEYBOARD_ON_SCROLL, R.string.InuHideKeyboardOnScroll)
                toggle(InuConfig.KEEP_KEYBOARD_WHILE_TYPING, R.string.InuKeepKeyboardWhileTyping, R.string.InuKeepKeyboardWhileTypingInfo)
            }
            section(R.string.InuSettingsSectionSending) {
                toggle(InuConfig.MARKDOWN_LINKS, R.string.InuMarkdownLinks, R.string.InuMarkdownLinksInfo)
                toggle(InuConfig.MULTI_ACCOUNT_SEND_AS, R.string.InuAccountSendAs, R.string.InuAccountSendAsInfo, onChange = { page, _ -> page.refresh() })
                toggle(InuConfig.RESTORE_SENDER, R.string.InuRestoreSender, R.string.InuRestoreSenderInfo, visible = { InuConfig.MULTI_ACCOUNT_SEND_AS.value })
                toggle(InuConfig.MERGE_MESSAGES, R.string.InuMergeMessages, R.string.InuMergeMessagesInfo)
            }
        }
        tab(R.string.InuSettingsTabHide) {
            section(R.string.InuAnnoyancesChats) {
                boolGroup(
                    "hide-bottom-bar", R.string.InuHideBottomBar,
                    R.string.InuHideBottomBarJoined to InuConfig.HIDE_BOTTOM_BAR_JOINED,
                    R.string.InuHideBottomBarNonJoinedGroups to InuConfig.HIDE_BOTTOM_BAR_NON_JOINED_GROUPS,
                    R.string.InuHideBottomBarReplies to InuConfig.HIDE_BOTTOM_BAR_REPLIES,
                    R.string.InuHideBottomBarPinned to InuConfig.HIDE_BOTTOM_BAR_PINNED,
                )
                toggle(InuConfig.HIDE_BOTTOM_BAR_NON_JOINED, R.string.InuHideJoinBar, R.string.InuHideJoinBarInfo)
                toggle(InuConfig.CLASSIC_CHANNEL_BUTTON, R.string.InuClassicChannelButton, R.string.InuClassicChannelButtonInfo)
                toggle(InuConfig.CHANNEL_BOTTOM_DISCUSS, R.string.InuChannelBottomDiscuss, R.string.InuChannelBottomDiscussInfo)
                toggle(InuConfig.HIDE_SEND_AS_PICKER, R.string.InuHideSendAsPicker, R.string.InuHideSendAsPickerInfo)
                toggle(InuConfig.HIDE_HASHTAG_SUGGESTIONS, R.string.InuHideHashtagSuggestions)
                toggle(InuConfig.HIDE_RICH_EDITOR_BUTTON, R.string.InuHideRichEditorButton)
            }
            section(R.string.FilterBots) {
                toggle(InuConfig.DISABLE_BOT_DRAFT_TOP, R.string.InuDisableBotDraftTop)
                boolGroup(
                    "hide-bot-slash", R.string.InuHideBotSlash,
                    R.string.InuHideBotSlashGroups to InuConfig.HIDE_BOT_SLASH_GROUPS,
                    R.string.InuHideBotSlashBots to InuConfig.HIDE_BOT_SLASH_BOTS,
                )
                toggle(InuConfig.HIDE_BOT_WEBVIEW_INPUT, R.string.InuHideBotWebViewInput)
            }
        }
    }

    val CHAT_GESTURES = schema("chat-gestures", R.string.InuChatGestures, R.drawable.entiny_chat_gestures, R.string.InuRootChats) {
        section(R.string.InuMenus) {
            toggle(InuConfig.IOS_MESSAGE_MENU, R.string.InuIosMessageMenu, onChange = { page, _ -> page.refresh() })
            choice(
                InuConfig.IOS_MESSAGE_MENU_TRIGGER, R.string.InuMessageMenuTrigger,
                listOf(R.string.InuMessageMenuTriggerTap, R.string.InuMessageMenuTriggerLongPress, R.string.InuMessageMenuTriggerBoth),
                visible = { InuConfig.IOS_MESSAGE_MENU.value },
            )
            toggle(
                InuConfig.IOS_MESSAGE_MENU_SWIPE, R.string.InuMessageMenuSwipe, R.string.InuMessageMenuSwipeInfo,
                visible = { InuConfig.IOS_MESSAGE_MENU.value },
            )
            splitCheck("selection-process-text", R.string.InuSelectionProcessText, R.string.InuSelectionProcessTextInfo, InuConfig.SELECTION_PROCESS_TEXT) {
                ProcessTextActivity()
            }
        }
        section(R.string.InuDoubleTapActions, R.string.InuDoubleTapInfo) {
            button(
                "double-tap-incoming", R.string.InuIncomingMessages,
                value = { DoubleTapAction.fromValue(InuConfig.DOUBLE_TAP_ACTION_INCOMING.value, DoubleTapContext.INCOMING).label() },
                click = { page, view -> SchemasActions.showDoubleTapSelector(page, view, DoubleTapContext.INCOMING) },
            )
            button(
                "double-tap-outgoing", R.string.InuOutgoingMessages,
                value = { DoubleTapAction.fromValue(InuConfig.DOUBLE_TAP_ACTION_OUTGOING.value, DoubleTapContext.OUTGOING).label() },
                click = { page, view -> SchemasActions.showDoubleTapSelector(page, view, DoubleTapContext.OUTGOING) },
            )
            button(
                "double-tap-channel", R.string.InuChannelMessages,
                value = { SchemasActions.channelActionLabel() },
                click = { page, view -> SchemasActions.showDoubleTapSelector(page, view, DoubleTapContext.CHANNEL) },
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
            toggle(InuConfig.CHAT_KEEP_POSITION_ON_REPLY, R.string.InuChatKeepPositionOnReply, R.string.InuChatKeepPositionOnReplyInfo)
            toggle(InuConfig.PINNED_JUMP_RETURN, R.string.InuPinnedJumpReturn, R.string.InuPinnedJumpReturnInfo)
            toggle(InuConfig.CHAT_TWO_FINGER_SELECT, R.string.InuChatTwoFingerSelect, R.string.InuChatTwoFingerSelectInfo)
            toggle(InuConfig.SHORTER_SWIPE_GESTURES, R.string.InuShorterSwipeGestures, R.string.InuShorterSwipeGesturesInfo)
            toggle(InuConfig.KEEP_CHATS_IN_STACK, R.string.InuKeepChatsInStack, R.string.InuKeepChatsInStackInfo)
        }
        section(R.string.InuChatActions) {
            boolGroup(
                "delete-for-both", R.string.InuDeleteForBoth,
                R.string.InuDeleteForBothMessages to InuConfig.DELETE_FOR_BOTH_MESSAGES,
                R.string.InuDeleteForBothDms to InuConfig.DELETE_FOR_BOTH_DMS,
                R.string.InuDeleteForBothGroups to InuConfig.DELETE_FOR_BOTH_GROUPS,
            )
            toggle(InuConfig.BURN_MESSAGE, R.string.InuBurnMessage, R.string.InuBurnMessageInfo)
            toggle(InuConfig.KEEP_FOR_ME, R.string.InuKeepForMe)
            toggle(InuConfig.CHAT_EXPORT, R.string.InuChatExport, R.string.InuChatExportInfo, experimental = true)
            toggle(InuConfig.SPLIT_CONVERSATION, R.string.InuSplitConversation)
            toggle(InuConfig.MESSAGE_SHOT, R.string.InuMessageShot, R.string.InuMessageShotInfo)
            toggle(InuConfig.POLL_PREVIEW, R.string.InuPollPreview)
        }
    }

    val CHAT_FORWARDING = schema("chat-forwarding", R.string.InuForwardAndReplies, R.drawable.entiny_forward, R.string.InuRootChats) {
        section(R.string.Forward) {
            link(R.string.InuForwardPro, R.drawable.entiny_forward_pro, slug = "forward-pro-open") { SchemaPageActivity(FORWARD_PRO) }
            toggle(InuConfig.FORWARD_COMMENT_AFTER, R.string.InuForwardCommentAfter, R.string.InuForwardCommentAfterInfo)
            toggle(
                InuConfig.SELECTION_TOP_NO_QUOTE.setting, R.string.InuSelectionTopNoQuote, R.string.InuSelectionTopNoQuoteInfo,
                visible = { InuConfig.SELECTION_TOP_NO_QUOTE.available },
            )
            toggle(
                InuConfig.SELECTION_BOTTOM_NO_QUOTE.setting, R.string.InuSelectionBottomNoQuote, R.string.InuSelectionBottomNoQuoteInfo,
                visible = { InuConfig.SELECTION_BOTTOM_NO_QUOTE.available },
            )
        }
        section(R.string.Reply) {
            toggle(InuConfig.CHAT_REMEMBER_ALL_REPLIES, R.string.InuChatRememberAllReplies)
            toggle(InuConfig.REPLY_SWIPE_BOTH_WAYS, R.string.InuReplySwipeBothWays, R.string.InuReplySwipeBothWaysInfo)
        }
        section(R.string.InuSideButtonAction, R.string.InuSideButtonActionInfo) {
            button(
                "side-button-action", R.string.InuSideButtonAction,
                value = { SideButtonAction.fromValue(InuConfig.SIDE_BUTTON_ACTION.value).label() },
                click = SchemasActions::showSideButtonActionSelector,
            )
        }
    }

    val CHAT_REACTIONS_STICKERS = schema("chat-reactions-stickers", R.string.InuChatReactionsStickers, R.drawable.entiny_smile, R.string.InuRootChats) {
        section(R.string.InuStickers) {
            toggle(InuConfig.SHOW_ALL_RECENT_STICKERS, R.string.InuShowAllRecentStickers)
            toggle(InuConfig.SUGGEST_CUSTOM_EMOJI_AFTER, R.string.InuSuggestCustomEmojiAfter, R.string.InuSuggestCustomEmojiAfterInfo)
            toggle(InuConfig.SORT_ALBUMS_BY_SIZE, R.string.InuSortAlbumsBySize, R.string.InuSortAlbumsBySizeInfo)
            toggle(InuConfig.DISABLE_INTRO_STICKER, R.string.InuDisableIntroSticker, R.string.InuDisableIntroStickerInfo)
            toggle(
                InuConfig.USE_SYSTEM_EMOJI, R.string.InuUseSystemEmoji, R.string.InuUseSystemEmojiInfo,
                onChange = { _, value ->
                    SharedConfig.useSystemEmoji = value
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.emojiLoaded)
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
                },
            )
        }
        section(R.string.InuReactions) {
            link(R.string.InuPinnedReactions, R.drawable.entiny_pinned_reaction, slug = "pinned-reactions") { PinnedReactionsActivity() }
            slider(InuConfig.REACTIONS_IN_ROW, R.string.InuReactionsInRow, 6f, InuConfig.REACTIONS_IN_ROW.maxFit().toFloat(), step = 1f)
            toggle(InuConfig.REACTION_BAR_BELOW, R.string.InuReactionBarBelow, R.string.InuReactionBarBelowInfo, experimental = true)
            toggle(InuConfig.INSTANT_MARK_REACTIONS_READ, R.string.InuInstantMarkReactionsRead)
        }
        section(R.string.InuSettingsTabHide) {
            toggle(InuConfig.HIDE_TRENDING_STICKERS, R.string.InuHideTrendingStickers)
            toggle(InuConfig.HIDE_GROUP_STICKER_PACK, R.string.InuHideGroupStickerPack)
            toggle(InuConfig.HIDE_REACTIONS_DISPLAY, R.string.InuHideReactionsDisplay, R.string.InuHideReactionsDisplayInfo)
            toggle(InuConfig.HIDE_REACTIONS_SET, R.string.InuHideReactionsSet, R.string.InuHideReactionsSetInfo)
            toggle(InuConfig.HIDE_REACTIONS_BADGES, R.string.InuHideReactionsBadges, R.string.InuHideReactionsBadgesInfo)
            toggle(InuConfig.HIDE_REACTIONS_ENTRY, R.string.InuHideReactionEntry, R.string.InuHideReactionEntryInfo)
        }
    }

    val CHAT_LINKS_SEARCH = schema("chat-links-search", R.string.InuChatLinksSearch, R.drawable.entiny_link, R.string.InuRootChats) {
        section(R.string.InuLinksAndBrowser) {
            toggle(InuConfig.AUTO_INSTANT_VIEW, R.string.InuAutoInstantView)
            toggle(InuConfig.DISABLE_BROWSER_SWIPE_COLLAPSE, R.string.InuDisableBrowserSwipeCollapse)
            link(
                R.string.InuWebPreviewReplacements, R.drawable.entiny_web_preview_replace,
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
            toggle(InuConfig.PREVIEW_PRIVATE_CHANNELS, R.string.InuPreviewPrivateChannels, R.string.InuPreviewPrivateChannelsInfo)
            toggle(
                InuConfig.DONT_AUTOPLAY_WIDGETS, R.string.InuDontAutoplayWidgets, R.string.InuDontAutoplayWidgetsInfo,
                onChange = { _, new -> if (new) WidgetMedia.inu_onAutoplayDisabled() },
            )
        }
        section(R.string.InuMentionsAndSearch) {
            button(
                "mention-separator", R.string.InuMentionSeparator,
                value = { SchemasActions.mentionSeparatorLabel(InuConfig.MENTION_SEPARATOR.value) },
                click = SchemasActions::showMentionSeparatorSelector,
            )
            toggle(
                InuConfig.MENTION_SEPARATOR_FOR_BOTS, R.string.InuMentionSeparatorBots, R.string.InuMentionSeparatorBotsInfo,
                visible = { InuConfig.MENTION_SEPARATOR.value.isNotEmpty() },
            )
            toggle(InuConfig.ADVANCED_GLOBAL_SEARCH, R.string.InuAdvancedGlobalSearch, R.string.InuAdvancedGlobalSearchInfo)
            toggle(InuConfig.SEARCH_FROM_GLOBAL, R.string.InuSearchFromGlobal, R.string.InuSearchFromGlobalInfo)
            toggle(InuConfig.SEARCH_SERVER_FILTERS, R.string.InuSearchServerFilters)
            toggle(InuConfig.SEARCH_JOINED_CHANNELS, R.string.InuSearchJoinedChannels)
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
            toggle(
                InuConfig.ZALGO_FILTER, R.string.InuZalgoFilter, R.string.InuZalgoFilterInfo,
                onChange = { _, _ -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface) },
            )
        }
        section(R.string.InuShadowBanSection) {
            toggle(
                InuConfig.SHADOW_BAN, R.string.InuShadowBan, R.string.InuShadowBanInfo,
                onChange = { page, _ ->
                    BlockedMessagesHelper.notifyChanged(page.currentAccount)
                    page.refresh()
                },
            )
            button(
                "shadow-ban-list", R.string.InuShadowBanList, R.drawable.entiny_user_x,
                visible = { BlockedMessagesHelper.isShadowBanEnabled() || BlockedMessagesHelper.isEnabled() },
                value = { page ->
                    LocaleController.formatString(R.string.InuBlockedMessagesExtraCount, BlockedMessagesHelper.getExtraHidden(page.currentAccount).size)
                },
                click = { page, _ -> page.presentFragment(HiddenSendersSettingsActivity()) },
            )
        }
        section(R.string.InuBlockedMessagesSection) {
            choice(
                InuConfig.BLOCKED_MESSAGES_MODE, R.string.InuBlockedMessagesMode,
                listOf(R.string.InuBlockedMessagesModeOff, R.string.InuBlockedMessagesModeSpoiler, R.string.InuBlockedMessagesModeHide),
                onChange = { page -> page.refresh() },
            )
            toggle(
                InuConfig.BLOCKED_MESSAGES_HIDE_REPLIES, R.string.InuBlockedMessagesHideReplies, R.string.InuBlockedMessagesHideRepliesInfo,
                visible = { BlockedMessagesHelper.isEnabled() || BlockedMessagesHelper.isShadowBanEnabled() },
                onChange = { page, _ -> BlockedMessagesHelper.notifyChanged(page.currentAccount) },
            )
        }
    }

    val CHAT_CONFIRMATIONS = schema("confirmations", R.string.InuConfirmationsSection, R.drawable.entiny_circle_check, R.string.InuRootChats) {
        section(R.string.InuSettingsSectionSending) {
            toggle(InuConfig.CONFIRM_BOT_COMMANDS, R.string.InuConfirmBotCommands)
            boolGroup(
                "confirm-before-sending", R.string.InuConfirmBeforeSending,
                R.string.InuConfirmSendVoice to InuConfig.CONFIRM_SEND_VOICE,
                R.string.InuConfirmSendSticker to InuConfig.CONFIRM_SEND_STICKER,
                R.string.InuConfirmSendGif to InuConfig.CONFIRM_SEND_GIF,
                infoRes = R.string.InuConfirmSendVoiceInfo,
                expanded = true,
            )
        }
        section(R.string.InuReactions) {
            toggle(InuConfig.CONFIRM_REACTION_NON_MEMBER, R.string.InuConfirmReactionNonMember, R.string.InuConfirmReactionNonMemberInfo)
        }
        section(R.string.InuLinksAndBrowser) {
            toggle(InuConfig.CONFIRM_INTERNAL_LINKS, R.string.InuConfirmInternalLinks, R.string.InuConfirmInternalLinksInfo)
            toggle(InuConfig.SKIP_LINK_CONFIRM, R.string.InuSkipLinkConfirm, R.string.InuSkipLinkConfirmInfo)
        }
        section(R.string.InuCallsSection) {
            toggle(InuConfig.CALL_CONFIRMATION, R.string.InuCallConfirmation)
            toggle(InuConfig.ASK_VOICE_CHAT_IDENTITY, R.string.InuAskVoiceChatIdentity)
        }
    }

    val FORWARD_PRO = schema("forward-pro", R.string.InuForwardPro, R.drawable.entiny_forward_pro) {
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
            link(R.string.InuForwardProOrder, R.drawable.entiny_forward_order, slug = "forward-pro-order-open", chevron = true) { ForwardProOrderActivity() }
            toggle(InuConfig.FORWARD_PRO_DESTINATIONS, R.string.InuForwardDestEnabled)
            toggle(InuConfig.FORWARD_PRO_SENDER, R.string.InuForwardProSender)
            toggle(InuConfig.FORWARD_PRO_CAPTION, R.string.InuForwardProCaption)
            toggle(InuConfig.FORWARD_PRO_EDIT, R.string.InuForwardProEdit)
            slider(InuConfig.FORWARD_PRO_EDITOR_MAX_LINES, R.string.InuForwardProEditorMaxLines, 3f, 24f, step = 1f)
            toggle(InuConfig.FORWARD_PRO_REPLACE, R.string.InuBulkReplace)
            toggle(InuConfig.FORWARD_PRO_LINKS, R.string.InuForwardProLinks)
            toggle(InuConfig.FORWARD_PRO_NO_PREVIEW, R.string.InuForwardProNoPreview)
            toggle(InuConfig.FORWARD_PRO_ALBUM, R.string.InuForwardProAlbum)
            toggle(InuConfig.FORWARD_PRO_SILENT, R.string.InuForwardProSilent)
            toggle(InuConfig.FORWARD_PRO_COMMENT_ORDER, R.string.InuForwardProCommentOrder)
            toggle(InuConfig.FORWARD_PRO_COMMENT_FORMAT, R.string.InuForwardProCommentFormat)
        }
        section {
            toggle(InuConfig.FORWARD_PRO_HAPTICS, R.string.InuForwardProHaptics)
            toggle(InuConfig.FORWARD_PRO_NOTICE, R.string.InuForwardProNotice)
        }
    }
}
