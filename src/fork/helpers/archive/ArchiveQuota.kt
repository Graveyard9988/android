package desu.inugram.helpers.archive

import desu.inugram.InuHooks
import desu.inugram.InuConfig
import desu.inugram.helpers.exec
import java.io.File
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserConfig

// entiny: per account; the oldest attachments go first, the message rows and their text stay
object ArchiveQuota {
    private const val PAGE = 100
    private val scheduled = HashMap<Int, Long>()
    private val OPTIONS_GB = intArrayOf(0, 1, 2, 5)

    fun options(): IntArray = OPTIONS_GB

    fun limitBytes(): Long = InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value.toLong() * 1024L * 1024L * 1024L

    @JvmStatic
    fun schedule(account: Int) = schedule(account, InuHooks.slotGeneration(account))

    internal fun schedule(account: Int, generation: Long) {
        if (limitBytes() <= 0) return
        val userId = UserConfig.getInstance(account).clientUserId
        if (userId == 0L || !InuHooks.isCurrentSlot(account, generation)) return
        synchronized(scheduled) {
            if (scheduled[account] == generation) return
            scheduled[account] = generation
        }
        // entiny: earlier copies have queued their DB updates before this scan can see their final names
        ArchiveMediaHelper.postMediaWork {
            val copies = if (InuHooks.isCurrentSlot(account, generation)) {
                ArchiveMediaHelper.scanSavedCopies(userId).files
            } else emptyList()
            val storage = MessagesStorage.getInstance(account)
            storage.storageQueue.postRunnable {
                synchronized(scheduled) {
                    if (scheduled[account] == generation) scheduled.remove(account)
                }
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                storage.database?.let { enforce(account, generation, userId, it, copies) }
            }
        }
    }

    private class Row(val edit: Boolean, val key: Long, val dialogId: Long, val msgId: Int, val path: String)

    private fun enforce(account: Int, generation: Long, userId: Long, db: SQLiteDatabase, copies: List<File>) {
        fun isCurrent() = InuHooks.isCurrentSlot(account, generation) &&
            UserConfig.getInstance(account).clientUserId == userId

        val limit = limitBytes()
        if (limit <= 0 || !isCurrent()) return
        val paths = ArchiveStore.savedMediaPaths(db)
        val linked = paths.mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }.toHashSet()
        val copyPaths = copies.mapTo(HashSet()) { it.path }
        var total = copies.sumOf(File::length) + linked.asSequence()
            .filter { it !in copyPaths }
            .map(::File)
            .filter(ArchiveMediaHelper::isTelegramMediaFile)
            .sumOf(File::length)
        if (total <= limit) return
        val orphans = copies.asSequence().filter { it.path !in linked && ArchiveMediaHelper.isStaleOrFinal(it) }
            .map { it to it.lastModified() }.sortedBy { it.second }
        for ((file, _) in orphans) {
            if (!isCurrent()) return
            val size = file.length()
            if (ArchiveMediaHelper.deleteManagedCopy(userId, file)) total -= size
            if (total <= limit) return
        }
        var freed = false
        var skipped = 0
        while (total > limit) {
            if (!isCurrent()) return
            val rows = oldest(db, skipped)
            if (rows.isEmpty()) break
            for (row in rows) {
                val file = File(row.path)
                if (!file.isFile || !ArchiveMediaHelper.isOwnedCopy(userId, file) && !ArchiveMediaHelper.isTelegramMediaFile(file)) {
                    skipped++
                    continue
                }
                if (!isCurrent()) return
                detach(db, row)
                freed = true
                if (!ArchiveStore.isMediaReferenced(db, row.path)) {
                    val size = file.length()
                    if (!isCurrent()) return
                    ArchiveMediaHelper.deleteSavedMediaFile(file)
                    if (!file.exists()) total -= size
                }
                if (total <= limit) break
            }
        }
        if (!freed || !isCurrent()) return
        KeptMedia.release(account, db)
        AndroidUtilities.runOnUIThread {
            if (isCurrent()) ArchiveCache.invalidateMediaCache(account)
        }
    }

    private fun oldest(db: SQLiteDatabase, skipped: Int): List<Row> {
        val rows = ArrayList<Row>()
        val cursor = db.queryFinalized(
            "SELECT 0, rowid, dialog_id, msg_id, media_path, deleted_at AS t FROM inu_deleted_messages WHERE media_path IS NOT NULL AND media_path != ''" +
                " UNION ALL SELECT 1, rowid, dialog_id, msg_id, media_path, COALESCE(archived_at, date) AS t FROM inu_edit_history WHERE media_path IS NOT NULL AND media_path != ''" +
                " ORDER BY t LIMIT $PAGE OFFSET $skipped"
        )
        try {
            while (cursor.next()) {
                rows.add(Row(cursor.intValue(0) == 1, cursor.longValue(1), cursor.longValue(2), cursor.intValue(3), cursor.stringValue(4)))
            }
        } finally {
            cursor.dispose()
        }
        return rows
    }

    // entiny: no task and an empty path mean removed on purpose, so a restart does not fetch it again
    private fun detach(db: SQLiteDatabase, row: Row) {
        if (row.edit) {
            db.exec("UPDATE inu_edit_history SET media_path = NULL WHERE rowid = ${row.key}")
            return
        }
        db.exec("UPDATE inu_deleted_messages SET media_path = NULL WHERE rowid = ${row.key}")
        ArchiveStore.deleteMediaTask(db, row.dialogId, row.msgId)
        db.exec("DELETE FROM inu_kept_media WHERE dialog_id = ${row.dialogId} AND msg_id = ${row.msgId}")
    }
}
