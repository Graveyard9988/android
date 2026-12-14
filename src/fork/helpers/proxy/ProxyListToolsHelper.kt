package desu.inugram.helpers.proxy

import android.content.Context
import android.content.DialogInterface
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCheckCell

object ProxyListToolsHelper {
    @JvmStatic
    fun enabled(): Boolean = InuConfig.PROXY_LIST_TOOLS.value || InuConfig.PROXY_LIST_MENU.value

    private val pending = java.util.ArrayDeque<Pair<Int, SharedConfig.ProxyInfo>>()
    private val scheduled = HashSet<SharedConfig.ProxyInfo>()
    private var running = 0

    @JvmStatic
    fun checkList(account: Int, list: List<SharedConfig.ProxyInfo>) {
        val now = SystemClock.elapsedRealtime()
        for (info in list) {
            if (info.checking || info.availableCheckTime != 0L && now - info.availableCheckTime in 0L until 120_000L) continue
            if (!scheduled.add(info)) continue
            info.checking = true
            pending.addLast(account to info)
        }
        drain()
    }

    private fun drain() {
        while (running < 4) {
            val (account, info) = pending.pollFirst() ?: return
            if (!info.checking || info !in SharedConfig.proxyList) {
                scheduled.remove(info)
                info.checking = false
                continue
            }
            val settings = info.settings
            running++
            var done = false
            fun finish(time: Long) {
                if (done) return
                done = true
                running--
                scheduled.remove(info)
                if (info.checking) {
                    info.checking = false
                    if (info.settings == settings) {
                        info.availableCheckTime = SystemClock.elapsedRealtime()
                        info.available = time >= 0
                        info.ping = time.coerceAtLeast(0L)
                    } else {
                        info.availableCheckTime = 0L
                    }
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxyCheckDone, info)
                }
                drain()
            }
            val timeout = Runnable { finish(-1L) }
            if (!settings.isValid) {
                AndroidUtilities.runOnUIThread(timeout)
                continue
            }
            AndroidUtilities.runOnUIThread(timeout, 30_000L)
            ConnectionsManager.getInstance(account).checkProxy(settings) { time ->
                AndroidUtilities.runOnUIThread {
                    AndroidUtilities.cancelRunOnUIThread(timeout)
                    finish(time)
                }
            }
        }
    }

    @JvmStatic
    fun isFailed(info: SharedConfig.ProxyInfo): Boolean =
        !info.checking && info.availableCheckTime != 0L && !info.available &&
            !(info === SharedConfig.currentProxy && SharedConfig.isProxyEnabled())

    @JvmStatic
    fun showPingAll(list: List<SharedConfig.ProxyInfo>): Boolean =
        rowsEnabled() && list.size >= 2

    @JvmStatic
    fun showDeleteFailed(list: List<SharedConfig.ProxyInfo>): Boolean =
        rowsEnabled() && list.any(::isFailed)

    private fun rowsEnabled(): Boolean =
        InuConfig.PROXY_LIST_TOOLS.value && !InuConfig.PROXY_LIST_MENU.value

    @JvmStatic
    fun resetCheckTimes(list: List<SharedConfig.ProxyInfo>) {
        for (info in list) {
            if (!info.checking) info.availableCheckTime = 0
        }
    }

    @JvmStatic
    fun confirmDeleteFailed(fragment: BaseFragment, list: List<SharedConfig.ProxyInfo>, onDeleted: Utilities.Callback<Boolean>) {
        val activity = fragment.parentActivity ?: return
        val dialog = AlertDialog.Builder(activity)
            .setTitle(LocaleController.getString(R.string.InuDeleteFailedProxies))
            .setMessage(LocaleController.getString(R.string.InuDeleteFailedProxiesConfirm))
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ ->
                var removedCurrent = false
                for (info in list.toList()) {
                    if (!isFailed(info)) continue
                    if (SharedConfig.currentProxy === info) removedCurrent = true
                    SharedConfig.deleteProxy(info)
                }
                onDeleted.run(removedCurrent)
            }
            .create()
        fragment.showDialog(dialog)
        (dialog.getButton(DialogInterface.BUTTON_POSITIVE) as? TextView)?.setTextColor(Theme.getColor(Theme.key_text_RedBold))
    }

    @JvmStatic
    fun confirmDeleteAll(fragment: BaseFragment, list: List<SharedConfig.ProxyInfo>, onDeleted: Utilities.Callback<Boolean>) {
        val activity = fragment.parentActivity ?: return
        val dialog = AlertDialog.Builder(activity)
            .setTitle(LocaleController.getString(R.string.DeleteProxyTitle))
            .setMessage(LocaleController.getString(R.string.DeleteAllProxiesConfirm))
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ ->
                for (info in list.toList()) SharedConfig.deleteProxy(info)
                onDeleted.run(true)
            }
            .create()
        fragment.showDialog(dialog)
        (dialog.getButton(DialogInterface.BUTTON_POSITIVE) as? TextView)?.setTextColor(Theme.getColor(Theme.key_text_RedBold))
    }

    @JvmStatic
    fun createConnectImmediatelyCell(context: Context, addingNewProxy: Boolean, onChange: Utilities.Callback<Boolean>): View? {
        if (!InuConfig.PROXY_CONNECT_CHOICE.value || !addingNewProxy) return null
        return TextCheckCell(context).apply {
            setTextAndCheck(LocaleController.getString(R.string.InuConnectProxyImmediately), true, false)
            background = Theme.getSelectorDrawable(true)
            setOnClickListener {
                val checked = !isChecked
                isChecked = checked
                onChange.run(checked)
            }
        }
    }
}
