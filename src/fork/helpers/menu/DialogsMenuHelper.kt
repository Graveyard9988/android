package desu.inugram.helpers.menu

import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.RecentChatsHelper
import desu.inugram.helpers.security.ParanoiaHelper

object DialogsMenuHelper {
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
