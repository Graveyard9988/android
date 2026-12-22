package desu.inugram.helpers.archive

import android.content.Context
import java.io.File
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.Cells.CheckBoxCell

// entiny: signing out keeps the archive unless it was asked to go; the marker file finishes an erase the process did not survive
object ArchiveErase {
    private const val MARKER = "erase-"

    private fun marker(userId: Long) = File(ArchiveDatabase.folder, "$MARKER$userId")

    internal fun isRequested(userId: Long): Boolean = marker(userId).exists()

    @JvmStatic
    fun logoutOption(context: Context): CheckBoxCell? {
        if (!ArchiveDatabase.exists()) return null
        return CheckBoxCell(context, CheckBoxCell.TYPE_CHECK_BOX_DEFAULT).apply {
            setText(LocaleController.getString(R.string.InuLogoutEraseArchive), "", false, false)
            setMultiline(true)
            setPadding(AndroidUtilities.dp(8f), 0, AndroidUtilities.dp(8f), 0)
            setOnClickListener { setChecked(!isChecked, true) }
        }
    }

    @JvmStatic
    fun onLogout(account: Int, option: CheckBoxCell?) {
        if (option?.isChecked == true) request(account)
    }

    // entiny: called before performLogout, while the slot still belongs to the user
    internal fun request(account: Int) {
        val userId = UserConfig.getInstance(account).clientUserId
        if (userId == 0L) return
        runCatching {
            ArchiveDatabase.folder.mkdirs()
            marker(userId).createNewFile()
        }.onFailure { FileLog.e(it) }
        MessagesStorage.getInstance(account).storageQueue.postRunnable {
            erase(account, userId)
            ArchiveDatabase.unbind(account)
        }
    }

    internal fun resume(account: Int, userId: Long) {
        for (name in ArchiveDatabase.folder.list().orEmpty()) {
            if (!name.startsWith(MARKER)) continue
            val marked = name.removePrefix(MARKER).toLongOrNull() ?: continue
            if (marked == userId) erase(account, marked)
            else if ((0 until UserConfig.MAX_ACCOUNT_COUNT).none { ArchiveDatabase.signedInUser(it) == marked }) erase(-1, marked)
        }
    }

    private fun erase(account: Int, userId: Long) {
        try {
            if (ArchiveDatabase.exists()) ArchiveDatabase.use { db -> ArchiveStore.eraseUser(Archive(account, userId, db)) }
            ArchiveImport.forget(account, userId)
            ArchiveDatabase.dropDamaged()
            ArchiveDatabase.compact()
        } catch (e: Throwable) {
            FileLog.e("Archive was not erased", e)
            return
        }
        ArchiveMediaHelper.postMediaWork {
            ArchiveMediaHelper.forEachCopy(userId) { file, _ -> file.delete() }
            ArchiveQuota.forgetUsage(userId)
            marker(userId).delete()
        }
    }
}
