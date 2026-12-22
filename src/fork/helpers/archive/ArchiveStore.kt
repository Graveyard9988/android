package desu.inugram.helpers.archive

import android.util.Log
import desu.inugram.helpers.InuDatabaseHelper.DialogCacheStat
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
    fun clearEditHistory(archive: Archive, dialogIds: Collection<Long>? = null) {
        val paths = ArrayList<String>()
        for ((where, args) in dialogFilters(archive, dialogIds)) {
            paths.addAll(collectMediaPaths(archive, "entiny_edits", where, args))
            erase(archive, "entiny_edits", where, args)
        }
        deleteUnreferencedMediaFiles(archive, paths)
    }

    // entiny: a removed attachment drops its pending task and its protection too, so a restart does not bring it back
    fun detachMediaPaths(archive: Archive, paths: Collection<String>) = archive.db.savepoint<Unit> {
        paths.chunked(250) { batch ->
            val args = batch.toTypedArray()
            val filter = "${archive.own} AND media_path IN (${batch.joinToString(",") { "?" }})"
            for (table in arrayOf("entiny_media_tasks", "entiny_kept_media")) {
                archive.db.exec("DELETE FROM $table WHERE ${archive.own} AND (dialog_id, msg_id) IN (SELECT dialog_id, msg_id FROM entiny_deleted WHERE $filter)", *args)
            }
            for (table in arrayOf("entiny_deleted", "entiny_edits")) {
                archive.db.exec("UPDATE $table SET media_path = NULL WHERE $filter", *args)
            }
        }
    }

    fun putMediaTask(archive: Archive, dialogId: Long, msgId: Int) {
        archive.db.exec("INSERT OR IGNORE INTO entiny_media_tasks(user_id, dialog_id, msg_id, attempts) VALUES(${archive.userId}, $dialogId, $msgId, 0)")
    }

    fun hasMediaTask(archive: Archive, dialogId: Long, msgId: Int): Boolean =
        archive.db.executeInt("SELECT 1 FROM entiny_media_tasks WHERE ${archive.own} AND dialog_id = ? AND msg_id = ?", dialogId, msgId) == 1

    fun deleteMediaTask(archive: Archive, dialogId: Long, msgId: Int) {
        archive.db.exec("DELETE FROM entiny_media_tasks WHERE ${archive.own} AND dialog_id = $dialogId AND msg_id = $msgId")
    }

    fun skipMediaTask(archive: Archive, dialogId: Long, msgId: Int): Boolean {
        if (!hasMediaTask(archive, dialogId, msgId)) return false
        val unsaved = deletedMessageMediaPath(archive, dialogId, msgId) == null
        if (unsaved) deleteKeptMedia(archive, dialogId, msgId)
        deleteMediaTask(archive, dialogId, msgId)
        return unsaved
    }

    fun deleteKeptMedia(archive: Archive, dialogId: Long, msgId: Int) {
        archive.db.exec("DELETE FROM entiny_kept_media WHERE ${archive.own} AND dialog_id = ? AND msg_id = ?", dialogId, msgId)
    }

    fun bumpMediaTask(archive: Archive, dialogId: Long, msgId: Int) {
        archive.db.exec("UPDATE entiny_media_tasks SET attempts = attempts + 1 WHERE ${archive.own} AND dialog_id = $dialogId AND msg_id = $msgId")
    }

    class MediaTask(val rowId: Long, val dialogId: Long, val msgId: Int, val attempts: Int, val mediaPath: String?, val message: TLRPC.Message?)

    fun loadMediaTasks(archive: Archive, limit: Int, afterRowId: Long): List<MediaTask> =
        archive.db.readList(
            "SELECT t.dialog_id, t.msg_id, t.attempts, d.media_path, d.message, t.rowid FROM entiny_media_tasks t " +
                "LEFT JOIN entiny_deleted d ON d.user_id = t.user_id AND d.dialog_id = t.dialog_id AND d.msg_id = t.msg_id " +
                "WHERE t.${archive.own} AND t.rowid > ? ORDER BY t.rowid LIMIT ?", afterRowId, limit,
        ) { c -> MediaTask(c.longValue(5), c.longValue(0), c.intValue(1), c.intValue(2), c.stringValue(3), readMessageBlob(c, 4)) }

    fun saveDeletedMessage(archive: Archive, dialogId: Long, msgId: Int, fromId: Long, text: String, date: Int, deletedAt: Int, mediaPath: String?, message: TLRPC.Message) {
        val query = archive.db.executeFast(
            "INSERT OR REPLACE INTO entiny_deleted(user_id, dialog_id, msg_id, from_id, text, date, deleted_at, media_path, message) " +
                "SELECT ${archive.userId}, ?1, ?2, COALESCE(NULLIF(?3, 0), d.from_id, 0), COALESCE(NULLIF(?4, ''), d.text, ''), " +
                "COALESCE(d.date, ?5), COALESCE(d.deleted_at, ?6), COALESCE(?7, d.media_path), COALESCE(?8, d.message) " +
                "FROM (SELECT 1) LEFT JOIN entiny_deleted d ON d.${archive.own} AND d.dialog_id = ?1 AND d.msg_id = ?2"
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

    fun deletedMessageMediaPath(archive: Archive, dialogId: Long, msgId: Int): String? =
        archive.db.queryFinalized("SELECT media_path FROM entiny_deleted WHERE ${archive.own} AND dialog_id = ? AND msg_id = ?", dialogId, msgId)
            .useCursor { if (it.next()) it.stringValue(0)?.takeIf(String::isNotBlank) else null }

    fun clearDeletedMessageMediaPath(archive: Archive, dialogId: Long, msgId: Int) {
        archive.db.exec("UPDATE entiny_deleted SET media_path = NULL WHERE ${archive.own} AND dialog_id = ? AND msg_id = ?", dialogId, msgId)
    }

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

    internal class IndexRow(val dialogId: Long, val msgId: Int, val date: Long, val path: String?)

    internal fun readIndexPage(archive: Archive, edits: Boolean, dialogId: Long, msgId: Int, limit: Int): List<IndexRow> {
        val select = if (edits) "SELECT DISTINCT dialog_id, msg_id FROM entiny_edits"
            else "SELECT dialog_id, msg_id, COALESCE(deleted_at, date), media_path FROM entiny_deleted"
        return archive.db.readList(
            "$select WHERE ${archive.own} AND (dialog_id, msg_id) > (?, ?) ORDER BY dialog_id, msg_id LIMIT ?", dialogId, msgId, limit,
        ) { c -> IndexRow(c.longValue(0), c.intValue(1), if (edits) 0L else c.longValue(2), if (edits) null else c.stringValue(3)) }
    }

    fun writeArchiveJson(archive: Archive, out: java.io.Writer): Int {
        var count = 0
        fun q(s: String?): String = if (s == null) "null" else org.json.JSONObject.quote(s)
        out.write("{\n\"deleted\": [")
        fun writeRows(table: String, authors: Boolean) {
            val columns = if (authors) "dialog_id, msg_id, date, text, media_path, from_id" else "dialog_id, msg_id, date, text, media_path"
            archive.db.queryFinalized("SELECT $columns FROM $table WHERE ${archive.own} ORDER BY date ASC").useCursor { c ->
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
        writeRows("entiny_deleted", true)
        out.write("\n],\n\"edits\": [")
        writeRows("entiny_edits", false)
        out.write("\n]\n}\n")
        return count
    }

    data class MessageSearchResult(val dialogId: Long, val msgId: Int, val text: String, val date: Int, val isEdit: Boolean)
    internal data class PageKey(val date: Long = Long.MAX_VALUE, val id: Long = Long.MAX_VALUE)

    internal fun deletedMessagesInDialog(archive: Archive, dialogId: Long, before: PageKey, limit: Int): List<EditEntry> =
        archive.db.readList(
            "SELECT msg_id, text, date, media_path, from_id, message FROM entiny_deleted " +
                "WHERE ${archive.own} AND dialog_id = ? AND (date, msg_id) < (?, ?) ORDER BY date DESC, msg_id DESC LIMIT ?",
            dialogId, before.date, before.id, limit,
        ) { c ->
            EditEntry(c.longValue(2), c.stringValue(1).orEmpty(), c.stringValue(3), originalMessageId = c.intValue(0),
                fromId = c.longValue(4), message = readMessageBlob(c, 5))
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

    internal fun saveEditHistory(archive: Archive, dialogId: Long, msgId: Int, entry: EditEntry, needId: Boolean): Long {
        val date = entry.timestamp.toInt()
        val saved = archive.db.readList("SELECT date, text, media FROM entiny_edits WHERE ${archive.own} AND dialog_id = ? AND msg_id = ? AND date = ?", dialogId, msgId, date) { c ->
            EditEntry(c.longValue(0), c.stringValue(1).orEmpty(), media = readTl(c, 2) { data -> TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false) })
        }
        if (saved.any { EditHistoryHelper.sameRevision(it, entry) }) return 0L
        val query = archive.db.executeFast(
            "INSERT INTO entiny_edits(user_id, dialog_id, msg_id, text, date, entities, media, archived_at, from_id) VALUES(${archive.userId}, ?, ?, ?, ?, ?, ?, ?, ?)" +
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
            "SELECT date, text, media_path, entities, media, id, msg_id, from_id FROM entiny_edits " +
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
        val mediaPaths = collectMediaPaths(archive, "entiny_edits", "${archive.own} AND dialog_id = ? AND msg_id = ? AND id = ?", listOf(dialogId, msgId, rowId))
        archive.db.readList("SELECT date, text FROM entiny_edits WHERE id = ?", rowId) { it.longValue(0) to it.stringValue(1) }.forEach { (date, text) ->
            archive.forgetLegacy("DELETE FROM inu_edit_history WHERE dialog_id = ? AND msg_id = ? AND date = ? AND text IS ?", dialogId, msgId, date, text)
        }
        archive.db.exec("DELETE FROM entiny_edits WHERE ${archive.own} AND dialog_id = ? AND msg_id = ? AND id = ?", dialogId, msgId, rowId)
        deleteUnreferencedMediaFiles(archive, mediaPaths)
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
            "SELECT id, media_path FROM entiny_edits WHERE ${archive.own} AND archived_at > 0 AND archived_at < ? ORDER BY archived_at, id LIMIT ?",
            cutoffUnixSec, limit,
        ) { it.longValue(0) to it.stringValue(1) }
        if (rows.isEmpty()) return 0
        archive.forgetLegacy("DELETE FROM inu_edit_history WHERE archived_at > 0 AND archived_at < ?", cutoffUnixSec)
        for (batch in rows.map { it.first }.sqlIdBatches()) {
            archive.db.exec("DELETE FROM entiny_edits WHERE id IN (${batch.joinToString(",") { "?" }})", *batch.toTypedArray())
        }
        deleteUnreferencedMediaFiles(archive, rows.mapNotNull { it.second })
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
        val mediaPaths = ArrayList<String>()
        for ((where, args) in dialogFilters(archive, dialogIds)) {
            mediaPaths.addAll(collectMediaPaths(archive, "entiny_deleted", where, args))
            if (includeHistory) mediaPaths.addAll(collectMediaPaths(archive, "entiny_edits", where, args))
            for (table in DELETED_TABLES) erase(archive, table, where, args)
            if (includeHistory) erase(archive, "entiny_edits", where, args)
        }
        deleteUnreferencedMediaFiles(archive, mediaPaths)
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

    private fun collectMediaPaths(archive: Archive, table: String, where: String, args: List<Any> = emptyList()): List<String> = try {
        archive.db.readList("SELECT DISTINCT media_path FROM $table WHERE media_path IS NOT NULL AND media_path != '' AND ($where)", *args.toTypedArray()) { it.stringValue(0) }
    } catch (e: Throwable) {
        Log.e("ArchiveStore", "mediaPaths failed", e)
        emptyList()
    }

    fun replaceSavedMediaPath(archive: Archive, oldPath: String, newPath: String) = archive.db.savepoint<Unit> {
        for (table in arrayOf("entiny_deleted", "entiny_edits")) {
            archive.db.exec("UPDATE $table SET media_path = ? WHERE ${archive.own} AND media_path = ?", newPath, oldPath)
        }
    }

    internal fun externalMediaPaths(archive: Archive, excluded: List<File> = ArchiveMediaHelper.archiveRoots()): List<String> {
        val skip = excluded.indices.joinToString("") { " AND instr(media_path, ?${it + 1}) != 1" }
        val filter = "${archive.own} AND media_path IS NOT NULL AND media_path != ''$skip"
        return archive.db.readList(
            "SELECT media_path FROM entiny_deleted WHERE $filter UNION SELECT media_path FROM entiny_edits WHERE $filter",
            *excluded.map { it.absolutePath + File.separator }.toTypedArray(),
        ) { it.stringValue(0) }
    }

    fun mediaByAge(archive: Archive): List<String> = archive.db.readList(
        "SELECT media_path FROM (" +
            "SELECT media_path, deleted_at AS t FROM entiny_deleted WHERE ${archive.own} AND media_path IS NOT NULL AND media_path != ''" +
            " UNION ALL SELECT media_path, COALESCE(archived_at, date) FROM entiny_edits WHERE ${archive.own} AND media_path IS NOT NULL AND media_path != ''" +
            ") GROUP BY media_path ORDER BY MAX(t), media_path"
    ) { it.stringValue(0) }

    // entiny: any account may own the reference, a shared file outlives the one that forgot it
    fun isMediaReferenced(archive: Archive, path: String): Boolean =
        archive.db.executeInt(
            "SELECT 1 FROM entiny_deleted WHERE media_path = ? UNION ALL SELECT 1 FROM entiny_edits WHERE media_path = ? LIMIT 1",
            path, path,
        ) == 1

    private fun deleteUnreferencedMediaFiles(archive: Archive, paths: Collection<String>) {
        if (paths.isEmpty()) return
        val aliases = ArchiveMediaHelper.CopyAliases()
        val changed = HashSet<Long>()
        for (path in paths.distinct()) {
            val file = File(path)
            val owner = file.parentFile?.name?.removePrefix("account_")?.toLongOrNull() ?: continue
            runCatching {
                if (isMediaReferenced(archive, path) || aliases[file]?.let { isMediaReferenced(archive, it) } == true) return@runCatching
                if (ArchiveMediaHelper.deleteManagedCopy(owner, file)) changed.add(owner)
            }
        }
        if (changed.isNotEmpty()) ArchiveMediaHelper.postMediaWork { changed.forEach(ArchiveQuota::forgetUsage) }
    }

    fun getDeletedMessageIds(archive: Archive, dialogIds: Collection<Long>? = null): Map<Long, List<Int>> =
        buildMap {
            for ((where, args) in dialogFilters(archive, dialogIds)) {
                putAll(archive.db.queryFinalized("SELECT dialog_id, msg_id FROM entiny_deleted WHERE $where", *args.toTypedArray()).messageIdsByDialog())
            }
        }

    fun deleteDeletedMessageEntries(archive: Archive, dialogId: Long, mids: List<Int>) {
        if (mids.isEmpty()) return
        val mediaPaths = ArrayList<String>()
        for (batch in mids.sqlIdBatches()) {
            val where = "${archive.own} AND dialog_id = ? AND msg_id IN (${batch.joinToString(",") { "?" }})"
            val args = listOf<Any>(dialogId) + batch
            mediaPaths.addAll(collectMediaPaths(archive, "entiny_deleted", where, args))
            for (table in DELETED_TABLES) erase(archive, table, where, args)
        }
        deleteUnreferencedMediaFiles(archive, mediaPaths)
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
