package desu.inugram.ui.settings.schemas

import android.os.Build
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.ProxyVpnHelper
import desu.inugram.helpers.proxy.CensorshipHelper
import desu.inugram.helpers.proxy.ProxyRotationHelper
import desu.inugram.helpers.push.UnifiedPushHelper
import desu.inugram.ui.settings.*
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.ui.Components.UItem
import org.telegram.ui.ProxyListActivity

internal object SystemNetworkSchemas {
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
            button(
                "performance-class", R.string.InuPerformanceClass,
                value = { SchemasActions.performanceClassLabel(SharedConfig.getDevicePerformanceClass()) },
                click = { page, _ -> SchemasActions.showPerformanceClassSelector(page) },
            )
            button(
                "text-classifier-mode", R.string.InuTextClassifierMode,
                visible = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.P },
                value = { SchemasActions.textClassifierModeLabel(InuConfig.TEXT_CLASSIFIER_MODE.value) },
                click = { page, _ -> SchemasActions.showTextClassifierModeSelector(page) },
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
                click = PushSettingsHelper::toggleBackgroundService,
            )
            button(
                "background-service-channel", R.string.InuBackgroundServiceHideNotification, R.drawable.entiny_service_notification,
                visible = { InuConfig.FOREGROUND_PUSH_SERVICE.value && Build.VERSION.SDK_INT >= 26 },
                value = { LocaleController.getString(R.string.InuBackgroundServiceHideNotificationInfo) },
                click = { page, _ -> PushSettingsHelper.openServiceChannelSettings(page) },
            )
            button(
                "unified-push-distributor", R.string.InuUnifiedPushDistributor, R.drawable.entiny_push_distributor,
                visible = { UnifiedPushHelper.isEnabled() },
                value = {
                    UnifiedPushHelper.currentDistributor()?.let(PushSettingsHelper::appLabel)
                        ?: LocaleController.getString(R.string.InuUnifiedPushNoDistributor)
                },
                click = PushSettingsHelper::pickDistributor,
            )
            button(
                "additional-unified-push-gateway", R.string.InuUnifiedPushGateway, R.drawable.entiny_push_gateway,
                visible = { UnifiedPushHelper.isEnabled() },
                value = {
                    val gw = UnifiedPushHelper.getGateway()
                    when {
                        gw.isEmpty() -> LocaleController.getString(R.string.InuUnifiedPushGatewayDirect)
                        gw == UnifiedPushHelper.DEFAULT_GATEWAY -> "${LocaleController.getString(R.string.InuUnifiedPushGatewayDefault)} ($gw)"
                        else -> gw
                    }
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
            button(
                "download-directory", R.string.InuDownloadDirectory, R.drawable.entiny_download_folder,
                value = { InuConfig.DOWNLOAD_DIRECTORY.value },
                click = SchemasActions::showDownloadDirectorySelector,
            )
            toggle(InuConfig.SAVE_FILENAME_DATE, R.string.InuSaveFilenameDate, R.string.InuSaveFilenameDateInfo)
        }
    }

    val PROXY = schema("proxy", R.string.InuProxyPage, R.drawable.entiny_proxy, R.string.InuNetworkAndNotifications) {
        notice(R.string.InuProxyDisclaimer)
        section {
            button(
                "proxy-list-open", R.string.ProxySettings, R.drawable.entiny_proxy_list,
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
                onChange = { page, on ->
                    CensorshipHelper.setTunnelEnabled(on)
                    page.refreshTunnelStatus()
                },
            )
            button(
                null, R.string.ProxyStatus,
                visible = { InuConfig.ANTICENSOR_WS_TUNNEL.value },
                enabled = false,
                value = { CensorshipHelper.tunnelStatus() },
            )
            toggle(
                InuConfig.LEAK_GUARD, R.string.InuLeakGuard, R.string.InuLeakGuardInfo,
                onChange = { _, on -> CensorshipHelper.setLeakGuardEnabled(on) },
            )
        }
    }
}
