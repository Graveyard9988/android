package desu.inugram.helpers.update

import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DispatchQueue
import ua.lezneve.pluginguard.ScannerModule
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object PluginScanner {
    private val context get() = ApplicationLoader.applicationContext
    private val queue by lazy { DispatchQueue("entinyPluginScanner") }
    private val waiting = mutableListOf<(Boolean) -> Unit>()
    val busy get() = waiting.isNotEmpty()
    val installed get() = ScannerModule.installed(context)
    val disabled get() = InuConfig.PLUGIN_SCANNER_DISABLED.value

    fun disable(remove: Boolean): Boolean {
        if (busy || remove && !ScannerModule.remove(context)) return false
        InuConfig.PLUGIN_SCANNER_DISABLED.value = true
        return true
    }

    fun ensure(enable: Boolean = false, done: (Boolean) -> Unit) {
        if (!enable && disabled) return done(false)
        waiting.add(done)
        if (waiting.size > 1) return
        queue.postRunnable {
            val ok = runCatching {
                if (!ScannerModule.verified(context)) download()
                ScannerModule.verified(context)
            }.getOrDefault(false)
            AndroidUtilities.runOnUIThread {
                if (enable && ok) InuConfig.PLUGIN_SCANNER_DISABLED.value = false
                val callbacks = waiting.toList()
                waiting.clear()
                callbacks.forEach { it(ok) }
            }
        }
    }

    private fun download() {
        val digest = ScannerModule.digest()
        if (InuConfig.ENGINE_TELEGRAM_MIRROR.value) {
            try {
                val document = TelegramEngineMirror("").scanner(digest)
                document.inputStream().use { ScannerModule.install(context, it) }
                return
            } catch (e: Exception) {
                if (e is InterruptedException || e is java.util.concurrent.CancellationException) throw e
            }
        }
        val url = URL("https://raw.githubusercontent.com/entinyGram/engine/main/scanner/modules/${ScannerModule.abi()}/$digest.so")
        val connection = url.openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.instanceFollowRedirects = false
            check(connection.responseCode == 200)
            connection.inputStream.use { ScannerModule.install(context, it) }
        } finally {
            connection.disconnect()
        }
    }
}
