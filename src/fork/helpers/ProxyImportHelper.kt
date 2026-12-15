package desu.inugram.helpers

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.Utilities
import desu.inugram.helpers.proxy.ProxyLinkParser
import desu.inugram.helpers.proxy.ProxyListToolsHelper
import java.io.ByteArrayOutputStream
import java.io.InputStream
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import org.telegram.utils.proxy.ProxySettings

object ProxyImportHelper {
    class FileTooLarge : Exception()

    class InvalidSecret : Exception()

    fun readFile(input: InputStream): List<ProxySettings> {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (bytes.size() + count > 2 * 1024 * 1024) throw FileTooLarge()
            bytes.write(buffer, 0, count)
        }
        return parse(bytes.toString("UTF-8").removePrefix("\uFEFF"))
    }

    fun importFromClipboard(fragment: BaseFragment) {
        val context = fragment.context ?: return
        val text = runCatching {
            val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                ?: return@runCatching ""
            buildString {
                for (i in 0 until clip.itemCount) {
                    val item = clip.getItemAt(i)
                    val value = item.text ?: item.uri?.toString() ?: continue
                    if (length + value.length > 2 * 1024 * 1024) throw FileTooLarge()
                    appendLine(value)
                }
            }
        }.getOrElse {
            val id = if (it is FileTooLarge) R.string.ImportFileTooLarge else R.string.ErrorOccurred
            BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(id)).show()
            return
        }
        Utilities.globalQueue.postRunnable {
            val proxies = try { parse(text) } catch (_: InvalidSecret) { null }
            AndroidUtilities.runOnUIThread {
                if (fragment.isFinished || fragment.parentActivity == null) return@runOnUIThread
                if (proxies != null) add(fragment, proxies)
                else BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuProbeBadSecret)).show()
            }
        }
    }

    private fun parse(text: String): List<ProxySettings> {
        var invalid = false
        val valid = ProxyLinkParser.tokens(text).mapNotNull { link ->
            runCatching {
                ProxySettings.fromUri(Uri.parse(link)) ?: ProxyLinkParser.parse(link)
            }.getOrNull()
        }.filterNot {
            ProxyListToolsHelper.invalidSecret(it).also { bad -> if (bad) invalid = true }
        }.filter { it.isValid && (it.type == ProxySettings.Type.WEB || it.port in 1..65535) }
            .distinct().toList()
        if (valid.isEmpty() && invalid) throw InvalidSecret()
        return valid
    }

    fun add(fragment: BaseFragment, proxies: List<ProxySettings>) {
        SharedConfig.loadProxyList()
        val known = SharedConfig.proxyList.mapTo(HashSet()) { it.settings }
        val imported = proxies.asSequence()
            .filter { known.add(it) }
            .map { SharedConfig.ProxyInfo(it) }
            .toList()

        if (imported.isEmpty()) {
            BulletinFactory.of(fragment).createErrorBulletin(
                LocaleController.getString(R.string.InuProxySubscriptionNoNew)
            ).show()
            return
        }
        SharedConfig.proxyList.addAll(0, imported)
        SharedConfig.saveProxyList()
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        BulletinFactory.of(fragment).createSimpleBulletin(
            R.raw.contact_check,
            LocaleHelper.formatPluralString(R.plurals.InuProxyImported, imported.size)
        ).show()
    }
}
