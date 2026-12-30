package desu.inugram.ui.settings.schemas

import android.os.Build
import desu.inugram.InuConfig
import desu.inugram.helpers.LauncherNameHelper
import desu.inugram.helpers.LocalPremiumHelper
import desu.inugram.helpers.security.BiometricHelper
import desu.inugram.helpers.security.ParanoiaHelper
import desu.inugram.helpers.security.PasscodeHelper
import desu.inugram.helpers.security.RecentsPrivacyHelper
import desu.inugram.helpers.security.SystemAccountHelper
import desu.inugram.ui.settings.*
import desu.inugram.ui.spoof.DeviceSpoofSettingsActivity
import org.telegram.messenger.FlagSecureReason
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.UItem

internal object PrivacySchemas {
    val PRIVACY = schema("privacy-freedom", R.string.InuRootPrivacy, R.drawable.entiny_privacy) {
        section {
            link(R.string.InuGhostMode, R.drawable.entiny_ghost, slug = "ghost-mode-open") { GhostModeSettingsActivity() }
            link(R.string.InuAntiDeletion, R.drawable.entiny_anti_deletion, slug = "anti-deletion-open") { AntiDeletionSettingsActivity() }
            link(R.string.InuPrivacySecurity, R.drawable.entiny_biometric_lock, slug = "privacy-security-open") { SchemaPageActivity(PRIVACY_SECURITY) }
            link(R.string.InuPrivacyAnonymity, R.drawable.entiny_eye_off, slug = "privacy-anonymity-open") { SchemaPageActivity(PRIVACY_ANONYMITY) }
        }
    }

    val PRIVACY_SECURITY = schema("privacy-security", R.string.InuPrivacySecurity, R.drawable.entiny_biometric_lock, R.string.InuRootPrivacy) {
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
            boolGroup(
                "biometric-require-confirmation", R.string.InuBiometricExplicitConfirmation,
                R.string.InuBiometricRequireConfirmationPasscode to InuConfig.BIOMETRIC_REQUIRE_CONFIRMATION_PASSCODE,
                R.string.InuBiometricRequireConfirmationBots to InuConfig.BIOMETRIC_REQUIRE_CONFIRMATION_BOTS,
                R.string.InuBiometricRequireConfirmationActions to InuConfig.BIOMETRIC_REQUIRE_CONFIRMATION_ACTIONS,
            )
        }
    }

    val PRIVACY_ANONYMITY = schema("privacy-anonymity", R.string.InuPrivacyAnonymity, R.drawable.entiny_eye_off, R.string.InuRootPrivacy) {
        section {
            link(R.string.InuPrivacyCheck, R.drawable.entiny_shield_check, slug = "privacy-check-open") { PrivacyCheckActivity() }
        }
        section(R.string.InuAnonymityOthers) {
            link(R.string.InuDeviceSpoof, R.drawable.entiny_device_spoof, slug = "device-spoof-open") { DeviceSpoofSettingsActivity() }
            link(R.string.InuTypingSpoof, R.drawable.entiny_typing_status, slug = "typing-spoof-open") { TypingSpoofQuickListSettingsActivity() }
            toggle(InuConfig.FORCE_RELAY_CALLS, R.string.InuForceRelayCalls, R.string.InuForceRelayCallsInfo)
            toggle(InuConfig.NO_JOINED_NOTIFICATIONS, R.string.InuNoJoinedNotifications, R.string.InuNoJoinedNotificationsInfo)
        }
        section(R.string.InuAnonymityScreen) {
            group("streamer-mode", R.string.InuStreamerMode, R.string.InuStreamerModeInfo) { id ->
                ExpandableBoolGroup(
                    LocaleController.getString(R.string.InuStreamerMode),
                    listOf(
                        ExpandableBoolGroup.Option(R.string.InuHideMyPhoneNumber, InuConfig.HIDE_MY_PHONE_NUMBER),
                        ExpandableBoolGroup.Option(R.string.InuHideOtherPhoneNumbers, InuConfig.HIDE_OTHER_PHONE_NUMBERS),
                        ExpandableBoolGroup.Option(R.string.InuDisableChatTitlePhone, InuConfig.DISABLE_CHAT_TITLE_PHONE),
                        ExpandableBoolGroup.Option(R.string.InuHideNotificationContent, InuConfig.HIDE_NOTIFICATION_CONTENT),
                    ),
                    sectionId = id,
                ).apply {
                    pinnedValue = { opt ->
                        if (opt.config === InuConfig.DISABLE_CHAT_TITLE_PHONE && InuConfig.HIDE_OTHER_PHONE_NUMBERS.value) true else null
                    }
                }
            }
            toggle(
                InuConfig.HIDE_RECENTS_PREVIEW, R.string.InuHideRecentsPreview, R.string.InuHideRecentsPreviewInfo,
                visible = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU },
                onChange = { page, _ -> RecentsPrivacyHelper.sync(page.parentActivity) },
            )
            toggle(
                InuConfig.APP_NAME_TELEGRAM, R.string.InuAppNameTelegram, R.string.InuAppNameTelegramInfo,
                onChange = { page, _ ->
                    LauncherNameHelper.applyName()
                    page.rebuildAll()
                },
            )
            toggle(
                InuConfig.HIDE_SYSTEM_ACCOUNT, R.string.InuHideSystemAccount, R.string.InuHideSystemAccountInfo,
                onChange = { _, _ -> SystemAccountHelper.onToggled() },
            )
        }
        section(R.string.InuAnonymityLeavesDevice) {
            toggle(InuConfig.INCOGNITO_KEYBOARD, R.string.InuIncognitoKeyboard, R.string.InuIncognitoKeyboardInfo)
            toggle(InuConfig.ANONYMOUS_FILE_NAMES, R.string.InuAnonymousFileNames, R.string.InuAnonymousFileNamesInfo)
            toggle(InuConfig.CLEAN_MEDIA_METADATA, R.string.InuCleanMediaMetadata, R.string.InuCleanMediaMetadataInfo)
            toggle(InuConfig.DISABLE_DRAFT_UPLOAD, R.string.InuDisableDraftUpload, R.string.InuDisableDraftUploadInfo)
            toggle(InuConfig.DISABLE_TELEMETRY, R.string.InuDisableTelemetry, R.string.InuDisableTelemetryInfo)
        }
        section(R.string.InuAnonymityLinks) {
            toggle(InuConfig.STRIP_TRACKING_PARAMS_ON_OPEN, R.string.InuStripTrackingParamsOnOpen, onChange = { page, _ -> page.refresh() })
            toggle(InuConfig.STRIP_TRACKING_PARAMS_ON_PASTE, R.string.InuStripTrackingParamsOnPaste, onChange = { page, _ -> page.refresh() })
            toggle(
                InuConfig.RESOLVE_TRACKABLE_REDIRECTS, R.string.InuResolveTrackableRedirects, R.string.InuResolveTrackableRedirectsInfo,
                visible = { InuConfig.STRIP_TRACKING_PARAMS_ON_OPEN.value || InuConfig.STRIP_TRACKING_PARAMS_ON_PASTE.value },
            )
            custom(
                "strip-tracking-params-source", R.string.InuStripTrackingParamsSourceRow,
                build = { page, id -> UItem.asCustom(id, SchemasActions.trackingSourceRow(page, id)) },
            )
            toggle(InuConfig.DISABLE_LINK_PREVIEWS, R.string.InuDisableLinkPreviews, R.string.InuDisableLinkPreviewsInfo)
            toggle(InuConfig.WARN_LINK_MISMATCH, R.string.InuWarnLinkMismatch)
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
            toggle(InuConfig.ALLOW_SCREENSHOTS, R.string.InuDisableFlagSecure, R.string.InuDisableFlagSecureInfo, onChange = { page, _ ->
                page.parentActivity?.window?.let { FlagSecureReason.inu_update(it) }
                page.rebuildSoft()
            })
            toggle(InuConfig.SUPPRESS_SCREENSHOT_NOTIFICATION, R.string.InuSuppressScreenshotNotification, R.string.InuSuppressScreenshotNotificationInfo, visible = { InuConfig.ALLOW_SCREENSHOTS.value })
            toggle(InuConfig.BYPASS_GIF_RESTRICTIONS, R.string.InuBypassGifRestrictions, R.string.InuBypassGifRestrictionsInfo)
            toggle(InuConfig.DISABLE_SENSITIVE, R.string.InuDisableSensitive, R.string.InuDisableSensitiveInfo)
            toggle(InuConfig.OPEN_UNAVAILABLE_CHATS, R.string.InuOpenUnavailable, R.string.InuOpenUnavailableInfo)
        }
        section(R.string.InuPremiumUnlock) {
            toggle(
                InuConfig.LOCAL_PREMIUM, R.string.InuLocalPremium, R.string.InuLocalPremiumInfo,
                onChange = { page, on ->
                    val account = page.currentAccount
                    val user = UserConfig.getInstance(account).getCurrentUser()
                    if (on) {
                        LocalPremiumHelper.seedRealPremium(user, account)
                        LocalPremiumHelper.applyToSelfUser(user, account)
                    } else {
                        LocalPremiumHelper.clearSelfUser(user, account)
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
            link(R.string.InuAiChatTitle, R.drawable.entiny_ai_chat, slug = "ai-settings-open") { AiSettingsActivity() }
        }
        section(R.string.InuAnnoyancesAi) {
            boolGroup(
                "hide-ai-features", R.string.InuHideAiFeatures,
                R.string.InuHideMessageSummary to InuConfig.HIDE_MESSAGE_SUMMARY,
                R.string.InuHideIvSummary to InuConfig.HIDE_IV_SUMMARY,
            )
        }
    }
}
