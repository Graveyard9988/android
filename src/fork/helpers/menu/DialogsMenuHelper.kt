package desu.inugram.helpers.menu

import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.MainTabsHelper
import desu.inugram.helpers.dialogs.RecentChatsHelper
import desu.inugram.helpers.security.ParanoiaHelper

object DialogsMenuHelper {
    @JvmStatic
    fun useNewsChannelButton(): Boolean {
        if (InuConfig.CLASSIC_CHANNEL_BUTTON.value) return false
        if (!MainTabsHelper.isHidden && MainTabsMenuConfig.Item.FEED in MainTabsHelper.enabledOrder()) return true
        val drawer = InuConfig.NAVIGATION_DRAWER.value
        if (drawer && InuConfig.DRAWER_MENU_ITEMS.value.any { it.enabled && it.item == DrawerMenuConfig.Item.NEWS }) return true
        return (!drawer || InuConfig.DRAWER_KEEP_OPTIONS_MENU.value) &&
            InuConfig.DIALOGS_MENU_ITEMS.value.any { it.enabled && it.item == DialogsMenuConfig.Item.FEED }
    }

    fun isAvailable(item: DialogsMenuConfig.Item, walletAvailable: Boolean, proxyVisible: Boolean): Boolean {
        if (!item.isFeatureOn) return false
        return when (item) {
            DialogsMenuConfig.Item.WALLET -> walletAvailable
            DialogsMenuConfig.Item.PROXY -> proxyVisible
            DialogsMenuConfig.Item.RECENT_CHATS -> RecentChatsHelper.isEnabled()
            DialogsMenuConfig.Item.PARANOIA -> !ParanoiaHelper.isParanoia()
            else -> true
        }
    }

    @JvmStatic
    fun hasMainItems(walletAvailable: Boolean, proxyVisible: Boolean): Boolean {
        // #if PLUGINS
        if (!InuConfig.NAVIGATION_DRAWER.value && desu.inugram.helpers.plugins.ui.PluginActions.hasRows(desu.inugram.helpers.plugins.ui.PluginActions.KIND_GLOBAL)) return true
        // #endif
        return InuConfig.DIALOGS_MENU_ITEMS.value.any { entry ->
            entry.enabled && isAvailable(entry.item, walletAvailable, proxyVisible)
        }
    }
}
