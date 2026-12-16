package desu.inugram.helpers.pillstack.custom

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.core.pillstack.PillTemplate
import desu.inugram.helpers.InuDatabaseHelper
import desu.inugram.helpers.SharePicker
import desu.inugram.helpers.ShortcutHelper
import desu.inugram.helpers.dialogs.DrawerHelper
import desu.inugram.helpers.pillstack.PillLive
import desu.inugram.helpers.pillstack.PillTimers
import desu.inugram.helpers.pillstack.PluginPills
import desu.inugram.helpers.security.GhostHelper
import desu.inugram.ui.settings.ArchiveCacheActivity
import desu.inugram.ui.settings.GhostModeSettingsActivity
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.ui.CacheControlActivity
import org.telegram.ui.DialogsActivity
import org.telegram.ui.LaunchActivity
import org.telegram.ui.ProxyListActivity

internal object TelegramPills {
    val sources = linkedMapOf(
        "local" to R.string.InuPillStatic,
        "http" to R.string.InuPillRequest,
        "folder" to R.string.InuPillFolderUnread,
        "chat" to R.string.InuPillChatUnread,
        "contact" to R.string.InuPillContact,
        "mentions" to R.string.InuPillMentions,
        "downloads" to R.string.InuDownloadsPage,
        "archive" to R.string.InuPillArchive,
        "proxy" to R.string.InuPillStackProxy,
        "ghost" to R.string.InuGhostMode,
        "timer" to R.string.InuPillTimer,
    )

    val actions = linkedMapOf(
        "menu" to R.string.InuPillActions,
        "details" to R.string.InuMessageDetails,
        "refresh" to R.string.Refresh,
        "copy" to R.string.Copy,
        "link" to R.string.OpenLink,
        "saved" to R.string.SavedMessages,
        "chat" to R.string.InuArchiveOpenChat,
        "folder" to R.string.Folder,
        "mentions" to R.string.InuPillMentions,
        "downloads" to R.string.InuDownloadsPage,
        "archive" to R.string.InuPillArchive,
        "ghost" to R.string.InuGhostMode,
        "timedGhost" to R.string.InuPillTimedGhost,
        "ghostSettings" to R.string.InuGhostModeSettings,
        "timer" to R.string.InuPillTimer,
        "proxy" to R.string.InuPillToggleProxy,
        "proxies" to R.string.ProxySettings,
        "account" to R.string.Account,
        "cache" to R.string.StorageUsage,
        "plugin" to R.string.InuPillPluginAction,
        "none" to R.string.None,
    )

    fun userId(account: Int) = UserConfig.getInstance(account).clientUserId

    fun label(account: Int, kind: String, target: Long): String {
        val controller = MessagesController.getInstance(account)
        return when {
            kind == "folder" -> controller.dialogFilters.firstOrNull { it.id.toLong() == target }?.name
            DialogObject.isUserDialog(target) -> controller.getUser(target)?.let { UserObject.getUserName(it) }
            DialogObject.isChatDialog(target) -> controller.getChat(-target)?.title
            else -> null
        } ?: target.toString()
    }

    fun interval(source: String) = when (source) {
        "downloads", "ghost", "timer" -> 1000L
        "contact", "proxy" -> 5000L
        "local", "folder", "chat", "mentions" -> 60_000L
        else -> 30_000L
    }

    fun read(account: Int, spec: PillSpec, callback: (PillTemplate) -> Unit) {
        if (spec.owner != 0L && spec.owner != userId(account)) return callback(PillTemplate())
        val controller = MessagesController.getInstance(account)
        if (spec.source == "archive") {
            val storage = MessagesStorage.getInstance(account) ?: return callback(PillTemplate())
            val generation = InuHooks.slotGeneration(account)
            storage.storageQueue.postRunnable {
                val total = runCatching {
                    if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                    val db = storage.database ?: return@runCatching null
                    InuDatabaseHelper.getTableStat(db, "inu_deleted_messages", null, 0L).count
                }.getOrNull()
                AndroidUtilities.runOnUIThread {
                    if (InuHooks.isCurrentSlot(account, generation)) callback(PillTemplate(mapOf("value" to total)))
                }
            }
            return
        }
        val value: Any? = when (spec.source) {
            "folder" -> {
                val filter = controller.dialogFilters.firstOrNull { it.id.toLong() == spec.target }
                val instance = AccountInstance.getInstance(account)
                filter?.let {
                    controller.allDialogs.sumOf { d ->
                        if (DialogObject.isFolderDialogId(d.id) || (!it.isDefault && !it.includesDialog(instance, d.id, d))) 0
                        else controller.getDialogUnreadCount(d).coerceAtLeast(0)
                    }
                }
            }
            "chat" -> controller.dialogs_dict[spec.target]?.let { controller.getDialogUnreadCount(it) }
            "contact" -> controller.getUser(spec.target)?.let { LocaleController.formatUserStatus(account, it) }
            "mentions" -> controller.allDialogs.sumOf { d ->
                if (DialogObject.isFolderDialogId(d.id)) 0 else GhostHelper.effectiveMentions(d)
            }
            "downloads" -> PillLive.downloads(account) ?: "0"
            "ghost" -> PillTimers.text(InuConfig.PILL_STACK_GHOST_UNTIL.value) ?:
                LocaleController.getString(if (GhostHelper.isGhostActive()) R.string.InuTabletModeOn else R.string.InuTypingSpoofOff)
            "timer" -> PillTimers.text(InuConfig.PILL_STACK_TIMER.value) ?: "00:00"
            "proxy" -> if (SharedConfig.isProxyEnabled()) {
                SharedConfig.currentProxy?.ping?.takeIf { it > 0 }?.let { LocaleController.formatString(R.string.InuPillStackProxyPing, it) }
                    ?: LocaleController.getString(R.string.MenuProxyConnecting)
            } else LocaleController.getString(R.string.InuTypingSpoofOff)
            else -> null
        }
        callback(PillTemplate(mapOf("value" to value)))
    }

    fun run(dialogs: DialogsActivity, action: PillAction) {
        val account = dialogs.currentAccount
        if (account != UserConfig.selectedAccount || action.owner != 0L && action.owner != userId(account)) return
        val controller = MessagesController.getInstance(account)
        val target = action.target.toLongOrNull()
        when (action.kind) {
            "saved" -> SharePicker.openChat(dialogs, userId(account), false)
            "chat" -> if (target != null && target != 0L) SharePicker.openChat(dialogs, target, false)
            "folder" -> controller.dialogFilters.firstOrNull { it.id.toLong() == target }?.let { dialogs.scrollToFolder(it.id) }
            "mentions" -> {
                val dialog = controller.allDialogs.firstOrNull {
                    !DialogObject.isFolderDialogId(it.id) && GhostHelper.effectiveMentions(it) > 0
                } ?: return
                val generation = InuHooks.slotGeneration(account)
                MessagesStorage.getInstance(account)?.getUnreadMention(dialog.id, 0L, dialog.unread_mentions_count) { messageId ->
                    if (account == UserConfig.selectedAccount && InuHooks.isCurrentSlot(account, generation) &&
                        dialogs.parentActivity != null && dialogs.fragmentView?.isShown == true) {
                        SharePicker.openChat(dialogs, dialog.id, false, messageId)
                    }
                }
            }
            "downloads" -> PillLive.openDownloads(dialogs)
            "archive" -> dialogs.presentFragment(ArchiveCacheActivity(ArchiveCacheActivity.TAB_DELETED))
            "ghost" -> GhostHelper.toggleGhostMode()
            "ghostSettings" -> dialogs.presentFragment(GhostModeSettingsActivity())
            "timedGhost", "timer" -> dialogs.parentActivity?.let { PillTimers.choose(it, action.kind == "timedGhost") }
            "proxy" -> {
                if (SharedConfig.currentProxy == null) dialogs.presentFragment(ProxyListActivity())
                else DrawerHelper.applyProxyEnabled(!SharedConfig.isProxyEnabled())
            }
            "proxies" -> dialogs.presentFragment(ProxyListActivity())
            "account" -> (dialogs.parentActivity as? LaunchActivity)?.let { ShortcutHelper.showAccountPicker(it) }
            "cache" -> dialogs.presentFragment(CacheControlActivity())
            "plugin" -> PluginPills.fire(action.target, false)
        }
    }
}
