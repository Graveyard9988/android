package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.archive.ArchiveFiles
import desu.inugram.helpers.archive.ArchiveScope
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class ArchiveLimitsActivity : SettingsPageActivity() {

    private var usage: ArchiveFiles.Usage? = null
    private var request = 0

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuArchiveAttachments)

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        usage = null
        val token = ++request
        listView?.adapter?.update(true)
        ArchiveFiles.usage {
            if (token != request || isFinished) return@usage
            usage = it
            listView?.adapter?.update(true)
        }
    }

    private fun usageLabel(current: ArchiveFiles.Usage?): String {
        if (current == null) return LocaleController.getString(R.string.InuArchiveMediaCounting)
        val size = AndroidUtilities.formatFileSize(current.bytes)
        return when {
            current.inaccessible && current.count == 0 -> LocaleController.getString(R.string.InuArchiveMediaNoAccess)
            current.inaccessible -> LocaleController.formatString(R.string.InuArchiveMediaPartialAccess, size)
            else -> size
        }
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val current = usage
        val limit = ArchiveFiles.limitLabel(InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value)
        items.add(UItem.asButton(BUTTON_FILES, LocaleController.getString(R.string.InuCacheMediaCategory), usageLabel(current)))
        items.add(UItem.asButton(BUTTON_QUOTA, LocaleController.getString(R.string.InuArchiveQuota), limit))
        if (current?.paused == true) {
            items.add(UItem.asButton(BUTTON_TRIM, LocaleController.formatString(R.string.InuArchiveTrim, limit)).red())
            items.add(UItem.asShadow(LocaleController.formatString(R.string.InuArchiveQuotaPauseInfo, limit)))
        } else {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuArchiveQuotaInfo)))
        }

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
        items.add(mkTwoLineCheckItem(TOGGLE_PUBLIC, R.string.InuArchiveMediaPublic, R.string.InuArchiveMediaPublicInfo, InuConfig.ARCHIVE_MEDIA_PUBLIC.value))
        items.add(UItem.asShadow(null))

        if (current != null && current.orphans.isNotEmpty()) {
            val size = AndroidUtilities.formatFileSize(current.orphanBytes)
            items.add(UItem.asButton(BUTTON_ORPHANS, LocaleController.getString(R.string.InuArchiveOrphans), size))
        }
        items.add(UItem.asButton(BUTTON_DELETE_ALL, LocaleController.getString(R.string.InuArchiveDeleteAll)).red()
            .setEnabled((current?.count ?: 0) > 0))
        items.add(UItem.asShadow(null))
    }

    private fun showQuotas() {
        val values = ArchiveFiles.limitOptions()
        val current = ArchiveFiles.normalizeLimit(InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value)
        val labels = values.map { RadioDialogBuilder.Item(ArchiveFiles.limitLabel(it)) }
        showDialog(RadioDialogBuilder(context ?: return, getResourceProvider())
            .setTitle(LocaleController.getString(R.string.InuArchiveQuota))
            .setSubtitle(LocaleController.getString(R.string.InuArchiveQuotaInfo))
            .setItems(labels, values.indexOf(current)) { _, index -> chooseQuota(values[index]) }
            .create())
    }

    private fun chooseQuota(chosen: Int) {
        fun apply(trim: Boolean) {
            InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value = chosen
            if (trim) ArchiveFiles.applyLimit { if (!isFinished) refresh() } else refresh()
        }
        ArchiveFiles.isOverLimit(chosen) { over ->
            if (isFinished) return@isOverLimit
            if (!over) return@isOverLimit apply(false)
            confirm(
                LocaleController.getString(R.string.InuArchiveQuota) + " · " + ArchiveFiles.limitLabel(chosen),
                LocaleController.formatString(R.string.InuArchiveTrimConfirm, ArchiveFiles.limitLabel(chosen)),
                R.string.Apply,
            ) { apply(true) }
        }
    }

    private fun confirm(title: String, message: String, button: Int, action: () -> Unit) {
        showDialog(AlertDialog.Builder(parentActivity ?: return)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(LocaleController.getString(button)) { _, _ -> action() }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .makeRed(AlertDialog.BUTTON_POSITIVE)
            .create())
    }

    private fun onDeleted(success: Boolean) {
        if (isFinished) return
        if (!success) BulletinFactory.of(this).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.ErrorOccurred)).show()
        refresh()
    }

    private fun trim() {
        val limit = ArchiveFiles.limitLabel(InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value)
        confirm(
            LocaleController.formatString(R.string.InuArchiveTrim, limit),
            LocaleController.formatString(R.string.InuArchiveTrimConfirm, limit),
            R.string.Delete,
        ) { ArchiveFiles.applyLimit { if (!isFinished) refresh() } }
    }

    private fun deleteOrphans() {
        val current = usage ?: return
        confirm(
            LocaleController.getString(R.string.InuArchiveOrphans),
            LocaleController.formatString(R.string.InuArchiveOrphansConfirm, AndroidUtilities.formatFileSize(current.orphanBytes)),
            R.string.Delete,
        ) { ArchiveFiles.delete(current.orphans.filter { it.lastModified() <= current.scannedAt }, ::onDeleted) }
    }

    private fun deleteAll() {
        val current = usage ?: return
        confirm(
            LocaleController.getString(R.string.InuArchiveDeleteAll),
            LocaleController.formatString(R.string.InuArchiveMediaClearCopies, AndroidUtilities.formatFileSize(current.bytes)),
            R.string.Delete,
        ) { ArchiveFiles.clear(current.scannedAt, ::onDeleted) }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            BUTTON_FILES -> presentFragment(ArchiveMediaActivity())
            BUTTON_QUOTA -> showQuotas()
            BUTTON_TRIM -> trim()
            BUTTON_ORPHANS -> deleteOrphans()
            BUTTON_DELETE_ALL -> deleteAll()
            TOGGLE_PUBLIC -> {
                InuConfig.ARCHIVE_MEDIA_PUBLIC.toggle()
                listView?.adapter?.update(true)
            }
        }
    }

    companion object {
        private val BUTTON_FILES = InuUtils.generateId()
        private val BUTTON_QUOTA = InuUtils.generateId()
        private val BUTTON_TRIM = InuUtils.generateId()
        private val BUTTON_ORPHANS = InuUtils.generateId()
        private val BUTTON_DELETE_ALL = InuUtils.generateId()
        private val TOGGLE_PUBLIC = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "archive-limits",
            titleRes = R.string.InuArchiveAttachments,
            iconRes = R.drawable.entiny_saved_messages,
            factory = ::ArchiveLimitsActivity,
            parentTitleRes = R.string.InuRootPrivacy,
            autoCollect = false,
            entries = listOf(
                SearchRegistry.Entry("archive-files", R.string.InuCacheMediaCategory, BUTTON_FILES),
                SearchRegistry.Entry("archive-quota", R.string.InuArchiveQuota, BUTTON_QUOTA),
                SearchRegistry.Entry("archive-media-public", R.string.InuArchiveMediaPublic, TOGGLE_PUBLIC),
                SearchRegistry.Entry("archive-orphans", R.string.InuArchiveOrphans, BUTTON_ORPHANS),
                SearchRegistry.Entry("archive-delete-all", R.string.InuArchiveDeleteAll, BUTTON_DELETE_ALL),
            ),
        )
    }
}
