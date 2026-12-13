package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.archive.ArchiveQuota
import desu.inugram.helpers.archive.ArchiveScope
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class ArchiveLimitsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuArchiveAttachments)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val options = ArchiveScope.mediaLimitOptions()
        val labels = Array(options.size) { index ->
            if (options[index] == 0) LocaleController.getString(R.string.InuArchiveLimitDefault)
            else AndroidUtilities.formatFileSize(options[index] * 1024L * 1024L)
        }
        for ((header, config) in listOf(
            R.string.InuArchiveLimitWifi to InuConfig.ARCHIVE_MEDIA_LIMIT_WIFI,
            R.string.InuArchiveLimitMobile to InuConfig.ARCHIVE_MEDIA_LIMIT_MOBILE,
        )) {
            items.add(UItem.asHeader(LocaleController.getString(header)))
            val chosen = options.indexOf(config.value).coerceAtLeast(0)
            items.add(UItem.asSlideView(labels, chosen) { index -> config.value = options[index] })
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuArchiveLimitInfo)))
        val current = InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value
        items.add(UItem.asButton(BUTTON_QUOTA, LocaleController.getString(R.string.InuArchiveQuota), ArchiveQuota.label(current)))
        items.add(UItem.asShadow(when (current) {
            ArchiveQuota.PAUSE -> ArchiveQuota.pauseInfo()
            0 -> null
            else -> LocaleController.getString(R.string.InuArchiveQuotaInfo)
        }))
        items.add(mkTwoLineCheckItem(TOGGLE_PUBLIC, R.string.InuArchiveMediaPublic, R.string.InuArchiveMediaPublicInfo, InuConfig.ARCHIVE_MEDIA_PUBLIC.value))
        items.add(UItem.asShadow(null))
    }

    private fun showQuotas() {
        val values = ArchiveQuota.options()
        val current = InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value
        val labels = values.map { RadioDialogBuilder.Item(ArchiveQuota.label(it)) }
        showDialog(RadioDialogBuilder(context ?: return, getResourceProvider())
            .setTitle(LocaleController.getString(R.string.InuArchiveQuota))
            .setSubtitle(ArchiveQuota.pauseInfo())
            .setItems(labels, values.indexOf(current)) { _, index ->
                if (values[index] != current) chooseQuota(current, values[index])
            }.create())
    }

    private fun chooseQuota(current: Int, chosen: Int) {
        fun applyQuota() {
            InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value = chosen
            listView?.adapter?.update(true)
            for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                if (UserConfig.getInstance(account).isClientActivated) ArchiveQuota.schedule(account)
            }
        }
        if (chosen <= 0 || current > 0 && chosen >= current) return applyQuota()
        val dialog = AlertDialog.Builder(parentActivity ?: return)
            .setTitle(LocaleController.getString(R.string.InuArchiveQuota) + " · " + ArchiveQuota.label(chosen))
            .setMessage(LocaleController.getString(R.string.InuArchiveQuotaInfo))
            .setPositiveButton(LocaleController.getString(R.string.Apply)) { _, _ -> applyQuota() }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create()
        showDialog(dialog)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == BUTTON_QUOTA) showQuotas()
        if (item.id == TOGGLE_PUBLIC) {
            InuConfig.ARCHIVE_MEDIA_PUBLIC.toggle()
            listView?.adapter?.update(true)
        }
    }

    companion object {
        private val BUTTON_QUOTA = InuUtils.generateId()
        private val TOGGLE_PUBLIC = InuUtils.generateId()
    }
}
