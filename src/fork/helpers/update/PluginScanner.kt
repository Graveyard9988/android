package desu.inugram.helpers.update

import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DispatchQueue
import ua.lezneve.pluginguard.ScannerModule
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object PluginScanner {
    private val context get() = ApplicationLoader.applicationContext
    private val queue by lazy { DispatchQueue("entinyPluginScanner") }
    private val updates by lazy { DispatchQueue("entinyPluginScannerUpdate") }
    @Volatile private var refreshing = false
    private val waiting = mutableListOf<(Boolean) -> Unit>()
    val busy get() = waiting.isNotEmpty()
    val installed get() = ScannerModule.installed(context)
    val disabled get() = InuConfig.PLUGIN_SCANNER_DISABLED.value

    fun disable(): Boolean {
        if (busy || !ScannerModule.remove(context)) return false
        InuConfig.PLUGIN_SCANNER_DISABLED.value = true
        return true
    }

    fun ensure(enable: Boolean = false, done: (Boolean) -> Unit) {
        if (!enable && disabled) return done(false)
        waiting.add(done)
        if (waiting.size > 1) return
        queue.postRunnable {
            val ok = runCatching {
                if (!ScannerModule.verified(context)) downloadLatest()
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

    fun refresh() {
        if (disabled || busy || refreshing || !installed) return
        refreshing = true
        updates.postRunnable {
            runCatching {
                offer()?.let(::download)
                if (disabled) ScannerModule.remove(context)
            }
            refreshing = false
        }
    }

    private fun downloadLatest() {
        val latest = runCatching { offer() }.getOrNull()
        if (latest == null || runCatching { download(latest) }.isFailure) download(ScannerModule.current(context))
    }

    private fun offer(): ScannerModule.Pin? = preferTelegram(
        { ScannerModule.offer(context, TelegramEngineMirror().scannerIndex()) },
        { ScannerModule.offer(context, fetch("scanner-index/index.txt") { it.readBytes().toString(Charsets.UTF_8) }) },
    )

    private fun download(pin: ScannerModule.Pin) = preferTelegram(
        { TelegramEngineMirror().scanner(pin.digest).inputStream().use { ScannerModule.install(context, it, pin) } },
        {
            fetch("scanner-${pin.version}/scanner-${pin.version}-${ScannerModule.abi()}.so") {
                ScannerModule.install(context, it, pin)
            }
        },
    )

    private fun <T> preferTelegram(telegram: () -> T, github: () -> T): T {
        if (!InuConfig.ENGINE_TELEGRAM_MIRROR.value) return github()
        return try {
            telegram()
        } catch (e: Exception) {
            if (e is InterruptedException || e is java.util.concurrent.CancellationException) throw e
            github()
        }
    }

    private fun <T> fetch(asset: String, read: (InputStream) -> T): T {
        val connection = URL("https://github.com/entinyGram/engine/releases/download/$asset").openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            check(connection.responseCode == 200)
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }
}
