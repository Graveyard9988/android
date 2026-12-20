package desu.inugram.ui.settings

import android.widget.ScrollView
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.media.TransferProfile
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme

internal object TransferStatsDialog {
    fun reset(page: SchemaPageActivity) {
        val context = page.parentActivity ?: return
        page.showDialog(AlertDialog.Builder(context, page.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuTransferReset))
            .setMessage(LocaleController.getString(R.string.InuTransferResetInfo))
            .setPositiveButton(LocaleController.getString(R.string.Reset)) { _, _ ->
                val editor = InuConfig.prefs.edit()
                for (item in InuConfig.items) {
                    if (!item.key.startsWith("transfer_profile_")) continue
                    item.reset()
                    editor.remove(item.key)
                }
                editor.apply()
                TransferProfile.resetProtection(page.currentAccount)
                page.refreshSliders()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create())
    }

    fun show(page: SchemaPageActivity) {
        val context = page.parentActivity ?: return
        val account = page.currentAccount
        val generation = InuHooks.slotGeneration(account)
        val text = TextView(context).apply {
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack, page.resourceProvider))
            val margin = AndroidUtilities.dp(20f)
            setPadding(margin, 0, margin, 0)
            text = TransferProfile.report(account)
        }
        val refresh = object : Runnable {
            override fun run() {
                if (!text.isAttachedToWindow) return
                if (!InuHooks.isCurrentSlot(account, generation)) {
                    text.text = ""
                    return
                }
                text.text = TransferProfile.report(account)
                text.postDelayed(this, 1000)
            }
        }
        val dialog = AlertDialog.Builder(context, page.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuTransferStats))
            .setView(ScrollView(context).apply { addView(text) })
            .setPositiveButton(LocaleController.getString(R.string.OK), null)
            .setNeutralButton(LocaleController.getString(R.string.InuTransferClear)) { _, _ ->
                if (InuHooks.isCurrentSlot(account, generation)) TransferProfile.clear(account)
            }
            .create()
        page.showDialog(dialog)
        text.postDelayed(refresh, 1000)
    }
}
