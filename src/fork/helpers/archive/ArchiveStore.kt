package desu.inugram.helpers.archive

import android.util.Log
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.archive.EditHistoryHelper.EditEntry
import desu.inugram.helpers.exec
import desu.inugram.helpers.readList
import desu.inugram.helpers.savepoint
import desu.inugram.helpers.sqlIdBatches
import desu.inugram.helpers.useCursor
import java.io.File
import org.telegram.SQLite.SQLiteCursor
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.MessageObject
import org.telegram.tgnet.NativeByteBuffer
import org.telegram.tgnet.TLRPC

object ArchiveStore {
    fun clearEditHistory(db: SQLiteDatabase, dialogIds: Collection<Long>? = null) {
        val paths = ArrayList<String>()
        for ((where, args) in dialogFilters(dialogIds)) {
            paths.addAll(collectMediaPaths(db, "inu_edit_history", where, args))
            db.exec("DELETE FROM inu_edit_history WHERE $where", *args.toTypedArray())
        }
        deleteUnreferencedMediaFiles(db, paths)
    }

    // entiny: a removed attachment drops its pending task and its protection too, so a restart does not bring it back
    fun detachMediaPaths(db: SQLiteDatabase, paths: Collection<String>) = db.savepoint {
        paths.chunked(250) { batch ->
            val args = batch.toTypedArray()
            val filter = "media_path IN (${batch.joinToString(",") { "?" }})"
            for (table in arrayOf("inu_archive_media_tasks", "inu_kept_media")) {
                db.exec("DELETE FROM $table WHERE (dialog_id, msg_id) IN (SELECT dialog_id, msg_id FROM inu_deleted_messages WHERE $filter)", *args)
            }
            for (table in arrayOf("inu_deleted_messages", "inu_edit_history")) {
                db.exec("UPDATE $table SET media_path = NULL WHERE $filter", *args)
            }
        }
    }

    fun putMediaTask(db: SQLiteDatabase, dialogId: Long, msgId: Int) {
        db.exec("INSERT OR IGNORE INTO inu_archive_media_tasks(dialog_id, msg_id, attempts) VALUES($dialogId, $msgId, 0)")
    }

    fun hasMediaTask(db: SQLiteDatabase, dialogId: Long, msgId: Int): Boolean =
        db.executeInt("SELECT 1 FROM inu_archive_media_tasks WHERE dialog_id = ? AND msg_id = ?", dialogId, msgId) == 1

    fun deleteMediaTask(db: SQLiteDatabase, dialogId: Long, msgId: Int) {
        db.exec("DELETE FROM inu_archive_media_tasks WHERE dialog_id = $dialogId AND msg_id = $msgId")
    }

    fun skipMediaTask(db: SQLiteDatabase, dialogId: Long, msgId: Int): Boolean {
        if (!hasMediaTask(db, dialogId, msgId)) return false
        val unsaved = deletedMessageMediaPath(db, dialogId, msgId) == null
        if (unsaved) deleteKeptMedia(db, dialogId, msgId)
        deleteMediaTask(db, dialogId, msgId)
        return unsaved
    }

    fun deleteKeptMedia(db: SQLiteDatabase, dialogId: Long, msgId: Int) {
        db.exec("DELETE FROM inu_kept_media WHERE dialog_id = ? AND msg_id = ?", dialogId, msgId)
    }

    fun bumpMediaTask(db: SQLiteDatabase, dialogId: Long, msgId: Int) {
        db.exec("UPDATE inu_archive_media_tasks SET attempts = attempts + 1 WHERE dialog_id = $dialogId AND msg_id = $msgId")
    }

    class MediaTask(val rowId: Long, val dialogId: Long, val msgId: Int, val attempts: Int, val mediaPath: String?, val message: TLRPC.Message?)

    fun loadMediaTasks(db: SQLiteDatabase, limit: Int, afterRowId: Long): List<MediaTask> =
        db.readList(
            "SELECT t.dialog_id, t.msg_id, t.attempts, d.media_path, d.message, t.rowid FROM inu_archive_media_tasks t " +
                "LEFT JOIN inu_deleted_messages d ON d.dialog_id = t.dialog_id AND d.msg_id = t.msg_id " +
                "WHERE t.rowid > ? ORDER BY t.rowid LIMIT ?", afterRowId, limit,
        ) { c -> MediaTask(c.longValue(5), c.longValue(0), c.intValue(1), c.intValue(2), c.stringValue(3), readMessageBlob(c, 4)) }

    fun saveDeletedMessage(db: SQLiteDatabase, dialogId: Long, msgId: Int, fromId: Long, text: String, date: Int, deletedAt: Int, mediaPath: String?, message: TLRPC.Message) {
        val query = db.executeFast(
            "INSERT OR REPLACE INTO inu_deleted_messages(dialog_id, msg_id, from_id, text, date, deleted_at, media_path, message) " +
                "SELECT ?1, ?2, COALESCE(NULLIF(?3, 0), d.from_id, 0), COALESCE(NULLIF(?4, ''), d.text, ''), " +
                "COALESCE(d.date, ?5), COALESCE(d.deleted_at, ?6), COALESCE(?7, d.media_path), COALESCE(?8, d.message) " +
                "FROM (SELECT 1) LEFT JOIN inu_deleted_messages d ON d.dialog_id = ?1 AND d.msg_id = ?2"
        )
        try {
            query.bindLong(1, dialogId)
            query.bindInteger(2, msgId)
            query.bindLong(3, fromId)
            query.bindString(4, text)
            query.bindInteger(5, if (date > 0) date else deletedAt)
            query.bindInteger(6, deletedAt)
            if (mediaPath != null) query.bindString(7, mediaPath) else query.bindNull(7)
            query.bindTlObject(8, message)
            query.step()
        } finally {
            query.dispose()
        }
    }

    fun deletedMessageMediaPath(db: SQLiteDatabase, dialogId: Long, msgId: Int): String? =
        db.queryFinalized("SELECT media_path FROM inu_deleted_messages WHERE dialog_id = ? AND msg_id = ?", dialogId, msgId)
            .useCursor { if (it.next()) it.stringValue(0)?.takeIf(String::isNotBlank) else null }

    fun clearDeletedMessageMediaPath(db: SQLiteDatabase, dialogId: Long, msgId: Int) {
        db.exec("UPDATE inu_deleted_messages SET media_path = NULL WHERE dialog_id = ? AND msg_id = ?", dialogId, msgId)
    }

    fun isDeletedMessageArchived(db: SQLiteDatabase, dialogId: Long, msgId: Int): Boolean =
        db.executeInt("SELECT 1 FROM inu_deleted_messages WHERE dialog_id = ? AND msg_id = ?", dialogId, msgId) == 1

    fun loadMessagesForArchive(db: SQLiteDatabase, dialogId: Long, mids: Collection<Int>): Map<Int, TLRPC.Message> {
        val result = storedMessages(db, dialogId, mids)
        val missing = mids.filter { it !in result }
        for (batch in missing.sqlIdBatches()) {
            db.queryFinalized("SELECT msg_id, message FROM inu_deleted_messages WHERE dialog_id = ? AND msg_id IN (${batch.joinToString(",") { "?" }}) AND message IS NOT NULL", dialogId, *batch.toTypedArray()).useCursor { c ->
                while (c.next()) readMessageBlob(c, 1)?.let { result[c.intValue(0)] = it }
            }
        }
        return result
    }

    fun storedMessages(db: SQLiteDatabase, dialogId: Long, mids: Collection<Int>): HashMap<Int, TLRPC.Message> {
        val result = HashMap<Int, TLRPC.Message>()
        if (mids.isEmpty()) return result
        for (batch in mids.sqlIdBatches()) {
            db.queryFinalized("SELECT mid, data, send_state FROM messages_v2 WHERE uid = ? AND mid IN (${batch.joinToString(",") { "?" }})", dialogId, *batch.toTypedArray()).useCursor { cursor ->
                while (cursor.next()) {
                    val mid = cursor.intValue(0)
                    readTl(cursor, 1) { data ->
                        TLRPC.Message.TLdeserialize(data, data.readInt32(false), false)?.also { it.readAttachPath(data, 0) }
                    }?.let {
                        it.id = mid
                        it.dialog_id = dialogId
                        if (cursor.intValue(2) == MessageObject.MESSAGE_SEND_STATE_EDITING) it.send_state = MessageObject.MESSAGE_SEND_STATE_EDITING
                        result[mid] = it
                    }
                }
            }
        }
        return result
    }

    fun cachedNewsMessages(db: SQLiteDatabase, dialogId: Long, mids: Collection<Int>): Map<Int, TLRPC.Message> {
        if (mids.isEmpty()) return emptyMap()
        val result = HashMap<Int, TLRPC.Message>()
        for (batch in mids.sqlIdBatches()) {
            db.queryFinalized(
                "SELECT mid, data FROM news_feed_messages WHERE uid = ? AND mid IN (${batch.joinToString(",") { "?" }}) ORDER BY date DESC, feed_type DESC",
                dialogId, *batch.toTypedArray(),
            ).useCursor { cursor ->
                while (cursor.next()) {
                    val mid = cursor.intValue(0)
                    if (mid in result) continue
                    val message = readMessageBlob(cursor, 1) ?: continue
                    if (message is TLRPC.TL_messageEmpty || message.id != mid || MessageObject.getDialogId(message) != dialogId) continue
                    result[mid] = message
                }
            }
        }
        return result
    }

    private fun readMessageBlob(cursor: SQLiteCursor, column: Int): TLRPC.Message? =
        readTl(cursor, column) { data -> TLRPC.Message.TLdeserialize(data, data.readInt32(false), false) }

    internal class IndexRow(val dialogId: Long, val msgId: Int, val date: Long, val path: String?)

    internal fun readIndexPage(db: SQLiteDatabase, edits: Boolean, dialogId: Long, msgId: Int, limit: Int): List<IndexRow> {
        val select = if (edits) "SELECT DISTINCT dialog_id, msg_id FROM inu_edit_history"
            else "SELECT dialog_id, msg_id, COALESCE(deleted_at, date), media_path FROM inu_deleted_messages"
        return db.readList(
            "$select WHERE (dialog_id, msg_id) > (?, ?) ORDER BY dialog_id, msg_id LIMIT ?", dialogId, msgId, limit,
        ) { c -> IndexRow(c.longValue(0), c.intValue(1), if (edits) 0L else c.longValue(2), if (edits) null else c.stringValue(3)) }
    }

    fun writeArchiveJson(db: SQLiteDatabase, out: java.io.Writer): Int {
        var count = 0
        fun q(s: String?): String = if (s == null) "null" else org.json.JSONObject.quote(s)
        out.write("{\n\"deleted\": [")
        fun writeRows(table: String, authors: Boolean) {
            val columns = if (authors) "dialog_id, msg_id, date, text, media_path, from_id" else "dialog_id, msg_id, date, text, media_path"
            db.queryFinalized("SELECT $columns FROM $table ORDER BY date ASC").useCursor { c ->
                var first = true
                while (c.next()) {
                    if (!first) out.write(",")
                    first = false
                    count++
                    val from = if (authors) "\"from_id\":${c.longValue(5)}," else ""
                    out.write("\n{\"dialog_id\":${c.longValue(0)},\"msg_id\":${c.intValue(1)},${from}\"date\":${c.intValue(2)},\"text\":${q(c.stringValue(3))},\"media_path\":${q(c.stringValue(4))}}")
                }
            }
        }
        writeRows("inu_deleted_messages", true)
        out.write("\n],\n\"edits\": [")
        writeRows("inu_edit_history", false)
        out.write("\n]\n}\n")
        return count
    }

    data class MessageSearchResult(val dialogId: Long, val msgId: Int, val text: String, val date: Int, val isEdit: Boolean)
    internal data class PageKey(val date: Long = Long.MAX_VALUE, val id: Long = Long.MAX_VALUE)

    internal fun deletedMessagesInDialog(db: SQLiteDatabase, dialogId: Long, before: PageKey, limit: Int): List<EditEntry> {
        val rows = db.readList(
            "SELECT msg_id, text, date, media_path, from_id, message FROM inu_deleted_messages " +
                "WHERE dialog_id = ? AND (date, msg_id) < (?, ?) ORDER BY date DESC, msg_id DESC LIMIT ?",
            dialogId, before.date, before.id, limit,
        ) { c ->
            EditEntry(c.longValue(2), c.stringValue(1).orEmpty(), c.stringValue(3), originalMessageId = c.intValue(0),
                fromId = c.longValue(4), message = readMessageBlob(c, 5))
        }
        val missing = rows.mapNotNull { if (it.message == null) it.originalMessageId else null }
        if (missing.isEmpty()) return rows
        val live = runCatching { storedMessages(db, dialogId, missing) }.getOrElse { return rows }
        return rows.map { row -> live[row.originalMessageId]?.let { row.copy(message = it) } ?: row }
    }

    // entiny: sqlite LIKE ignores case for latin letters only, so the text is matched here
    fun searchArchive(db: SQLiteDatabase, query: String, edits: Boolean, limit: Int = 100): List<MessageSearchResult> {
        val table = if (edits) "inu_edit_history" else "inu_deleted_messages"
        val list = ArrayList<MessageSearchResult>()
        db.queryFinalized("SELECT dialog_id, msg_id, text, date FROM $table ORDER BY date DESC").useCursor { cursor ->
            while (list.size < limit && cursor.next()) {
                val text = cursor.stringValue(2) ?: continue
                if (text.contains(query, ignoreCase = true)) {
                    list.add(MessageSearchResult(cursor.longValue(0), cursor.intValue(1), text, cursor.intValue(3), edits))
                }
            }
        }
        return list
    }

    internal fun hasEditHistory(db: SQLiteDatabase, dialogId: Long, msgId: Int): Boolean =
        db.executeInt("SELECT 1 FROM inu_edit_history WHERE dialog_id = ? AND msg_id = ? LIMIT 1", dialogId, msgId) == 1

    internal fun saveEditHistory(db: SQLiteDatabase, dialogId: Long, msgId: Int, entry: EditEntry, needId: Boolean): Long {
        val date = entry.timestamp.toInt()
        val saved = db.readList("SELECT date, text, media FROM inu_edit_history WHERE dialog_id = ? AND msg_id = ? AND date = ?", dialogId, msgId, date) { c ->
            EditEntry(c.longValue(0), c.stringValue(1).orEmpty(), media = readTl(c, 2) { data -> TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false) })
        }
        if (saved.any { EditHistoryHelper.sameRevision(it, entry) }) return 0L
        val query = db.executeFast(
            "INSERT INTO inu_edit_history(dialog_id, msg_id, text, date, entities, media, archived_at, from_id) VALUES(?, ?, ?, ?, ?, ?, ?, ?)" +
                (if (needId) " RETURNING id" else "")
        )
        try {
            query.bindLong(1, dialogId)
            query.bindInteger(2, msgId)
            query.bindString(3, entry.text)
            query.bindInteger(4, date)
            if (entry.entities.isNullOrEmpty()) query.bindNull(5) else query.bindTlObject(5, TLRPC.TL_textWithEntities().apply {
                text = entry.text
                entities = entry.entities
            })
            if (entry.media == null) query.bindNull(6) else query.bindTlObject(6, entry.media)
            query.bindLong(7, System.currentTimeMillis() / 1000L)
            query.bindLong(8, entry.fromId)
            if (needId) {
                val cursor = SQLiteCursor(query)
                return if (cursor.next()) cursor.longValue(0) else 0L
            }
            query.step()
            return 0L
        } finally {
            query.dispose()
        }
    }

    fun cloneMedia(media: TLRPC.MessageMedia?): TLRPC.MessageMedia? =
        media?.takeUnless { it is TLRPC.TL_messageMediaEmpty }?.let { InuUtils.cloneTLObject(it, TLRPC.MessageMedia::TLdeserialize) }

    private fun <T> readTl(cursor: SQLiteCursor, column: Int, reader: (NativeByteBuffer) -> T?): T? {
        if (cursor.isNull(column)) return null
        val data = try {
            cursor.byteBufferValue(column)
        } catch (e: Throwable) {
            null
        } ?: return null
        return try {
            reader(data)
        } catch (e: Throwable) {
            Log.e("InuDatabaseHelper", "readTl failed", e)
            null
        } finally {
            data.reuse()
        }
    }

    // entiny: the first revision orders the whole block, even when other messages were edited between its versions.
    internal fun editMessageIds(db: SQLiteDatabase, dialogId: Long, before: PageKey, limit: Int): List<Int> =
        db.readList(
            "SELECT e.msg_id FROM inu_edit_history e WHERE e.dialog_id = ? AND (e.date, e.id) < (?, ?) " +
                "AND e.id = (SELECT id FROM inu_edit_history WHERE dialog_id = e.dialog_id AND msg_id = e.msg_id ORDER BY date, id LIMIT 1) " +
                "ORDER BY e.date DESC, e.id DESC LIMIT ?", dialogId, before.date, before.id, limit,
        ) { it.intValue(0) }

    internal fun loadEditHistory(db: SQLiteDatabase, dialogId: Long, ids: List<Int>): List<EditEntry> {
        val batches = ids.sqlIdBatches()
        val entries = batches.flatMap { batch -> readEditBatch(db, dialogId, batch) }
        return if (batches.size <= 1) entries else entries.sortedWith(compareBy({ it.timestamp }, { it.rowId }))
    }

    private fun readEditBatch(db: SQLiteDatabase, dialogId: Long, ids: List<Int>): List<EditEntry> =
        db.readList(
            "SELECT date, text, media_path, entities, media, id, msg_id, from_id FROM inu_edit_history " +
                "WHERE dialog_id = ? AND msg_id IN (${ids.joinToString(",") { "?" }}) ORDER BY date, id", dialogId, *ids.toTypedArray(),
        ) { c ->
            EditEntry(
                c.longValue(0), c.stringValue(1).orEmpty(), c.stringValue(2),
                readTl(c, 3) { data -> TLRPC.TL_textWithEntities.TLdeserialize(data, data.readInt32(false), false)?.entities },
                readTl(c, 4) { data -> TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false) },
                originalMessageId = c.intValue(6), fromId = c.longValue(7), rowId = c.longValue(5),
            )
        }

    fun deleteEditHistoryRevision(db: SQLiteDatabase, dialogId: Long, msgId: Int, rowId: Long) {
        val mediaPaths = collectMediaPaths(db, "inu_edit_history", "dialog_id = ? AND msg_id = ? AND id = ?", listOf(dialogId, msgId, rowId))
        db.exec("DELETE FROM inu_edit_history WHERE dialog_id = ? AND msg_id = ? AND id = ?", dialogId, msgId, rowId)
        deleteUnreferencedMediaFiles(db, mediaPaths)
    }

    private fun SQLiteCursor.messageIdsByDialog(): Map<Long, List<Int>> = useCursor { c ->
        val ids = HashMap<Long, MutableList<Int>>()
        while (c.next()) ids.getOrPut(c.longValue(0)) { ArrayList() }.add(c.intValue(1))
        ids
    }

    fun expiredDeletedMessageIds(db: SQLiteDatabase, cutoffUnixSec: Long, limit: Int): Map<Long, List<Int>> =
        db.queryFinalized(
            "SELECT dialog_id, msg_id FROM inu_deleted_messages WHERE deleted_at > 0 AND deleted_at < ? ORDER BY deleted_at, rowid LIMIT ?",
            cutoffUnixSec, limit,
        ).messageIdsByDialog()

    fun pruneEditHistory(db: SQLiteDatabase, cutoffUnixSec: Long, limit: Int): Int {
        val rows = db.readList(
            "SELECT id, media_path FROM inu_edit_history WHERE archived_at > 0 AND archived_at < ? ORDER BY archived_at, id LIMIT ?",
            cutoffUnixSec, limit,
        ) { it.longValue(0) to it.stringValue(1) }
        if (rows.isEmpty()) return 0
        for (batch in rows.map { it.first }.sqlIdBatches()) {
            db.exec("DELETE FROM inu_edit_history WHERE id IN (${batch.joinToString(",") { "?" }})", *batch.toTypedArray())
        }
        deleteUnreferencedMediaFiles(db, rows.mapNotNull { it.second })
        return rows.size
    }

    internal class DialogSummary(val dialogId: Long, val count: Int, val lastDate: Long, val preview: String, val latestFromId: Long)

    internal fun dialogs(db: SQLiteDatabase, edited: Boolean): List<DialogSummary> {
        val table = if (edited) "inu_edit_history" else "inu_deleted_messages"
        val timeColumn = if (edited) "COALESCE(archived_at, date)" else "COALESCE(deleted_at, date)"
        val tieColumn = if (edited) "id" else "msg_id"
        val blobColumn = if (edited) "latest.media" else "latest.message"
        val fromColumn = if (edited) "0" else "latest.from_id"
        return db.readList(
            "SELECT stats.dialog_id, stats.count, stats.last_date, latest.text, $blobColumn, $fromColumn " +
                "FROM (SELECT dialog_id, COUNT(*) AS count, MAX($timeColumn) AS last_date " +
                "FROM $table GROUP BY dialog_id) stats LEFT JOIN $table latest ON latest.rowid = " +
                "(SELECT rowid FROM $table WHERE dialog_id = stats.dialog_id ORDER BY date DESC, $tieColumn DESC LIMIT 1) " +
                "ORDER BY stats.dialog_id",
        ) { cursor ->
            val text = cursor.stringValue(3).orEmpty().ifBlank {
                val media = if (edited) {
                    readTl(cursor, 4) { data -> TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false) }
                } else readMessageBlob(cursor, 4)?.media
                DeletedMessagesHelper.mediaLabel(media)
            }
            DialogSummary(cursor.longValue(0), cursor.intValue(1), cursor.longValue(2), text, cursor.longValue(5))
        }
    }

    fun clearDeletedMessages(db: SQLiteDatabase, dialogIds: Collection<Long>? = null, includeHistory: Boolean = true) {
        val mediaPaths = ArrayList<String>()
        for ((where, args) in dialogFilters(dialogIds)) {
            mediaPaths.addAll(collectMediaPaths(db, "inu_deleted_messages", where, args))
            if (includeHistory) mediaPaths.addAll(collectMediaPaths(db, "inu_edit_history", where, args))
            db.exec("DELETE FROM inu_deleted_messages WHERE $where", *args.toTypedArray())
            db.exec("DELETE FROM inu_archive_media_tasks WHERE $where", *args.toTypedArray())
            db.exec("DELETE FROM inu_kept_media WHERE $where", *args.toTypedArray())
            if (includeHistory) db.exec("DELETE FROM inu_edit_history WHERE $where", *args.toTypedArray())
        }
        deleteUnreferencedMediaFiles(db, mediaPaths)
    }

    // Null selects every dialog. An empty selection produces no statements.
    private fun dialogFilters(ids: Collection<Long>?): List<Pair<String, List<Long>>> =
        ids?.sqlIdBatches()?.map { batch ->
            "dialog_id IN (${batch.joinToString(",") { "?" }})" to batch
        } ?: listOf("1" to emptyList())

    private fun collectMediaPaths(db: SQLiteDatabase, table: String, where: String, args: List<Any> = emptyList()): List<String> = try {
        db.readList("SELECT DISTINCT media_path FROM $table WHERE media_path IS NOT NULL AND media_path != '' AND ($where)", *args.toTypedArray()) { it.stringValue(0) }
    } catch (e: Throwable) {
        Log.e("ArchiveStore", "mediaPaths failed", e)
        emptyList()
    }

    fun replaceSavedMediaPath(db: SQLiteDatabase, oldPath: String, newPath: String) = db.savepoint {
        for (table in arrayOf("inu_deleted_messages", "inu_edit_history")) {
            db.exec("UPDATE $table SET media_path = ? WHERE media_path = ?", newPath, oldPath)
        }
    }

    internal fun externalMediaPaths(db: SQLiteDatabase, excluded: List<File> = ArchiveMediaHelper.archiveRoots()): List<String> {
        val skip = excluded.indices.joinToString("") { " AND instr(media_path, ?${it + 1}) != 1" }
        val filter = "media_path IS NOT NULL AND media_path != ''$skip"
        return db.readList(
            "SELECT media_path FROM inu_deleted_messages WHERE $filter UNION SELECT media_path FROM inu_edit_history WHERE $filter",
            *excluded.map { it.absolutePath + File.separator }.toTypedArray(),
        ) { it.stringValue(0) }
    }

    fun mediaByAge(db: SQLiteDatabase): List<String> = db.readList(
        "SELECT media_path FROM (" +
            "SELECT media_path, deleted_at AS t FROM inu_deleted_messages WHERE media_path IS NOT NULL AND media_path != ''" +
            " UNION ALL SELECT media_path, COALESCE(archived_at, date) FROM inu_edit_history WHERE media_path IS NOT NULL AND media_path != ''" +
            ") GROUP BY media_path ORDER BY MAX(t), media_path"
    ) { it.stringValue(0) }

    fun isMediaReferenced(db: SQLiteDatabase, path: String): Boolean =
        db.executeInt(
            "SELECT 1 FROM inu_deleted_messages WHERE media_path = ? UNION ALL SELECT 1 FROM inu_edit_history WHERE media_path = ? LIMIT 1",
            path, path,
        ) == 1

    private fun deleteUnreferencedMediaFiles(db: SQLiteDatabase, paths: Collection<String>) {
        if (paths.isEmpty()) return
        val aliases = ArchiveMediaHelper.CopyAliases()
        val changed = HashSet<Long>()
        for (path in paths.distinct()) {
            val file = File(path)
            val owner = file.parentFile?.name?.removePrefix("account_")?.toLongOrNull() ?: continue
            runCatching {
                if (isMediaReferenced(db, path) || aliases[file]?.let { isMediaReferenced(db, it) } == true) return@runCatching
                if (ArchiveMediaHelper.deleteManagedCopy(owner, file)) changed.add(owner)
            }
        }
        if (changed.isNotEmpty()) ArchiveMediaHelper.postMediaWork { changed.forEach(ArchiveQuota::forgetUsage) }
    }

    fun getDeletedMessageIds(db: SQLiteDatabase, dialogIds: Collection<Long>? = null): Map<Long, List<Int>> =
        buildMap {
            for ((where, args) in dialogFilters(dialogIds)) {
                putAll(db.queryFinalized("SELECT dialog_id, msg_id FROM inu_deleted_messages WHERE $where", *args.toTypedArray()).messageIdsByDialog())
            }
        }

    fun deleteDeletedMessageEntries(db: SQLiteDatabase, dialogId: Long, mids: List<Int>) {
        if (mids.isEmpty()) return
        val mediaPaths = ArrayList<String>()
        for (batch in mids.sqlIdBatches()) {
            val where = "dialog_id = ? AND msg_id IN (${batch.joinToString(",") { "?" }})"
            val args = listOf<Any>(dialogId) + batch
            mediaPaths.addAll(collectMediaPaths(db, "inu_deleted_messages", where, args))
            for (table in arrayOf("inu_deleted_messages", "inu_archive_media_tasks", "inu_kept_media")) {
                db.exec("DELETE FROM $table WHERE $where", *args.toTypedArray())
            }
        }
        deleteUnreferencedMediaFiles(db, mediaPaths)
    }

    // entiny: delete directly from messages_v2 because markMessagesAsDeleted skips rows while save-deleted is enabled
    fun deleteSavedMessages(db: SQLiteDatabase, dialogId: Long, mids: List<Int>) {
        if (mids.isEmpty()) return
        for (batch in mids.sqlIdBatches()) {
            val idsStr = batch.joinToString(",") { "?" }
            db.exec("DELETE FROM messages_v2 WHERE uid = ? AND mid IN ($idsStr)", dialogId, *batch.toTypedArray())
            db.exec("DELETE FROM messages_topics WHERE uid = ? AND mid IN ($idsStr)", dialogId, *batch.toTypedArray())
        }
    }
}
