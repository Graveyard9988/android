package desu.inugram.helpers.archive

import android.util.Base64
import android.util.Log
import desu.inugram.helpers.InuDatabaseHelper.DialogCacheStat
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.archive.EditHistoryHelper.EditEntry
import desu.inugram.helpers.exec
import desu.inugram.helpers.readList
import desu.inugram.helpers.savepoint
import desu.inugram.helpers.sqlIdBatches
import desu.inugram.helpers.useCursor
import org.telegram.SQLite.SQLiteCursor
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.MessageObject
import org.telegram.tgnet.NativeByteBuffer
import org.telegram.tgnet.TLRPC

object ArchiveStore {
    fun clearEditHistory(archive: Archive, dialogIds: Collection<Long>? = null) {
        for ((where, args) in dialogFilters(archive, dialogIds)) erase(archive, "entiny_edits", where, args)
        ArchiveFiles.sweepSoon()
    }

    // entiny: a message of the tables that only protected files by name; attempts is null when no download was pending
    internal class LegacyMedia(
        val userId: Long, val dialogId: Long, val msgId: Int, val archived: Boolean, val fileKey: String?, val message: TLRPC.Message?,
        val deletedAt: Long, val attempts: Int?, val paths: List<String>,
    )

    internal fun legacyMedia(db: SQLiteDatabase, limit: Int): List<LegacyMedia> {
        val rows = db.readList(
            "SELECT t.user_id, t.dialog_id, t.msg_id, d.file_key, d.message, COALESCE(d.deleted_at, d.date, 0), m.attempts, d.msg_id FROM (" +
                "SELECT user_id, dialog_id, msg_id FROM entiny_kept_media UNION SELECT user_id, dialog_id, msg_id FROM entiny_media_tasks LIMIT ?) t " +
                "LEFT JOIN entiny_deleted d ON d.user_id = t.user_id AND d.dialog_id = t.dialog_id AND d.msg_id = t.msg_id " +
                "LEFT JOIN entiny_media_tasks m ON m.user_id = t.user_id AND m.dialog_id = t.dialog_id AND m.msg_id = t.msg_id", limit,
        ) { c ->
            LegacyMedia(
                c.longValue(0), c.longValue(1), c.intValue(2), !c.isNull(7), c.stringValue(3), readArchivedMessage(c, 4, c.longValue(1), c.intValue(2)),
                c.longValue(5), if (c.isNull(6)) null else c.intValue(6), emptyList(),
            )
        }
        if (rows.isEmpty()) return rows
        val pathsByKey = HashMap<Triple<Long, Long, Int>, MutableList<String>>()
        for (batch in rows.chunked(50)) {
            val predicate = batch.joinToString(" OR ") { "(user_id = ? AND dialog_id = ? AND msg_id = ?)" }
            val args = Array<Any>(batch.size * 3) { i ->
                val row = batch[i / 3]
                when (i % 3) {
                    0 -> row.userId
                    1 -> row.dialogId
                    else -> row.msgId
                }
            }
            db.queryFinalized(
                "SELECT user_id, dialog_id, msg_id, path FROM entiny_kept_media WHERE path IS NOT NULL AND ($predicate)",
                *args,
            ).useCursor { c ->
                while (c.next()) {
                    pathsByKey.getOrPut(Triple(c.longValue(0), c.longValue(1), c.intValue(2))) { ArrayList(2) }.add(c.stringValue(3))
                }
            }
        }
        return rows.map { row ->
            val paths = pathsByKey[Triple(row.userId, row.dialogId, row.msgId)] ?: return@map row
            LegacyMedia(row.userId, row.dialogId, row.msgId, row.archived, row.fileKey, row.message, row.deletedAt, row.attempts, paths)
        }
    }

    internal fun setFileKey(db: SQLiteDatabase, item: LegacyMedia, key: String) =
        db.exec("UPDATE entiny_deleted SET file_key = ? WHERE user_id = ? AND dialog_id = ? AND msg_id = ?", key, item.userId, item.dialogId, item.msgId)

    internal fun deleteLegacyMedia(db: SQLiteDatabase, item: LegacyMedia) {
        for (table in arrayOf("entiny_media_tasks", "entiny_kept_media")) {
            db.exec("DELETE FROM $table WHERE user_id = ? AND dialog_id = ? AND msg_id = ?", item.userId, item.dialogId, item.msgId)
        }
    }

    internal class PendingDownload(val key: String, val attempts: Int, val userId: Long, val message: TLRPC.Message?)

    internal fun pendingDownloads(db: SQLiteDatabase, after: String, limit: Int): List<PendingDownload> = db.readList(
        "SELECT f.key, f.attempts, d.user_id, d.message, d.dialog_id, d.msg_id FROM entiny_files f JOIN entiny_deleted d ON d.file_key = f.key " +
            "WHERE f.state = ${ArchiveFiles.PENDING} AND f.source IS NULL AND f.key > ? GROUP BY f.key ORDER BY f.key LIMIT ?", after, limit,
    ) { c -> PendingDownload(c.stringValue(0), c.intValue(1), c.longValue(2), readArchivedMessage(c, 3, c.longValue(4), c.intValue(5))) }

    private fun readArchivedMessage(cursor: SQLiteCursor, column: Int, dialogId: Long, msgId: Int): TLRPC.Message? =
        readMessageBlob(cursor, column)?.also {
            it.id = msgId
            it.dialog_id = dialogId
        }

    private const val FILE_JOIN = "LEFT JOIN entiny_files f ON f.key = file_key"
    private const val FILE_COLUMNS = "file_key, f.path, f.source"
    // entiny: a file that is still being moved is shown where it is now
    private const val FILE_PATH = "CASE f.state WHEN ${ArchiveFiles.PENDING} THEN COALESCE(f.source, f.path) ELSE f.path END"

    // entiny: reads FILE_COLUMNS; a key without a file row means the attachment is gone
    private fun readFileKey(cursor: SQLiteCursor, column: Int): String? {
        if (cursor.isNull(column) || cursor.isNull(column + 1)) return null
        val key = cursor.stringValue(column)
        ArchiveFiles.remember(key, cursor.stringValue(column + 1), if (cursor.isNull(column + 2)) null else cursor.stringValue(column + 2))
        return key
    }

    fun saveDeletedMessage(archive: Archive, dialogId: Long, msgId: Int, fromId: Long, text: String, date: Int, deletedAt: Int, fileKey: String?, message: TLRPC.Message) {
        val query = archive.db.executeFast(
            "INSERT OR REPLACE INTO entiny_deleted(user_id, dialog_id, msg_id, from_id, text, date, deleted_at, file_key, message) " +
                "SELECT ${archive.userId}, ?1, ?2, COALESCE(NULLIF(?3, 0), d.from_id, 0), COALESCE(NULLIF(?4, ''), d.text, ''), " +
                "COALESCE(d.date, ?5), COALESCE(d.deleted_at, ?6), COALESCE(?7, d.file_key), COALESCE(?8, d.message) " +
                "FROM (SELECT 1) LEFT JOIN entiny_deleted d ON d.${archive.own} AND d.dialog_id = ?1 AND d.msg_id = ?2"
        )
        try {
            query.bindLong(1, dialogId)
            query.bindInteger(2, msgId)
            query.bindLong(3, fromId)
            query.bindString(4, text)
            query.bindInteger(5, if (date > 0) date else deletedAt)
            query.bindInteger(6, deletedAt)
            if (fileKey != null) query.bindString(7, fileKey) else query.bindNull(7)
            query.bindTlObject(8, message)
            query.step()
        } finally {
            query.dispose()
        }
    }

    internal fun deletedFileKey(archive: Archive, dialogId: Long, msgId: Int): String? =
        archive.db.readList("SELECT $FILE_COLUMNS FROM entiny_deleted $FILE_JOIN WHERE ${archive.own} AND dialog_id = ? AND msg_id = ?", dialogId, msgId) {
            readFileKey(it, 0)
        }.firstOrNull()

    fun isDeletedMessageArchived(archive: Archive, dialogId: Long, msgId: Int): Boolean =
        archive.db.executeInt("SELECT 1 FROM entiny_deleted WHERE ${archive.own} AND dialog_id = ? AND msg_id = ?", dialogId, msgId) == 1

    // entiny: db is the stock database, the archive fills in what it no longer has
    fun loadMessagesForArchive(db: SQLiteDatabase, account: Int, dialogId: Long, mids: Collection<Int>): Map<Int, TLRPC.Message> {
        val result = storedMessages(db, dialogId, mids)
        val missing = mids.filter { it !in result }
        if (missing.isEmpty()) return result
        runCatching { ArchiveDatabase.read(account) { archive ->
            for (batch in missing.sqlIdBatches()) {
                archive.db.queryFinalized("SELECT msg_id, message FROM entiny_deleted WHERE ${archive.own} AND dialog_id = ? AND msg_id IN (${batch.joinToString(",") { "?" }}) AND message IS NOT NULL", dialogId, *batch.toTypedArray()).useCursor { c ->
                    while (c.next()) readMessageBlob(c, 1)?.let { result[c.intValue(0)] = it }
                }
            }
        } }.onFailure { Log.e("ArchiveStore", "archived messages failed", it) }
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

    internal class IndexRow(val dialogId: Long, val msgId: Int, val date: Long, val fileKey: String?)

    internal fun readIndexPage(archive: Archive, edits: Boolean, dialogId: Long, msgId: Int, limit: Int): List<IndexRow> {
        val select = if (edits) "SELECT DISTINCT dialog_id, msg_id FROM entiny_edits"
            else "SELECT dialog_id, msg_id, COALESCE(deleted_at, date), $FILE_COLUMNS FROM entiny_deleted $FILE_JOIN"
        return archive.db.readList(
            "$select WHERE ${archive.own} AND (dialog_id, msg_id) > (?, ?) ORDER BY dialog_id, msg_id LIMIT ?", dialogId, msgId, limit,
        ) { c -> IndexRow(c.longValue(0), c.intValue(1), if (edits) 0L else c.longValue(2), if (edits) null else readFileKey(c, 3)) }
    }

    // entiny: files collects key to path, the position of a key is its name inside the exported zip
    internal fun writeAyu(archive: Archive, file: java.io.File, files: LinkedHashMap<String, String>): Int {
        val names = HashMap<String, String>()
        var count = 0
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.beginTransaction()
            try {
                val output = AyuExport(db, archive.userId)
                for (edit in listOf(false, true)) {
                    val table = if (edit) "entiny_edits" else "entiny_deleted"
                    val blobs = if (edit) "entities, media" else "message"
                    val sql = "SELECT dialog_id, msg_id, date, text, from_id, file_key, $FILE_PATH, $blobs " +
                        "FROM $table $FILE_JOIN WHERE ${archive.own} ORDER BY date ASC"
                    archive.db.queryFinalized(sql).useCursor { c ->
                        while (c.next()) {
                            val path = if (c.isNull(5) || c.isNull(6)) null else c.stringValue(6)
                            val entry = if (path == null || !java.io.File(path).isFile) null else {
                                val key = c.stringValue(5)
                                names.getOrPut(key) { AyuExport.attachment(files.size, path).also { files[key] = path } }
                            }
                            val message = if (edit) null else readMessageBlob(c, 7)
                            val entities = if (!edit) message?.entities else readTl(c, 7) {
                                TLRPC.TL_textWithEntities.TLdeserialize(it, it.readInt32(false), false)?.entities
                            }
                            val media = if (!edit) message?.media else readTl(c, 8) {
                                TLRPC.MessageMedia.TLdeserialize(it, it.readInt32(false), false)
                            }
                            output.insert(edit, c.longValue(0), c.intValue(1), c.intValue(2), c.stringValue(3).orEmpty(),
                                c.longValue(4), entry, message, entities, media)
                            count++
                        }
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        return count
    }

    fun writeArchiveJson(archive: Archive, out: java.io.Writer, files: LinkedHashMap<String, String>): Int {
        var count = 0
        val names = HashMap<String, String>()
        fun q(s: String): String = org.json.JSONObject.quote(s)
        out.write("{\n\"user_id\": ${archive.userId},\n\"deleted\": [")
        fun writeRows(table: String, blobs: List<String>) {
            val columns = "dialog_id, msg_id, date, text, from_id, file_key, $FILE_PATH, ${blobs.joinToString()}"
            archive.db.queryFinalized("SELECT $columns FROM $table $FILE_JOIN WHERE ${archive.own} ORDER BY date ASC").useCursor { c ->
                var first = true
                while (c.next()) {
                    if (!first) out.write(",")
                    first = false
                    count++
                    out.write("\n{\"dialog_id\":${c.longValue(0)},\"msg_id\":${c.intValue(1)},\"date\":${c.intValue(2)},\"text\":${q(c.stringValue(3).orEmpty())},\"from_id\":${c.longValue(4)}")
                    val path = if (c.isNull(5) || c.isNull(6)) null else c.stringValue(6)
                    if (path != null && java.io.File(path).isFile) {
                        val key = c.stringValue(5)
                        val name = names.getOrPut(key) { "files/${files.size}".also { files[key] = path } }
                        out.write(",\"key\":${q(key)},\"file\":\"$name\"")
                    }
                    blobs.forEachIndexed { index, name ->
                        if (!c.isNull(7 + index)) out.write(",\"$name\":\"${Base64.encodeToString(c.byteArrayValue(7 + index), Base64.NO_WRAP)}\"")
                    }
                    out.write("}")
                }
            }
        }
        writeRows("entiny_deleted", listOf("message"))
        out.write("\n],\n\"edits\": [")
        writeRows("entiny_edits", listOf("entities", "media"))
        out.write("\n]\n}\n")
        return count
    }

    data class MessageSearchResult(val dialogId: Long, val msgId: Int, val text: String, val date: Int, val isEdit: Boolean)
    internal data class PageKey(val date: Long = Long.MAX_VALUE, val id: Long = Long.MAX_VALUE)

    internal fun deletedMessagesInDialog(archive: Archive, dialogId: Long, before: PageKey, limit: Int): List<EditEntry> =
        archive.db.readList(
            "SELECT msg_id, text, date, $FILE_PATH, from_id, message, $FILE_COLUMNS FROM entiny_deleted $FILE_JOIN " +
                "WHERE ${archive.own} AND dialog_id = ? AND (date, msg_id) < (?, ?) ORDER BY date DESC, msg_id DESC LIMIT ?",
            dialogId, before.date, before.id, limit,
        ) { c ->
            EditEntry(c.longValue(2), c.stringValue(1).orEmpty(), c.stringValue(3), originalMessageId = c.intValue(0),
                fromId = c.longValue(4), message = readMessageBlob(c, 5), fileKey = readFileKey(c, 6))
        }

    internal fun withStoredMessages(db: SQLiteDatabase, dialogId: Long, rows: List<EditEntry>): List<EditEntry> {
        val missing = rows.mapNotNull { if (it.message == null) it.originalMessageId else null }
        if (missing.isEmpty()) return rows
        val live = runCatching { storedMessages(db, dialogId, missing) }.getOrElse { return rows }
        return rows.map { row -> live[row.originalMessageId]?.let { row.copy(message = it) } ?: row }
    }

    // entiny: sqlite LIKE ignores case for latin letters only, so the text is matched here
    fun searchArchive(archive: Archive, query: String, edits: Boolean, limit: Int = 100): List<MessageSearchResult> {
        val table = if (edits) "entiny_edits" else "entiny_deleted"
        val list = ArrayList<MessageSearchResult>()
        archive.db.queryFinalized("SELECT dialog_id, msg_id, text, date FROM $table WHERE ${archive.own} ORDER BY date DESC").useCursor { cursor ->
            while (list.size < limit && cursor.next()) {
                val text = cursor.stringValue(2) ?: continue
                if (text.contains(query, ignoreCase = true)) {
                    list.add(MessageSearchResult(cursor.longValue(0), cursor.intValue(1), text, cursor.intValue(3), edits))
                }
            }
        }
        return list
    }

    internal fun hasEditHistory(archive: Archive, dialogId: Long, msgId: Int): Boolean =
        archive.db.executeInt("SELECT 1 FROM entiny_edits WHERE ${archive.own} AND dialog_id = ? AND msg_id = ? LIMIT 1", dialogId, msgId) == 1

    internal fun saveEditHistory(archive: Archive, dialogId: Long, msgId: Int, entry: EditEntry, fileKey: String?): Boolean {
        val date = entry.timestamp.toInt()
        val saved = archive.db.readList("SELECT date, text, media FROM entiny_edits WHERE ${archive.own} AND dialog_id = ? AND msg_id = ? AND date = ?", dialogId, msgId, date) { c ->
            EditEntry(c.longValue(0), c.stringValue(1).orEmpty(), media = readTl(c, 2) { data -> TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false) })
        }
        if (saved.any { EditHistoryHelper.sameRevision(it, entry) }) return false
        val query = archive.db.executeFast(
            "INSERT INTO entiny_edits(user_id, dialog_id, msg_id, text, date, entities, media, archived_at, from_id, file_key) VALUES(${archive.userId}, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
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
            if (fileKey != null) query.bindString(9, fileKey) else query.bindNull(9)
            query.step()
            return true
        } finally {
            query.dispose()
        }
    }

    // entiny: a record imported without its file gets it on a later import
    internal fun attachImported(archive: Archive, dialogId: Long, msgId: Int, message: TLRPC.Message, fileKey: String): Boolean {
        if (deletedFileKey(archive, dialogId, msgId) != null) return false
        val saved = archive.db.readList("SELECT message FROM entiny_deleted WHERE ${archive.own} AND dialog_id = ? AND msg_id = ?", dialogId, msgId) {
            readMessageBlob(it, 0)
        }.firstOrNull()
        val keep = saved?.media != null && saved.media !is TLRPC.TL_messageMediaEmpty
        val query = archive.db.executeFast(
            "UPDATE entiny_deleted SET file_key = ?1, message = COALESCE(?2, message) WHERE ${archive.own} AND dialog_id = ?3 AND msg_id = ?4"
        )
        try {
            query.bindString(1, fileKey)
            if (keep) query.bindNull(2) else query.bindTlObject(2, message)
            query.bindLong(3, dialogId)
            query.bindInteger(4, msgId)
            query.step()
        } finally {
            query.dispose()
        }
        return true
    }

    internal fun attachImportedEdit(archive: Archive, dialogId: Long, msgId: Int, date: Int, text: String, media: TLRPC.MessageMedia?, fileKey: String): Boolean {
        val id = archive.db.readList(
            "SELECT id FROM entiny_edits WHERE ${archive.own} AND dialog_id = ? AND msg_id = ? AND date = ? AND text = ? AND file_key IS NULL LIMIT 1",
            dialogId, msgId, date, text,
        ) { it.longValue(0) }.firstOrNull() ?: return false
        val query = archive.db.executeFast("UPDATE entiny_edits SET file_key = ?1, media = COALESCE(media, ?2) WHERE id = ?3")
        try {
            query.bindString(1, fileKey)
            if (media == null) query.bindNull(2) else query.bindTlObject(2, media)
            query.bindLong(3, id)
            query.step()
        } finally {
            query.dispose()
        }
        return true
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
    internal fun editMessageIds(archive: Archive, dialogId: Long, before: PageKey, limit: Int): List<Int> =
        archive.db.readList(
            "SELECT e.msg_id FROM entiny_edits e WHERE e.${archive.own} AND e.dialog_id = ? AND (e.date, e.id) < (?, ?) " +
                "AND e.id = (SELECT id FROM entiny_edits WHERE ${archive.own} AND dialog_id = e.dialog_id AND msg_id = e.msg_id ORDER BY date, id LIMIT 1) " +
                "ORDER BY e.date DESC, e.id DESC LIMIT ?", dialogId, before.date, before.id, limit,
        ) { it.intValue(0) }

    internal fun loadEditHistory(archive: Archive, dialogId: Long, ids: List<Int>): List<EditEntry> {
        val batches = ids.sqlIdBatches()
        val entries = batches.flatMap { batch -> readEditBatch(archive, dialogId, batch) }
        return if (batches.size <= 1) entries else entries.sortedWith(compareBy({ it.timestamp }, { it.rowId }))
    }

    private fun readEditBatch(archive: Archive, dialogId: Long, ids: List<Int>): List<EditEntry> =
        archive.db.readList(
            "SELECT date, text, $FILE_PATH, entities, media, id, msg_id, from_id FROM entiny_edits $FILE_JOIN " +
                "WHERE ${archive.own} AND dialog_id = ? AND msg_id IN (${ids.joinToString(",") { "?" }}) ORDER BY date, id", dialogId, *ids.toTypedArray(),
        ) { c ->
            EditEntry(
                c.longValue(0), c.stringValue(1).orEmpty(), c.stringValue(2),
                readTl(c, 3) { data -> TLRPC.TL_textWithEntities.TLdeserialize(data, data.readInt32(false), false)?.entities },
                readTl(c, 4) { data -> TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false) },
                originalMessageId = c.intValue(6), fromId = c.longValue(7), rowId = c.longValue(5),
            )
        }

    fun deleteEditHistoryRevision(archive: Archive, dialogId: Long, msgId: Int, rowId: Long) {
        archive.db.readList("SELECT date, text FROM entiny_edits WHERE id = ?", rowId) { it.longValue(0) to it.stringValue(1) }.forEach { (date, text) ->
            archive.forgetLegacy("DELETE FROM inu_edit_history WHERE dialog_id = ? AND msg_id = ? AND date = ? AND text IS ?", dialogId, msgId, date, text)
        }
        archive.db.exec("DELETE FROM entiny_edits WHERE ${archive.own} AND dialog_id = ? AND msg_id = ? AND id = ?", dialogId, msgId, rowId)
        ArchiveFiles.sweepSoon()
    }

    private fun SQLiteCursor.messageIdsByDialog(): Map<Long, List<Int>> = useCursor { c ->
        val ids = HashMap<Long, MutableList<Int>>()
        while (c.next()) ids.getOrPut(c.longValue(0)) { ArrayList() }.add(c.intValue(1))
        ids
    }

    fun expiredDeletedMessageIds(archive: Archive, cutoffUnixSec: Long, limit: Int): Map<Long, List<Int>> =
        archive.db.queryFinalized(
            "SELECT dialog_id, msg_id FROM entiny_deleted WHERE ${archive.own} AND deleted_at > 0 AND deleted_at < ? ORDER BY deleted_at, rowid LIMIT ?",
            cutoffUnixSec, limit,
        ).messageIdsByDialog()

    fun pruneEditHistory(archive: Archive, cutoffUnixSec: Long, limit: Int): Int {
        val rows = archive.db.readList(
            "SELECT id FROM entiny_edits WHERE ${archive.own} AND archived_at > 0 AND archived_at < ? ORDER BY archived_at, id LIMIT ?",
            cutoffUnixSec, limit,
        ) { it.longValue(0) }
        if (rows.isEmpty()) return 0
        archive.forgetLegacy("DELETE FROM inu_edit_history WHERE archived_at > 0 AND archived_at < ?", cutoffUnixSec)
        for (batch in rows.sqlIdBatches()) {
            archive.db.exec("DELETE FROM entiny_edits WHERE id IN (${batch.joinToString(",") { "?" }})", *batch.toTypedArray())
        }
        ArchiveFiles.sweepSoon()
        return rows.size
    }

    internal fun rowStat(archive: Archive, edits: Boolean): DialogCacheStat {
        val table = if (edits) "entiny_edits" else "entiny_deleted"
        val rowBytes = if (edits) 150L else 250L
        return archive.db.readList("SELECT COUNT(*), SUM(LENGTH(text)) FROM $table WHERE ${archive.own}") { c ->
            DialogCacheStat(0L, c.intValue(0), c.intValue(0) * rowBytes + c.longValue(1))
        }.first()
    }

    internal fun deletedCount(archive: Archive): Int =
        archive.db.executeInt("SELECT COUNT(*) FROM entiny_deleted WHERE ${archive.own}") ?: 0

    internal fun archivedIds(archive: Archive, dialogId: Long, afterId: Int): Set<Int> =
        archive.db.readList("SELECT msg_id FROM entiny_deleted WHERE ${archive.own} AND dialog_id = ? AND msg_id > ?", dialogId, afterId) { it.intValue(0) }.toHashSet()

    internal class DialogSummary(val dialogId: Long, val count: Int, val lastDate: Long, val preview: String, val latestFromId: Long)

    internal fun dialogs(archive: Archive, edited: Boolean): List<DialogSummary> {
        val table = if (edited) "entiny_edits" else "entiny_deleted"
        val timeColumn = if (edited) "COALESCE(archived_at, date)" else "COALESCE(deleted_at, date)"
        val tieColumn = if (edited) "id" else "msg_id"
        val blobColumn = if (edited) "latest.media" else "latest.message"
        val fromColumn = if (edited) "0" else "latest.from_id"
        return archive.db.readList(
            "SELECT stats.dialog_id, stats.count, stats.last_date, latest.text, $blobColumn, $fromColumn " +
                "FROM (SELECT dialog_id, COUNT(*) AS count, MAX($timeColumn) AS last_date " +
                "FROM $table WHERE ${archive.own} GROUP BY dialog_id) stats LEFT JOIN $table latest ON latest.rowid = " +
                "(SELECT rowid FROM $table WHERE ${archive.own} AND dialog_id = stats.dialog_id ORDER BY date DESC, $tieColumn DESC LIMIT 1) " +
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

    fun clearDeletedMessages(archive: Archive, dialogIds: Collection<Long>? = null, includeHistory: Boolean = true) {
        for ((where, args) in dialogFilters(archive, dialogIds)) {
            for (table in DELETED_TABLES) erase(archive, table, where, args)
            if (includeHistory) erase(archive, "entiny_edits", where, args)
        }
        ArchiveFiles.sweepSoon()
    }

    // entiny: everything of one user, the import state included
    internal fun eraseUser(archive: Archive) = archive.db.savepoint {
        clearDeletedMessages(archive)
        archive.db.exec("DELETE FROM entiny_imports WHERE ${archive.own}")
    }

    private val DELETED_TABLES = arrayOf("entiny_deleted", "entiny_media_tasks", "entiny_kept_media")
    private val LEGACY_TABLES = mapOf(
        "entiny_deleted" to "inu_deleted_messages", "entiny_media_tasks" to "inu_archive_media_tasks",
        "entiny_kept_media" to "inu_kept_media", "entiny_edits" to "inu_edit_history",
    )

    private fun erase(archive: Archive, table: String, where: String, args: List<Any>) {
        archive.forgetLegacy("DELETE FROM ${LEGACY_TABLES[table]} WHERE ${where.replace(archive.own, "1")}", *args.toTypedArray())
        archive.db.exec("DELETE FROM $table WHERE $where", *args.toTypedArray())
    }

    // Null selects every dialog. An empty selection produces no statements.
    private fun dialogFilters(archive: Archive, ids: Collection<Long>?): List<Pair<String, List<Long>>> =
        ids?.sqlIdBatches()?.map { batch ->
            "${archive.own} AND dialog_id IN (${batch.joinToString(",") { "?" }})" to batch
        } ?: listOf(archive.own to emptyList())

    fun getDeletedMessageIds(archive: Archive, dialogIds: Collection<Long>? = null): Map<Long, List<Int>> =
        buildMap {
            for ((where, args) in dialogFilters(archive, dialogIds)) {
                putAll(archive.db.queryFinalized("SELECT dialog_id, msg_id FROM entiny_deleted WHERE $where", *args.toTypedArray()).messageIdsByDialog())
            }
        }

    fun deleteDeletedMessageEntries(archive: Archive, dialogId: Long, mids: List<Int>) {
        if (mids.isEmpty()) return
        for (batch in mids.sqlIdBatches()) {
            val where = "${archive.own} AND dialog_id = ? AND msg_id IN (${batch.joinToString(",") { "?" }})"
            val args = listOf<Any>(dialogId) + batch
            for (table in DELETED_TABLES) erase(archive, table, where, args)
        }
        ArchiveFiles.sweepSoon()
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
