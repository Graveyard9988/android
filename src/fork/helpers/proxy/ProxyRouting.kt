package desu.inugram.helpers.proxy

import android.text.InputType
import desu.inugram.InuConfig
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

object ProxyRouting {
    private val policy = ProxyPolicy<SharedConfig.ProxyInfo>()
    private val labels = intArrayOf(R.string.InuProbeDefault, R.string.InuProbeBalanced, R.string.InuProbeRound, R.string.InuProbeLowest)
    private val mode get() = InuConfig.PROXY_SELECTION.value.takeIf { it in labels.indices } ?: 0
    private var generation = 0
    private var testing = false

    fun label(): String = LocaleController.getString(labels[mode])
    fun targetLabel(): String = ProxyProbe.target(InuConfig.PROXY_TEST_URL.value)?.host
        ?: LocaleController.getString(R.string.InuProbeDefault)

    fun choose(fragment: BaseFragment, done: () -> Unit) {
        val activity = fragment.parentActivity ?: return
        val rows = Array<CharSequence>(labels.size) { LocaleController.getString(labels[it]) }
        fragment.showDialog(AlertDialog.Builder(activity).setTitle(LocaleController.getString(R.string.InuProbeMode))
            .setItems(rows) { _, index ->
                cancel()
                InuConfig.PROXY_SELECTION.value = index
                done()
            }.create())
    }

    fun editTarget(fragment: BaseFragment, done: () -> Unit) {
        showInputDialog(fragment, LocaleController.getString(R.string.InuProbeTestUrl),
            hint = "https://", initialText = InuConfig.PROXY_TEST_URL.value,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { text ->
            val value = text.trim()
            if (value.isNotEmpty() && ProxyProbe.target(value) == null) {
                error(fragment, R.string.InuProbeInvalidUrl)
                false
            } else {
                cancel()
                InuConfig.PROXY_TEST_URL.value = value
                SharedConfig.proxyList.forEach { it.availableCheckTime = 0L }
                done()
                true
            }
        }
    }

    private fun error(fragment: BaseFragment, id: Int) {
        BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(id)).show()
    }

    @JvmStatic
    fun cancel() {
        generation++
        testing = false
    }

    @JvmStatic
    fun rotate(): Boolean {
        if (ProxyVpn.bypassed() || testing) return true
        if (mode == 0) return false
        if (SharedConfig.isProxyEnabled() && SharedConfig.proxyRotationEnabled) {
            start(null, SharedConfig.proxyList.toList())
        }
        return true
    }

    @JvmStatic
    fun connect(fragment: BaseFragment, list: List<SharedConfig.ProxyInfo>) {
        val targets = list.toList()
        if (targets.isEmpty()) return error(fragment, R.string.InuProbeFailed)
        if (mode == 0 && targets.size > 1) {
            choose(fragment) { start(fragment, targets) }
        } else start(fragment, targets)
    }

    private fun start(fragment: BaseFragment?, targets: List<SharedConfig.ProxyInfo>) {
        val account = fragment?.currentAccount ?: UserConfig.selectedAccount
        val previous = SharedConfig.currentProxy
        val wasEnabled = SharedConfig.isProxyEnabled()
        val token = ++generation
        testing = true
        if (fragment != null) BulletinFactory.of(fragment).createSimpleBulletin(
            R.raw.contact_check, LocaleController.getString(R.string.InuProbeTesting)).show()
        val subset = targets.toSet()
        val order = SharedConfig.proxyList.filter { it in subset && (fragment != null || it !== previous) }
        ProxyListToolsHelper.retest(account, order) { results ->
            if (token != generation) return@retest
            testing = false
            if (wasEnabled != SharedConfig.isProxyEnabled() || previous !== SharedConfig.currentProxy || account != UserConfig.selectedAccount) return@retest
            if (fragment != null && (fragment.isFinished || fragment.parentActivity == null)) return@retest
            if (fragment == null && (ProxyVpn.bypassed() || !SharedConfig.proxyRotationEnabled || !SharedConfig.isProxyEnabled() ||
                    ConnectionsManager.getInstance(account).connectionState != ConnectionsManager.ConnectionStateConnectingToProxy)) return@retest
            val next = policy.choose(mode, SharedConfig.proxyList.filter { it in subset }, previous, results)
            if (next == null) {
                if (fragment != null) error(fragment, R.string.InuProbeFailed)
                return@retest
            }
            val editor = MessagesController.getGlobalMainSettings().edit()
            editor.putBoolean("proxy_enabled", true)
            next.settings.toSharedPreferences(editor)
            editor.apply()
            SharedConfig.currentProxy = next
            policy.connected(next, SharedConfig.proxyList)
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxyChangedByRotation)
            ConnectionsManager.setProxySettings(true, next.settings)
        }
    }
}
