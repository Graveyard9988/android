package desu.inugram.helpers.proxy

import android.app.Activity
import android.content.Intent
import desu.inugram.InuConfig
import desu.inugram.helpers.ProxyImportHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.SimpleActionBar
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory

object ProxyListMenuHelper {
    private const val MENU_BATCH = 109
    private const val MENU_IMPORT = 101
    private const val MENU_CONNECT = 108
    private const val MENU_MORE = 100
    private const val MENU_COPY_ALL = 102
    private const val MENU_SHARE_ALL = 103
    private const val MENU_PING_ALL = 104
    private const val MENU_DELETE_FAILED = 105
    private const val MENU_IMPORT_FILE = 106
    private const val MENU_EXPORT_FILE = 107
    private const val OPEN_FILE = 27401
    private const val SAVE_FILE = 27402

    @JvmStatic
    fun create(actionBar: SimpleActionBar?): ActionBarMenuItem? {
        if (!InuConfig.PROXY_LIST_MENU.value || actionBar == null) return null
        val item = actionBar.createMenu().addItem(MENU_MORE, R.drawable.ic_ab_other)
        item.contentDescription = LocaleController.getString(R.string.AccDescrMoreOptions)
        item.addSubItem(MENU_BATCH, R.drawable.msg_edit, LocaleController.getString(R.string.InuProxyBatch))
        item.addSubItem(MENU_IMPORT, R.drawable.msg_addbot, LocaleController.getString(R.string.InuProxyImportFromClipboard))
        item.addSubItem(MENU_CONNECT, R.drawable.msg_retry, LocaleController.getString(R.string.InuProbeConnect))
        item.addSubItem(MENU_IMPORT_FILE, R.drawable.msg_download, LocaleController.getString(R.string.InuProxyImportFile))
        item.addSubItem(MENU_EXPORT_FILE, R.drawable.msg_shareout, LocaleController.getString(R.string.InuProxyExportFile))
        item.addSubItem(MENU_COPY_ALL, R.drawable.msg_copy, LocaleController.getString(R.string.InuCopyAllProxies))
        item.addSubItem(MENU_SHARE_ALL, R.drawable.msg_share, LocaleController.getString(R.string.InuShareAllProxies))
        item.addSubItem(MENU_PING_ALL, R.drawable.msg_retry, LocaleController.getString(R.string.InuPingAllProxies))
        item.addSubItem(MENU_DELETE_FAILED, R.drawable.msg_delete, LocaleController.getString(R.string.InuDeleteFailedProxies)).also(::styleDestructive)
        return item
    }

    @JvmStatic
    fun update(item: ActionBarMenuItem?, list: List<SharedConfig.ProxyInfo>) {
        if (item == null) return
        for (id in MENU_COPY_ALL..MENU_CONNECT) {
            item.getSubItem(id)?.apply {
                isEnabled = when (id) {
                    MENU_IMPORT_FILE -> true
                    MENU_DELETE_FAILED -> list.any(ProxyListToolsHelper::isFailed)
                    MENU_PING_ALL -> list.any { !it.checking }
                    else -> list.isNotEmpty()
                }
                alpha = if (isEnabled) 1f else .5f
            }
        }
    }

    @JvmStatic
    fun handle(
        fragment: BaseFragment,
        id: Int,
        list: List<SharedConfig.ProxyInfo>,
        onPing: Runnable,
        onDeleted: Utilities.Callback<Boolean>,
    ): Boolean {
        if (!InuConfig.PROXY_LIST_MENU.value) return false
        if (list.isEmpty() && id != MENU_BATCH && id != MENU_IMPORT_FILE && id != MENU_IMPORT) return false
        when (id) {
            MENU_BATCH -> ProxyBatch(fragment, false).open()
            MENU_IMPORT -> ProxyImportHelper.importFromClipboard(fragment)
            MENU_CONNECT -> ProxyRouting.connect(fragment, list)
            MENU_IMPORT_FILE, MENU_EXPORT_FILE -> {
                val save = id == MENU_EXPORT_FILE
                val intent = Intent(if (save) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/plain"
                    if (save) putExtra(Intent.EXTRA_TITLE, "proxies.txt")
                }
                try {
                    fragment.startActivityForResult(intent, if (save) SAVE_FILE else OPEN_FILE)
                } catch (_: android.content.ActivityNotFoundException) {
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred)).show()
                }
            }
            MENU_COPY_ALL -> {
                if (AndroidUtilities.addToClipboard(links(list)) && AndroidUtilities.shouldShowClipboardToast()) {
                    BulletinFactory.of(fragment).createCopyLinkBulletin().show()
                }
            }
            MENU_SHARE_ALL -> {
                val activity = fragment.parentActivity ?: return true
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, links(list))
                }
                val chooser = Intent.createChooser(intent, LocaleController.getString(R.string.ShareLinks))
                chooser.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                activity.startActivity(chooser)
            }
            MENU_PING_ALL -> {
                ProxyListToolsHelper.resetCheckTimes(list)
                onPing.run()
            }
            MENU_DELETE_FAILED -> ProxyListToolsHelper.confirmDeleteFailed(fragment, list, onDeleted)
            else -> return false
        }
        return true
    }

    private fun links(list: List<SharedConfig.ProxyInfo>): String =
        list.joinToString("\n\n") { it.settings.link }

    private fun styleDestructive(sub: ActionBarMenuSubItem) {
        sub.setIconColor(Theme.getColor(Theme.key_text_RedRegular))
        sub.setTextColor(Theme.getColor(Theme.key_text_RedBold))
        sub.setSelectorColorKey(Theme.key_text_RedRegular, .12f)
    }

    @JvmStatic
    fun onFileResult(fragment: BaseFragment, request: Int, result: Int, data: Intent?) {
        if (request != OPEN_FILE && request != SAVE_FILE) return
        if (result != Activity.RESULT_OK || !InuConfig.PROXY_LIST_MENU.value) return
        val uri = data?.data ?: return
        if (uri.scheme != "content") return
        val resolver = fragment.context?.contentResolver ?: return
        val export = if (request == SAVE_FILE) SharedConfig.proxyList.map { it.settings } else null
        Utilities.globalQueue.postRunnable {
            val outcome = runCatching {
                if (export != null) {
                    checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { writer ->
                        for (proxy in export) writer.appendLine(proxy.link)
                    }
                    null
                } else {
                    checkNotNull(resolver.openInputStream(uri)).use(ProxyImportHelper::readFile)
                }
            }
            AndroidUtilities.runOnUIThread {
                if (fragment.isFinished || fragment.parentActivity == null || !InuConfig.PROXY_LIST_MENU.value) return@runOnUIThread
                outcome.fold({ proxies ->
                    if (proxies != null) ProxyImportHelper.add(fragment, proxies)
                    else BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, LocaleController.getString(R.string.InuProxyExported)).show()
                }, {
                    val error = when (it) {
                        is ProxyImportHelper.FileTooLarge -> R.string.ImportFileTooLarge
                        is ProxyImportHelper.InvalidSecret -> R.string.InuProbeBadSecret
                        else -> R.string.ErrorOccurred
                    }
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(error)).show()
                })
            }
        }
    }

    @JvmStatic
    fun sort(list: MutableList<SharedConfig.ProxyInfo>) {
        if (!InuConfig.PROXY_SORT_BY_DATE.value) {
            list.sortBy { if (it.available && !it.checking && it.availableCheckTime != 0L) it.ping else Long.MAX_VALUE }
        }
    }

    @JvmStatic
    fun sortLabel(): String = LocaleController.getString(
        if (InuConfig.PROXY_SORT_BY_DATE.value) R.string.InuProxySortAdded else R.string.InuProxySortPing
    )

    @JvmStatic
    fun chooseSort(fragment: BaseFragment, refresh: Runnable) {
        val activity = fragment.parentActivity ?: return
        val options = arrayOf(LocaleController.getString(R.string.InuProxySortPing), LocaleController.getString(R.string.InuProxySortAdded))
        fragment.showDialog(AlertDialog.Builder(activity)
            .setTitle(LocaleController.getString(R.string.SortBy))
            .setItems(options) { _, index ->
                InuConfig.PROXY_SORT_BY_DATE.value = index == 1
                refresh.run()
            }.create())
    }
}
