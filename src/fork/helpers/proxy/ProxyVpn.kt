package desu.inugram.helpers.proxy

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.tgnet.ConnectionsManager
import org.telegram.utils.proxy.ProxySettings

object ProxyVpn {
    @Volatile private var paused = false

    fun init() {
        paused = shouldPause()
    }

    private fun shouldPause(): Boolean {
        if (!InuConfig.PROXY_DISABLE_ON_VPN.value) return false
        val manager = ApplicationLoader.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
        return try {
            manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        } catch (_: SecurityException) {
            false
        }
    }

    @JvmStatic
    fun bypassed(): Boolean = paused

    @JvmStatic
    fun onCapabilities(caps: NetworkCapabilities) {
        val vpn = InuConfig.PROXY_DISABLE_ON_VPN.value && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        if (vpn != paused) AndroidUtilities.runOnUIThread { refresh() }
    }

    @JvmStatic
    fun refresh() {
        val next = shouldPause()
        if (paused == next) return
        paused = next
        ProxyRouting.cancel()
        ProxyListToolsHelper.networkChanged()
        val prefs = MessagesController.getGlobalMainSettings()
        if (!prefs.getBoolean("proxy_enabled", false)) return
        ConnectionsManager.setProxySettings(!paused, ProxySettings.fromSharedPreferences(prefs))
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
    }
}
