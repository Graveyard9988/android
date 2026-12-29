package desu.inugram.ui.settings.schemas

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.ShortcutHelper
import desu.inugram.helpers.icons.IconPackHelper
import desu.inugram.helpers.profile.LocalNameHelper
import desu.inugram.ui.settings.*
import desu.inugram.ui.settings.SchemaPageActivity
import desu.inugram.ui.settings.fonts.FontsSettingsActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.ui.Components.UItem

internal object AppearanceSchemas {
    private val AVATAR_PREVIEW_KEY = InuUtils.generateId()

    private fun avatarPreview(page: SchemaPageActivity): View =
        page.remember(AVATAR_PREVIEW_KEY) { AvatarCornerPreviewCell(page.context!!) }.also { it.updatePreview() }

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
            toggle(InuConfig.LOCAL_PROFILE_PHOTOS, R.string.InuLocalProfilePhotos, R.string.InuLocalProfilePhotosInfo) { page, _ -> page.rebuildAll() }
            toggle(InuConfig.PROFILE_PHOTO_GRADIENT_FADE, R.string.InuProfilePhotoGradientFade)
            toggle(InuConfig.REDUCE_PROFILE_MOTION, R.string.InuReduceProfileMotion)
            toggle(InuConfig.DISABLE_PROFILE_SCROLL_SNAP, R.string.InuDisableProfileScrollSnap)
            toggle(InuConfig.PROFILE_PREFER_MEDIA_TAB, R.string.InuProfilePreferMediaTab)
        }
        section(R.string.InuUserProfile) {
            choice(
                InuConfig.PROFILE_ID_MODE, R.string.InuProfileIdMode,
                listOf(R.string.InuProfileIdModeOff, R.string.InuProfileIdModeTelegram, R.string.InuProfileIdModeBotApi),
            )
            toggle(InuConfig.SHOW_PROFILE_REG_DATE, R.string.InuShowProfileRegDate)
            toggle(InuConfig.PROFILE_RESTRICTIONS, R.string.InuShowProfileRestrictions, R.string.InuShowProfileRestrictionsInfo)
            toggle(InuConfig.COPY_USERNAME_AS_HANDLE, R.string.InuCopyUsernameAsHandle, R.string.InuCopyUsernameAsHandleInfo)
            toggle(InuConfig.PHONE_COUNTRY, R.string.InuPhoneCountry)
            toggle(InuConfig.MEMBER_MESSAGES_MENU, R.string.InuMemberMessagesMenu)
            toggle(InuConfig.OPEN_BY_USER_ID, R.string.InuOpenByUserId, R.string.InuOpenByUserIdInfo)
            link(
                R.string.InuLocalNames, R.drawable.entiny_local_name,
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
        }
        section(R.string.InuAccountsSection) {
            toggle(InuConfig.SETTINGS_SHOW_ACCOUNTS, R.string.InuSettingsShowAccounts)
            toggle(
                InuConfig.ACCOUNT_SWITCH_SHORTCUT, R.string.InuAccountSwitchShortcut, R.string.InuAccountSwitchShortcutInfo,
                visible = { UserConfig.getActivatedAccountsCount() > 1 },
                onChange = { page, _ -> page.parentActivity?.let { ShortcutHelper.sync(it) } },
            )
        }
    }

    val STYLE = schema("style", R.string.InuStylePage, R.drawable.entiny_style_palette, R.string.InuRootInterface) {
        tab(R.string.InuCategoryAppearance, preview = ::avatarPreview) {
            section {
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
        }
        tab(R.string.InuDesignStyle) {
            section(R.string.InuDesignStyle) {
                link(R.string.InuMaterial3, R.drawable.entiny_material_three, value = { LocaleController.getString(R.string.InuMaterial3SettingsInfo) }, slug = "material3-open", chevron = true) { Material3SettingsActivity() }
                boolGroup(
                    "ios-ui", R.string.InuIosUI,
                    R.string.InuChatList to InuConfig.IOS_CHAT_LIST,
                    R.string.InuChatHeaderSettings to InuConfig.IOS_CHAT_HEADER,
                    R.string.InuMessageInput to InuConfig.IOS_INPUT_APPEARANCE,
                    R.string.InuIosButtonPlacement to InuConfig.IOS_INPUT_BUTTON_PLACEMENT,
                    R.string.InuIosMessageMenu to InuConfig.IOS_MESSAGE_MENU,
                    R.string.InuBottomTabs to InuConfig.IOS_BOTTOM_NAVIGATION_BAR,
                    R.string.InuIosLiquidPress to InuConfig.IOS_LIQUID_PRESS,
                    infoRes = R.string.InuIosUIHint,
                    onChange = { page, changed ->
                        if (InuConfig.IOS_CHAT_HEADER in changed && InuConfig.IOS_CHAT_HEADER.value) InuConfig.CENTER_TITLE_CHATS.value = true
                        if (InuConfig.IOS_INPUT_APPEARANCE in changed) {
                            if (InuConfig.IOS_INPUT_APPEARANCE.value) InuConfig.NON_ISLAND_CHAT_ELEMENTS.value = false
                            InuHooks.syncChatInputRowHeight()
                        }
                        if (InuConfig.IOS_BOTTOM_NAVIGATION_BAR in changed && InuConfig.IOS_BOTTOM_NAVIGATION_BAR.value) {
                            InuConfig.M3_BOTTOM_TABS.value = false
                            InuConfig.BOTTOM_TABS_V2.value = false
                        }
                        page.rebuildAll()
                        if (InuConfig.IOS_BOTTOM_NAVIGATION_BAR in changed) page.showRestartBulletin()
                    },
                )
                boolGroup(
                    "non-island-ui", R.string.InuNonIslandUI,
                    R.string.InuNonIslandFoldersBar to InuConfig.NON_ISLAND_FOLDERS_BAR,
                    R.string.InuNonIslandSharedMediaTabs to InuConfig.NON_ISLAND_SHARED_MEDIA_TABS,
                    R.string.InuNonIslandGlobalSearch to InuConfig.NON_ISLAND_GLOBAL_SEARCH,
                    R.string.InuNonIslandChatElements to InuConfig.NON_ISLAND_CHAT_ELEMENTS,
                    R.string.InuNonIslandHeaders to InuConfig.NON_ISLAND_HEADERS,
                    R.string.InuNonIslandPhotoViewer to InuConfig.NON_ISLAND_PHOTO_VIEWER,
                    R.string.InuHideFadeView to InuConfig.HIDE_FADE_VIEW,
                    infoRes = R.string.InuNonIslandHint,
                    onChange = { page, changed ->
                        if (InuConfig.NON_ISLAND_HEADERS in changed) page.rebuildAll()
                        if (InuConfig.NON_ISLAND_PHOTO_VIEWER in changed && org.telegram.ui.PhotoViewer.hasInstance()) org.telegram.ui.PhotoViewer.getInstance().destroyPhotoViewer()
                        else if (InuConfig.NON_ISLAND_FOLDERS_BAR in changed || InuConfig.NON_ISLAND_GLOBAL_SEARCH in changed || InuConfig.HIDE_FADE_VIEW in changed) page.rebuildSoft()
                        if (InuConfig.NON_ISLAND_CHAT_ELEMENTS in changed) {
                            if (InuConfig.NON_ISLAND_CHAT_ELEMENTS.value) InuConfig.IOS_INPUT_APPEARANCE.value = false
                            InuHooks.syncChatInputRowHeight()
                        }
                    },
                )
                boolGroup(
                    "snowflakes", R.string.InuSnowflakes,
                    R.string.InuChatSnowflakes to InuConfig.CHAT_SNOWFLAKES,
                    R.string.InuActionBarSnowflakes to InuConfig.ACTION_BAR_SNOWFLAKES,
                    onChange = { page, _ -> page.showRestartBulletin() },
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
        tab(R.string.InuLiquidGlass, preview = ScreenSettingsHelpers::glassPreview) {
            section(R.string.InuLiquidGlass) {
                button(
                    "disable-glass-glare", R.string.InuGlassGlare,
                    value = { ScreenSettingsHelpers.glassGlareLabel() },
                    click = { page, _ -> ScreenSettingsHelpers.showGlassGlare(page) },
                )
                custom("liquid-glass-angle", R.string.InuLiquidGlassAngle, build = { page, id -> ScreenSettingsHelpers.glassSliderItem(page, id, R.string.InuLiquidGlassAngle, InuConfig.LIQUID_GLASS_ANGLE, 0..360, "°") })
                custom("liquid-glass-intensity", R.string.InuLiquidGlassIntensity, build = { page, id -> ScreenSettingsHelpers.glassSliderItem(page, id, R.string.InuLiquidGlassIntensity, InuConfig.LIQUID_GLASS_INTENSITY, 0..150) })
                custom("liquid-glass-tint", R.string.InuLiquidGlassTint, build = { page, id -> ScreenSettingsHelpers.glassSliderItem(page, id, R.string.InuLiquidGlassTint, InuConfig.LIQUID_GLASS_TINT, 0..100) })
                custom("liquid-glass-blur", R.string.InuLiquidGlassBlur, build = { page, id -> ScreenSettingsHelpers.glassSliderItem(page, id, R.string.InuLiquidGlassBlur, InuConfig.LIQUID_GLASS_BLUR, 10..200) })
                button(
                    "liquid-glass-reset", R.string.InuLiquidGlassReset,
                    click = { page, _ -> ScreenSettingsHelpers.resetGlass(page) },
                )
            }
        }
    }

    val CLEANUP = schema("cleanup", R.string.InuCleanup, R.drawable.entiny_hide_clutter, R.string.InuRootInterface) {
        section(R.string.InuMenus) {
            link(R.string.InuMenuItemsVisibility, R.drawable.entiny_options_menu, slug = "menu-items-visibility") { MenuItemVisibilityActivity() }
        }
        section {
            boolGroup(
                "hide-profile", R.string.InuAnnoyancesProfile,
                R.string.InuHideStarsRating to InuConfig.HIDE_STARS_RATING,
                R.string.InuHideVerificationBadge to InuConfig.HIDE_VERIFICATION_BADGE,
                R.string.InuHideProfileColorfulBackground to InuConfig.HIDE_PROFILE_COLORFUL_BACKGROUND,
                R.string.InuHideGiftsAroundAvatar to InuConfig.HIDE_GIFTS_AROUND_AVATAR,
                R.string.InuHideProfileIcons to InuConfig.HIDE_PROFILE_ICONS,
                R.string.InuHideProfileLiveActionsButton to InuConfig.HIDE_PROFILE_LIVE_ACTIONS_BUTTON,
                R.string.InuHideProfileBalance to InuConfig.HIDE_PROFILE_BALANCE,
            )
            boolGroup(
                "hide-stories", R.string.InuAnnoyancesStories,
                R.string.InuHideStories to InuConfig.HIDE_STORIES,
                R.string.InuHideStoryAvatars to InuConfig.HIDE_STORY_AVATARS,
                R.string.InuDisableOverscrollStory to InuConfig.DISABLE_OVERSCROLL_STORY,
                R.string.InuHideRepostToStory to InuConfig.HIDE_REPOST_TO_STORY,
                R.string.InuHideProfileStoryButton to InuConfig.HIDE_PROFILE_STORY_BUTTON,
                R.string.InuHideProfileStoriesTab to InuConfig.HIDE_PROFILE_STORIES_TAB,
                onChange = { page, _ -> page.notifyAllAccounts(NotificationCenter.storiesUpdated) },
            )
            boolGroup(
                "hide-gifts", R.string.InuAnnoyancesGifts,
                R.string.InuHideProfileGiftsTab to InuConfig.HIDE_PROFILE_GIFTS_TAB,
                R.string.InuHideProfileGiftButton to InuConfig.HIDE_PROFILE_GIFT_BUTTON,
                R.string.InuHideGiftButtonInput to InuConfig.HIDE_GIFT_BUTTON_INPUT,
                R.string.InuHideGiftCardsInChat to InuConfig.HIDE_GIFT_CARDS_IN_CHAT,
                R.string.InuHideGiftAuctionsHint to InuConfig.HIDE_GIFT_AUCTIONS_HINT,
                R.string.InuHideGiveaways to InuConfig.HIDE_GIVEAWAYS,
                onChange = { page, changed ->
                    if (InuConfig.HIDE_GIFT_CARDS_IN_CHAT in changed || InuConfig.HIDE_GIVEAWAYS in changed) page.showRestart()
                },
            )
            toggle(InuConfig.SHOW_PROFILE_GIFT_BUTTON, R.string.InuShowProfileGiftButton)
            boolGroup(
                "hide-premium", R.string.InuAnnoyancesPremium,
                R.string.InuHidePremiumBadge to InuConfig.HIDE_PREMIUM_BADGE,
                R.string.InuHideCollectibleStatus to InuConfig.HIDE_COLLECTIBLE_STATUS,
                R.string.InuHideAttachPremiumBadges to InuConfig.HIDE_ATTACH_PREMIUM_BADGES,
                R.string.InuHideEmojiPremiumUpsell to InuConfig.HIDE_EMOJI_PREMIUM_UPSELL,
                R.string.InuHideCaptionLimitUpsell to InuConfig.HIDE_CAPTION_LIMIT_UPSELL,
                R.string.InuHidePaidReactionUpsell to InuConfig.HIDE_PAID_REACTION_UPSELL,
            )
            boolGroup(
                "hide-channels", R.string.InuAnnoyancesChannels,
                R.string.InuHideSimilarChannelsTab to InuConfig.HIDE_SIMILAR_CHANNELS_TAB,
                R.string.InuHideChannelRecommendations to InuConfig.HIDE_CHANNEL_RECOMMENDATIONS,
                R.string.InuHideChannelShareButton to InuConfig.HIDE_CHANNEL_SHARE_BUTTON,
                R.string.InuHidePsaPromoChat to InuConfig.HIDE_PSA_PROMO_CHAT,
                onChange = { page, changed -> if (InuConfig.HIDE_CHANNEL_RECOMMENDATIONS in changed) page.showRestart() },
            )
        }
        section(R.string.InuAnnoyancesHints) {
            boolGroup(
                "hide-suggestions", R.string.InuHideSuggestions,
                R.string.InuHideSuggestionBirthdaySetup to InuConfig.HIDE_SUGGESTION_BIRTHDAY_SETUP,
                R.string.InuHideSuggestionBirthdayContacts to InuConfig.HIDE_SUGGESTION_BIRTHDAY_CONTACTS,
                R.string.InuHideSuggestionPassword to InuConfig.HIDE_SUGGESTION_PASSWORD,
                R.string.InuHideSuggestionPhone to InuConfig.HIDE_SUGGESTION_PHONE,
                R.string.InuHideSuggestionPremium to InuConfig.HIDE_SUGGESTION_PREMIUM,
                R.string.InuHideSuggestionCustom to InuConfig.HIDE_SUGGESTION_CUSTOM,
            )
            toggle(InuConfig.HIDE_CACHE_HINT, R.string.InuHideCacheHint)
            toggle(InuConfig.DISABLE_CONTACTS_PERMISSION_NAG, R.string.InuDisableContactsPermissionNag, R.string.InuDisableContactsPermissionNagInfo)
            toggle(InuConfig.DISABLE_LOCKSCREEN_PERMISSION_NAG, R.string.InuDisableLockscreenPermissionNag, R.string.InuDisableLockscreenPermissionNagInfo)
            button("clear-hints", R.string.InuClearHints, click = { page, _ -> SchemasActions.clearHints(page) })
        }
    }
}
