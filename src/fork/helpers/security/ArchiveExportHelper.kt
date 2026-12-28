package desu.inugram.helpers.security

import desu.inugram.helpers.archive.ArchiveDatabase
import desu.inugram.helpers.archive.ArchiveFiles
import desu.inugram.helpers.archive.ArchiveStore
import desu.inugram.helpers.archive.AyuBundle
import desu.inugram.helpers.archive.AyuExport
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object ArchiveExportHelper {
    private const val PREFIX = "entinygram-archive-"

    private val stampFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    }

    fun export(fragment: BaseFragment, ayu: Boolean = false) {
        val activity = fragment.parentActivity ?: return
        val filesDir = activity.filesDir
        val account = fragment.currentAccount
        val progress = AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER, fragment.resourceProvider)
        progress.setCanCancel(false)
        progress.show()
        // entiny: the media queue, so no file moves or goes away while it is packed
        ArchiveFiles.post {
            val result = runCatching { write(filesDir, account, ayu) }.onFailure { FileLog.e(it) }
            AndroidUtilities.runOnUIThread {
                runCatching { progress.dismiss() }
                finish(fragment, result.getOrNull()?.first, result.getOrNull()?.second ?: 0, result.isFailure)
            }
        }
    }

    private fun write(filesDir: File, account: Int, ayu: Boolean): Pair<File, Int>? {
        val dir = File(filesDir, "cache/inu_share_once")
        if (!dir.exists()) dir.mkdirs()
        // entiny: an export with media is large, older ones do not stay
        dir.listFiles { file -> file.name.startsWith(PREFIX) }?.forEach { it.delete() }
        val stamp = stampFormat.get()!!.format(Date())
        val suffix = if (ayu) "-ayu" else ""
        val target = File(dir, "$PREFIX$stamp$suffix.zip")
        val index = File.createTempFile("archive-", ".tmp", ApplicationLoader.applicationContext.cacheDir)
        val entryName = if (ayu) AyuBundle.DATABASE else ArchiveFiles.EXPORT_INDEX
        val files = LinkedHashMap<String, String>()
        try {
            val count = ArchiveDatabase.read(account) { archive ->
                if (ayu) ArchiveStore.writeAyu(archive, index, files)
                else index.bufferedWriter().use { ArchiveStore.writeArchiveJson(archive, it, files) }
            } ?: return null
            var entries = 1
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(entryName))
                index.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                // entiny: media is compressed already
                zip.setLevel(Deflater.NO_COMPRESSION)
                files.values.forEachIndexed { i, path ->
                    val source = File(path).takeIf { it.isFile } ?: return@forEachIndexed
                    zip.putNextEntry(ZipEntry(if (ayu) AyuExport.attachment(i, path) else "files/$i"))
                    source.inputStream().use { it.copyTo(zip) }
                    entries++
                }
            }
            // entiny: an export past the zip limits must fail here, not at the import that needs it
            ZipFile(target).use { check(it.size() == entries && it.getEntry(entryName) != null) }
            return target to count
        } catch (e: Throwable) {
            target.delete()
            throw e
        } finally {
            index.delete()
        }
    }

    private fun finish(fragment: BaseFragment, file: File?, count: Int, failed: Boolean) {
        val activity = fragment.parentActivity ?: return
        if (file == null || count == 0) {
            file?.delete()
            val text = LocaleController.getString(if (failed) R.string.ErrorOccurred else R.string.InuExportArchiveEmpty)
            BulletinFactory.of(fragment).createErrorBulletin(text).show()
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(activity.contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(send, LocaleController.getString(R.string.ShareFile)))
        }.onFailure {
            BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred)).show()
        }
    }
}
