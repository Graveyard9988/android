package desu.inugram.helpers.proxy

import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.helpers.LocaleHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.SimpleActionBar
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.utils.proxy.ProxySettings

object ProxyListMenuHelper {
    private const val MENU_MORE = 100

    @JvmStatic
    fun attach(fragment: BaseFragment, actionBar: SimpleActionBar?, redraw: Runnable) {
        if (!InuConfig.PROXY_LIST_MENU.value || actionBar == null) return
        val item = actionBar.createMenu().addItem(MENU_MORE, R.drawable.ic_ab_other)
        item.contentDescription = LocaleController.getString(R.string.AccDescrMoreOptions)

        add(item, R.drawable.msg_list, R.string.SortBy) { chooseSort(fragment, redraw) }
        add(item, R.drawable.msg_retry, R.string.InuPingAllProxies) { checkAll(redraw) }
        add(item, R.drawable.msg_addbot, R.string.InuProxyImportFromClipboard) { importFromClipboard(fragment) }
        val copy = add(item, R.drawable.msg_copy, R.string.InuCopyAllProxies) { copyAll(fragment) }
        val share = add(item, R.drawable.msg_share, R.string.InuShareAllProxies) { shareAll(fragment) }
        val delete = add(item, R.drawable.msg_delete, R.string.InuDeleteFailedProxies) { confirmDeleteFailed(fragment) }
        delete.setIconColor(Theme.getColor(Theme.key_text_RedRegular))
        delete.setTextColor(Theme.getColor(Theme.key_text_RedBold))
        delete.setSelectorColorKey(Theme.key_text_RedRegular, .12f)

        item.setSubMenuDelegate(object : ActionBarMenuItem.ActionBarSubMenuItemDelegate {
            override fun onShowSubMenu() {
                val any = SharedConfig.proxyList.isNotEmpty()
                setEnabled(copy, any)
                setEnabled(share, any)
                setEnabled(delete, SharedConfig.proxyList.any(::isFailed))
            }

            override fun onHideSubMenu() {}
        })
    }

    private fun add(item: ActionBarMenuItem, icon: Int, text: Int, action: () -> Unit): ActionBarMenuSubItem {
        val cell = item.addSubItem(text, icon, LocaleController.getString(text))
        cell.setOnClickListener {
            item.closeSubMenu()
            action()
        }
        return cell
    }

    private fun setEnabled(cell: ActionBarMenuSubItem, enabled: Boolean) {
        cell.isEnabled = enabled
        cell.alpha = if (enabled) 1f else .5f
    }

    // entiny: the current proxy stays on top, the rest keep the stored newest-first order
    @JvmStatic
    fun sortByAdded(list: MutableList<SharedConfig.ProxyInfo>): Boolean {
        if (!InuConfig.PROXY_LIST_MENU.value || !InuConfig.PROXY_SORT_BY_DATE.value) return false
        list.sortBy { it !== SharedConfig.currentProxy }
        return true
    }

    // entiny: only for list changes, the rotation controller drops its pending switch on this event
    private fun notifyListChanged() {
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
    }

    private fun chooseSort(fragment: BaseFragment, redraw: Runnable) {
        val activity = fragment.parentActivity ?: return
        val options = arrayOf<CharSequence>(
            LocaleController.getString(R.string.InuProxySortPing),
            LocaleController.getString(R.string.InuProxySortAdded),
        )
        fragment.showDialog(
            AlertDialog.Builder(activity)
                .setTitle(LocaleController.getString(R.string.SortBy))
                .setItems(options) { _, index ->
                    InuConfig.PROXY_SORT_BY_DATE.value = index == 1
                    redraw.run()
                }
                .create()
        )
    }

    private fun checkAll(redraw: Runnable) {
        for (info in SharedConfig.proxyList) {
            if (!info.checking) info.availableCheckTime = 0
        }
        redraw.run()
    }

    private fun importFromClipboard(fragment: BaseFragment) {
        val context = fragment.context ?: return
        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()

        SharedConfig.loadProxyList()
        val known = SharedConfig.proxyList.mapTo(HashSet()) { it.settings }
        val imported = text.lineSequence()
            .mapNotNull { ProxySettings.fromUri(Uri.parse(it.trim())) }
            .filter { it.isValid && known.add(it) }
            .map { SharedConfig.ProxyInfo(it) }
            .toList()

        if (imported.isEmpty()) {
            BulletinFactory.of(fragment)
                .createErrorBulletin(LocaleController.getString(R.string.InuProxyImportNothing))
                .show()
            return
        }
        SharedConfig.proxyList.addAll(0, imported)
        SharedConfig.saveProxyList()
        notifyListChanged()
        BulletinFactory.of(fragment).createSimpleBulletin(
            R.raw.contact_check,
            LocaleHelper.formatPluralString(R.plurals.InuProxyImported, imported.size),
        ).show()
    }

    private fun links(): String = SharedConfig.proxyList.joinToString("\n\n") { it.settings.link }

    private fun copyAll(fragment: BaseFragment) {
        if (AndroidUtilities.addToClipboard(links()) && AndroidUtilities.shouldShowClipboardToast()) {
            BulletinFactory.of(fragment).createCopyLinkBulletin().show()
        }
    }

    private fun shareAll(fragment: BaseFragment) {
        val activity = fragment.parentActivity ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, links())
        }
        activity.startActivity(Intent.createChooser(intent, LocaleController.getString(R.string.ShareLinks)))
    }

    // entiny: never offer the proxy in use, deleting it would silently fall back to a direct connection
    private fun isFailed(info: SharedConfig.ProxyInfo): Boolean =
        !info.checking && !info.available && info.availableCheckTime != 0L &&
            !(info === SharedConfig.currentProxy && SharedConfig.isProxyEnabled())

    private fun confirmDeleteFailed(fragment: BaseFragment) {
        val activity = fragment.parentActivity ?: return
        val dialog = AlertDialog.Builder(activity)
            .setTitle(LocaleController.getString(R.string.InuDeleteFailedProxies))
            .setMessage(LocaleController.getString(R.string.InuDeleteFailedProxiesConfirm))
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ ->
                SharedConfig.proxyList.filter(::isFailed).forEach { SharedConfig.deleteProxy(it) }
                notifyListChanged()
            }
            .create()
        fragment.showDialog(dialog)
        (dialog.getButton(DialogInterface.BUTTON_POSITIVE) as? TextView)
            ?.setTextColor(Theme.getColor(Theme.key_text_RedBold))
    }
}
