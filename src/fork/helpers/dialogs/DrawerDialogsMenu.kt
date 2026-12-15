package desu.inugram.helpers.dialogs

import desu.inugram.InuConfig
import desu.inugram.helpers.menu.DialogsMenuConfig
import desu.inugram.helpers.menu.DialogsMenuHelper
import desu.inugram.helpers.menu.MenuItemVisibilityHelper
// #if PLUGINS
import desu.inugram.helpers.plugins.ui.ActionSurface
import desu.inugram.helpers.plugins.ui.PluginActions
import desu.inugram.helpers.plugins.ui.PluginIcons
import org.telegram.messenger.AndroidUtilities
// #endif
import desu.inugram.helpers.security.GhostHelper
import desu.inugram.ui.settings.ParanoiaActivity
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.CallLogActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.ContactsActivity
import org.telegram.ui.DialogsActivity
import org.telegram.ui.ProfileActivity
import org.telegram.ui.SettingsActivity

internal object DrawerDialogsMenu {
    fun addDialogsActivityOptions(
        instance: DialogsActivity,
        io: ItemOptions,
        stockItems: Map<DialogsMenuConfig.Item, Runnable>,
        show: Runnable,
    ) {
        val walletAvailable = DialogsMenuConfig.Item.WALLET in stockItems
        val proxyVisible = DialogsMenuConfig.Item.PROXY in stockItems
        for (entry in InuConfig.DIALOGS_MENU_ITEMS.value) {
            val available = DialogsMenuHelper.isAvailable(entry.item, walletAvailable, proxyVisible)
            if (!available || !MenuItemVisibilityHelper.registerOrdered(
                    InuConfig.DIALOGS_MENU_ITEMS, entry.item, 0, entry.item.label, entry.item.iconRes,
                )
            ) continue
            when (entry.item) {
                DialogsMenuConfig.Item.MY_PROFILE -> io.add(R.drawable.left_status_profile, getString(R.string.MyProfile)) {
                    instance.presentFragment(ProfileActivity(DrawerHelper.myProfileArgs(instance.currentAccount)))
                }
                DialogsMenuConfig.Item.CONTACTS -> io.add(R.drawable.msg_contacts, getString(R.string.Contacts)) {
                    instance.presentFragment(ContactsActivity(DrawerHelper.contactsArgs()))
                }
                DialogsMenuConfig.Item.CALLS -> io.add(R.drawable.msg_calls, getString(R.string.Calls)) {
                    instance.presentFragment(CallLogActivity())
                }
                DialogsMenuConfig.Item.ARCHIVE -> io.add(R.drawable.msg_archive, getString(R.string.ArchivedChats)) {
                    instance.presentFragment(DialogsActivity(DrawerHelper.archiveArgs()))
                }
                DialogsMenuConfig.Item.RECENT_CHATS -> io.add(R.drawable.msg_recent_solar, getString(R.string.InuRecentChats)) {
                    RecentChatsHelper.show(instance, instance.getActionBar())
                }
                DialogsMenuConfig.Item.BOOKMARKS -> io.add(R.drawable.msg_fave, getString(R.string.InuBookmarks)) {
                    if (InuConfig.BOOKMARKS_ENABLED.value) instance.presentFragment(desu.inugram.ui.BookmarksManagerActivity())
                }
                DialogsMenuConfig.Item.CLEAR_CACHE -> io.add(R.drawable.entiny_trash, getString(R.string.InuClearCache)) {
                    showClearCacheOptions(instance)
                }
                DialogsMenuConfig.Item.FEED -> io.add(R.drawable.msg_channel, getString(R.string.NewsTitle)) {
                    instance.presentFragment(desu.inugram.helpers.feed.FeedHelper.openFeed(false))
                }
                DialogsMenuConfig.Item.GHOST_MODE -> {
                    val isGhostOn = GhostHelper.isGhostActive()
                    io.add(if (isGhostOn) R.drawable.inu_ghost_filled else R.drawable.inu_ghost, getString(R.string.InuGhostMode)) {
                        val isGhost = GhostHelper.toggleGhostMode()
                        instance.updateStatus(UserConfig.getInstance(instance.currentAccount).currentUser, true)
                        DrawerHelper.showGhostBulletin(instance, isGhost, filledWhenOn = true)
                    }
                }
                DialogsMenuConfig.Item.PARANOIA -> io.add(R.drawable.entiny_paranoia, getString(R.string.InuParanoiaMode)) {
                    instance.presentFragment(ParanoiaActivity())
                }
                DialogsMenuConfig.Item.RESTART_APP -> io.add(R.drawable.msg_retry, getString(R.string.InuRestartApp)) {
                    instance.parentActivity?.let { desu.inugram.helpers.InuUtils.restartApp(it) }
                }
                DialogsMenuConfig.Item.SETTINGS -> io.add(R.drawable.msg_settings_old, getString(R.string.Settings)) {
                    instance.presentFragment(SettingsActivity())
                }
                else -> stockItems[entry.item]?.run()
            }
        }
        io.inu_markConfiguredRows()

        // #if PLUGINS
        if (!InuConfig.NAVIGATION_DRAWER.value && PluginActions.hasRows(PluginActions.KIND_GLOBAL)) {
            addGlobalActionOptions(instance, io, show)
            return
        }
        // #endif
        show.run()
    }

    // #if PLUGINS
    private fun addGlobalActionOptions(instance: DialogsActivity, io: ItemOptions, show: Runnable) {
        val surface = ActionSurface.global(instance.currentAccount)
        var shown = false
        val finish = Runnable {
            if (shown) return@Runnable
            shown = true
            if (!instance.isPaused) show.run()
        }
        PluginActions.render(PluginActions.KIND_GLOBAL, surface) { rows ->
            if (shown) return@render
            AndroidUtilities.cancelRunOnUIThread(finish)
            if (rows.isNotEmpty()) io.addGap()
            for (row in rows) {
                PluginIcons.addMenuItem(io, row.text, row.icon, row.owner, R.drawable.msg_settings_old) {
                    PluginActions.dispatch(row, surface)
                }
                io.last?.let { PluginActions.bindSecondaryCallback(it, row, surface) { io.dismiss() } }
            }
            finish.run()
        }
        AndroidUtilities.runOnUIThread(finish, PluginActions.RENDER_BUDGET_MS)
    }
    // #endif

    private fun showClearCacheOptions(instance: DialogsActivity) {
        ItemOptions.makeOptions(instance, instance.getActionBar())
            .add(R.drawable.msg_filled_storageusage, getString(R.string.StorageUsage)) {
                instance.presentFragment(org.telegram.ui.CacheControlActivity())
            }
            .add(R.drawable.entiny_trash, getString(R.string.InuClearDeletedCache)) {
                confirmClearDeletedMessagesCache(instance)
            }
            .show()
    }

    private fun confirmClearDeletedMessagesCache(instance: DialogsActivity) {
        val context = instance.parentActivity ?: return
        AlertDialog.Builder(context, instance.getResourceProvider())
            .setTitle(getString(R.string.InuClearDeletedCache))
            .setMessage(getString(R.string.InuClearDeletedCacheAlert))
            .setPositiveButton(getString(R.string.ClearButton).uppercase()) { _, _ ->
                val account = instance.currentAccount
                desu.inugram.helpers.archive.ArchiveCache.clearCache(account, null) { success ->
                    if (!success) return@clearCache
                    BulletinFactory.of(instance)
                        .createSimpleBulletin(R.raw.ic_delete, getString(R.string.InuClearDeletedCacheDone))
                        .show()
                }
            }
            .setNegativeButton(getString(R.string.Cancel), null)
            .makeRed(AlertDialog.BUTTON_POSITIVE)
            .show()
    }
}
