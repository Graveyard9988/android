package desu.inugram.helpers.security

import desu.inugram.helpers.archive.Archive
import desu.inugram.helpers.archive.ArchiveDatabase
import desu.inugram.helpers.archive.ArchiveStore
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ArchiveExportHelper {
    private val stampFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    }

    fun export(fragment: BaseFragment) {
        val filesDir = fragment.parentActivity?.filesDir ?: return
        val storage = MessagesStorage.getInstance(fragment.currentAccount)
        storage.storageQueue.postRunnable {
            val result = runCatching { ArchiveDatabase.read(fragment.currentAccount) { write(filesDir, it) } }.onFailure { FileLog.e(it) }
            AndroidUtilities.runOnUIThread { finish(fragment, result.getOrNull()?.first, result.getOrNull()?.second ?: 0, result.isFailure) }
        }
    }

    private fun write(filesDir: File, archive: Archive): Pair<File, Int> {
        val dir = File(filesDir, "cache/inu_share_once")
        if (!dir.exists()) dir.mkdirs()
        val stamp = stampFormat.get()!!.format(Date())
        val target = File(dir, "entinygram-archive-$stamp.json")
        val count = target.bufferedWriter().use { ArchiveStore.writeArchiveJson(archive, it) }
        return target to count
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
                type = "application/json"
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
