package desu.inugram.helpers.plugins.market

import desu.inugram.helpers.plugins.PluginImportHelper
import desu.inugram.ui.settings.installRepoPost
import desu.inugram.helpers.pillstack.PillTransfers
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

internal fun installMarketEntry(fragment: BaseFragment, entry: MarketEntry) {
    when (entry.source) {
        MarketSource.CHANNEL -> entry.post?.let { installRepoPost(fragment, it) }
        MarketSource.OFFICIAL -> entry.file?.let { downloadOfficial(fragment, it) }
        MarketSource.LOCAL -> Unit
    }
}

private const val MAX_BYTES = 8 * 1024 * 1024

private fun downloadOfficial(fragment: BaseFragment, file: MarketFile) {
    val context = fragment.parentActivity ?: return
    var cancelled = false
    val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER).apply {
        setOnCancelListener { cancelled = true }
        showDelayed(300)
    }
    val account = fragment.currentAccount
    val transfer = Any()
    PillTransfers.update(transfer, 0, account)
    Utilities.externalNetworkQueue.postRunnable {
        val result = runCatching {
            val bytes = MarketCatalog.download(file.url, MAX_BYTES) { PillTransfers.update(transfer, it, account) }
            // entiny: a bundle is only handed to the installer when the catalog states its sha256 and it matches
            check(file.sha256.isNotEmpty() && MarketCatalog.sha256(bytes).equals(file.sha256, ignoreCase = true)) { "sha256 missing or differs" }
            bytes.toString(Charsets.UTF_8)
        }
        AndroidUtilities.runOnUIThread {
            PillTransfers.update(transfer, null)
            progress.dismiss()
            if (cancelled) return@runOnUIThread
            val source = result.getOrNull()
            if (source == null) {
                BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuPluginRepoErrorDownload)).show()
            } else {
                PluginImportHelper.startImport(fragment, source)
            }
        }
    }
}
