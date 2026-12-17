package desu.inugram.helpers.proxy

import java.util.concurrent.Executors
import org.telegram.utils.proxy.ProxySettings
import android.content.Context
import android.os.SystemClock
import android.view.View
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCheckCell

object ProxyListToolsHelper {
    @JvmStatic
    fun enabled(): Boolean = InuConfig.PROXY_LIST_TOOLS.value || InuConfig.PROXY_LIST_MENU.value ||
        InuConfig.PROXY_SELECTION.value in 1..3 || InuConfig.PROXY_TEST_URL.value.isNotEmpty()

    private val failures = java.util.WeakHashMap<SharedConfig.ProxyInfo, Pair<ProxySettings, Long>>()
    const val TIMEOUT = -2L
    const val HANDSHAKE = -3L
    const val INVALID = -4L

    @JvmStatic
    fun validSecret(raw: String): Boolean = MtSecret.type(raw) != null

    @JvmStatic
    fun invalidSecret(settings: ProxySettings): Boolean =
        settings.type == ProxySettings.Type.MTPROTO && !validSecret(settings.secret)

    @JvmStatic
    fun suffix(settings: ProxySettings): String {
        if (settings.type != ProxySettings.Type.MTPROTO || (!enabled() && !InuConfig.PROXY_LINK_ALERT.value)) return ""
        return " (" + (MtSecret.type(settings.secret) ?: "MTProto") + ")"
    }

    fun failureText(code: Long): String = LocaleController.getString(when (code) {
        TIMEOUT -> R.string.InuProbeTimeout
        HANDSHAKE -> R.string.InuProbeHandshake
        INVALID -> R.string.InuProbeBadSecret
        else -> R.string.Unavailable
    })

    @JvmStatic
    fun failureText(info: SharedConfig.ProxyInfo): String {
        if (!enabled()) return LocaleController.getString(R.string.Unavailable)
        if (invalidSecret(info.settings)) return failureText(INVALID)
        return failureText(failures[info]?.takeIf { it.first == info.settings }?.second ?: -1L)
    }

    @JvmStatic var networkGeneration = 0
        private set

    fun networkChanged() {
        networkGeneration++
        failures.clear()
        SharedConfig.proxyList.forEach {
            it.availableCheckTime = 0L
            it.available = false
            it.ping = 0L
        }
    }

    private class Check(val account: Int, val info: SharedConfig.ProxyInfo) {
        val generation = networkGeneration
        val settings = info.settings
        val url = InuConfig.PROXY_TEST_URL.value
        val callbacks = mutableListOf<(Long) -> Unit>()
        var attempt = 0
        fun current() = scheduled[info] === this && generation == networkGeneration && info.settings === settings && url == InuConfig.PROXY_TEST_URL.value && info in SharedConfig.proxyList
    }
    private val workers = Executors.newFixedThreadPool(4)
    private val pending = java.util.ArrayDeque<Check>()
    private val scheduled = mutableMapOf<SharedConfig.ProxyInfo, Check>()
    private var running = 0

    @JvmStatic
    fun checkList(account: Int, list: List<SharedConfig.ProxyInfo>) {
        val now = SystemClock.elapsedRealtime()
        for (info in list) {
            if (info.checking && scheduled[info]?.current() != false) continue
            if (info.availableCheckTime != 0L && now - info.availableCheckTime in 0L until 120_000L) continue
            enqueue(account, info)
        }
        drain()
    }

    @JvmStatic
    fun retestSelected(account: Int, list: List<SharedConfig.ProxyInfo>) {
        retest(account, list.toList()) {}
    }

    fun retest(account: Int, list: List<SharedConfig.ProxyInfo>, done: (Map<SharedConfig.ProxyInfo, Long>) -> Unit) {
        val results = mutableMapOf<SharedConfig.ProxyInfo, Long>()
        val targets = list.distinct()
        if (targets.isEmpty()) return done(results)
        val snapshot = targets.associateWith { it.settings }
        for (info in targets) {
            enqueue(account, info).add { time ->
                results[info] = time
                if (results.size == targets.size) done(results.filterKeys { it.settings == snapshot[it] })
            }
        }
        drain()
    }

    private fun enqueue(account: Int, info: SharedConfig.ProxyInfo): MutableList<(Long) -> Unit> {
        val existing = scheduled[info]
        if (existing != null && existing.current()) return existing.callbacks
        val check = Check(account, info)
        info.checking = true
        scheduled[info] = check
        pending.addLast(check)
        return check.callbacks
    }

    private fun drain() {
        while (running < 4) {
            val check = pending.pollFirst() ?: return
            val account = check.account
            val info = check.info
            val settings = check.settings
            val raw = check.url
            val target = if (raw.isNotBlank() && (HttpProxyBridge.isBridged(settings) ||
                settings.type == ProxySettings.Type.SOCKS5)) ProxyProbe.target(raw) else null
            running++
            var done = false
            fun finish(time: Long) {
                if (done) return
                done = true
                running--
                val valid = check.current()
                val delay = ProxyHealth.retryDelay(check.attempt, time)
                if (valid && settings.isValid && time != INVALID && delay != null) {
                    check.attempt++
                    AndroidUtilities.runOnUIThread({
                        pending.addLast(check)
                        drain()
                    }, delay)
                    drain()
                    return
                }
                if (scheduled[info] !== check) {
                    check.callbacks.forEach { it(-1L) }
                    drain()
                    return
                }
                scheduled.remove(info)
                info.checking = false
                if (valid) {
                    info.availableCheckTime = SystemClock.elapsedRealtime()
                    if (time < 0) failures[info] = settings to time else failures.remove(info)
                    info.available = time >= 0
                    info.ping = time.coerceAtLeast(0L)
                } else info.availableCheckTime = 0L
                check.callbacks.forEach { it(if (valid) time else -1L) }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxyCheckDone, info)
                drain()
            }
            val timeout = Runnable { finish(TIMEOUT) }
            fun complete(time: Long) {
                AndroidUtilities.runOnUIThread {
                    AndroidUtilities.cancelRunOnUIThread(timeout)
                    finish(time)
                }
            }
            if (invalidSecret(settings)) {
                complete(INVALID)
                continue
            }
            if (!settings.isValid || !check.current()) {
                complete(-1L)
                continue
            }
            AndroidUtilities.runOnUIThread(timeout, 45_000L)
            if (target == null) {
                try {
                    ConnectionsManager.getInstance(account).inu_checkProxyDetailed(settings) { time -> complete(time) }
                } catch (_: RuntimeException) {
                    complete(-1L)
                }
            } else workers.execute {
                val elapsed = runCatching {
                    if (HttpProxyBridge.isBridged(settings)) {
                        HttpProxyBridge(settings).use { bridge -> ProxyProbe.measure(target, bridge::openTunnel) }
                    } else ProxyProbe.measure(target) { host, port ->
                        ProxyProbe.socks(settings.address, settings.port, settings.user, settings.password, host, port)
                    }
                }.getOrElse { if (it is java.net.SocketTimeoutException) TIMEOUT else -1L }
                complete(elapsed)
            }
        }
    }

    @JvmStatic
    fun showPingAll(list: List<SharedConfig.ProxyInfo>): Boolean =
        rowsEnabled() && list.size >= 2

    private fun rowsEnabled(): Boolean =
        InuConfig.PROXY_LIST_TOOLS.value && !InuConfig.PROXY_LIST_MENU.value

    @JvmStatic
    fun resetCheckTimes(list: List<SharedConfig.ProxyInfo>) {
        for (info in list) {
            if (!info.checking) info.availableCheckTime = 0
        }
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
