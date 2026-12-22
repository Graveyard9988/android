package desu.inugram.helpers.archive

import desu.inugram.helpers.InuDatabaseHelper
import desu.inugram.helpers.exec
import desu.inugram.helpers.savepoint
import desu.inugram.helpers.useCursor
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesStorage

// entiny: copies the inu_ archive tables of cache4.db into the archive database; goes away together with those tables
object ArchiveImport {
    private const val DELETED = "inu_deleted_messages"
    private const val EDITS = "inu_edit_history"
    private const val TASKS = "inu_archive_media_tasks"
    private const val KEPT = "inu_kept_media"

    private const val BATCH_ROWS = 500
    private const val OVERLAY_ROWS = 5000
    private const val MIN_FREE_BYTES = 64L * 1024 * 1024
    private const val HAS_KEY = "l.dialog_id IS NOT NULL AND l.msg_id IS NOT NULL"

    private val complete = Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())

    internal fun isComplete(account: Int): Boolean = account in complete

    internal fun start(account: Int, userId: Long, storage: MessagesStorage) {
        complete.remove(account)
        importSetAsideFiles()
        if (userId != 0L) {
            val db = storage.database
            val filled = arrayOf(DELETED, EDITS, TASKS, KEPT).filter { db.executeInt("SELECT 1 FROM $it LIMIT 1") != null }
            if (filled.isNotEmpty()) {
                val path = db.queryFinalized("PRAGMA database_list").useCursor { c ->
                    generateSequence { if (c.next()) c.stringValue(1) to c.stringValue(2) else null }.first { it.first == "main" }.second
                }
                if (!isImported(account, storage) && filled.sumOf { db.executeInt("SELECT COUNT(*) FROM $it") ?: 0 } > OVERLAY_ROWS) {
                    storage.inu_startDatabaseMigration()
                }
                importFile(userId, path)
            }
        }
        complete.add(account)
    }

    private fun isImported(account: Int, storage: MessagesStorage): Boolean {
        val source = InuDatabaseHelper.readKv(storage.database, "archive_source")
        return ArchiveDatabase.read(account) {
            it.db.executeInt("SELECT COUNT(*) FROM entiny_imports WHERE ${it.own} AND source = ? AND done = 1", source) == 4
        } == true
    }

    // entiny: stock is about to delete a database whose archive was not proven copied; a readable file is moved away and imported later
    @JvmStatic
    fun beforeStockDelete(account: Int, file: File?) {
        try {
            if (file == null || !file.exists() || isComplete(account)) return
            val userId = ArchiveDatabase.owner(account).takeIf { it != 0L } ?: ArchiveDatabase.signedInUser(account)
            if (userId == 0L || ArchiveErase.isRequested(userId)) return
            try {
                importFile(userId, file.path)
            } catch (e: Throwable) {
                FileLog.e("Archive was not imported before its database was deleted", e)
                if (ArchiveDatabase.isCorruption(e)) return
                val target = File(ArchiveDatabase.folder, "legacy-$userId-${System.currentTimeMillis()}.db")
                ArchiveDatabase.folder.mkdirs()
                File("${file.path}-wal").renameTo(File("${target.path}-wal"))
                file.renameTo(target)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun setAsideFiles(): List<Pair<Long, File>> = ArchiveDatabase.folder.listFiles().orEmpty().mapNotNull { file ->
        if (!file.name.startsWith("legacy-") || !file.name.endsWith(".db")) null
        else file.name.removePrefix("legacy-").substringBefore('-').toLongOrNull()?.let { it to file }
    }

    private fun importSetAsideFiles() {
        for ((userId, file) in setAsideFiles()) {
            val finished = try {
                importFile(userId, file.path)
                true
            } catch (e: Throwable) {
                FileLog.e("Set aside archive was not imported", e)
                ArchiveDatabase.isCorruption(e)
            }
            if (finished) delete(file)
        }
    }

    private fun delete(file: File) {
        for (suffix in arrayOf("", "-wal", "-shm")) File(file.path + suffix).delete()
    }

    internal fun forget(account: Int, userId: Long) {
        for ((owner, file) in setAsideFiles()) if (owner == userId) delete(file)
        if (account >= 0) complete.add(account)
    }

    private class Step(val table: String, val copy: (from: Long, to: Long, base: Long) -> List<String>, val missing: String?)

    private fun steps(userId: Long, first: Boolean): List<Step> {
        fun parent(extra: String = "") = "EXISTS (SELECT 1 FROM entiny_deleted d WHERE d.user_id = $userId " +
            "AND d.dialog_id = l.dialog_id AND d.msg_id = l.msg_id$extra)"
        fun page(from: Long, to: Long) = "l.rowid > $from AND l.rowid <= $to AND $HAS_KEY"
        // entiny: the file row comes in the same transaction as the row that refers to it
        fun files(table: String, time: String, from: Long, to: Long) = "INSERT OR IGNORE INTO entiny_files(key, path, state, used_at) " +
            "SELECT l.media_path, l.media_path, ${ArchiveFiles.LEGACY}, COALESCE(l.$time, l.date, 0) FROM legacy.$table l " +
            "WHERE ${page(from, to)} AND l.media_path != ''"
        val sameEdit = "e.user_id = $userId AND e.dialog_id = l.dialog_id AND e.msg_id = l.msg_id " +
            "AND e.date IS l.date AND e.text IS l.text AND e.media IS l.media"
        return listOf(
            // entiny: protection first, so a file is never unprotected while its row is already here
            Step(KEPT, { from, to, _ ->
                listOf("INSERT OR IGNORE INTO entiny_kept_media(user_id, dialog_id, msg_id, name, path) " +
                    "SELECT $userId, l.dialog_id, l.msg_id, l.name, l.path FROM legacy.$KEPT l WHERE ${page(from, to)}" +
                    if (first) "" else " AND NOT ${parent()}")
            }, if (!first) null else "SELECT COUNT(*) FROM legacy.$KEPT l WHERE $HAS_KEY AND NOT EXISTS (SELECT 1 FROM entiny_kept_media k " +
                "WHERE k.user_id = $userId AND k.dialog_id = l.dialog_id AND k.msg_id = l.msg_id AND k.name = l.name)"),
            Step(DELETED, { from, to, _ ->
                listOf(files(DELETED, "deleted_at", from, to), "INSERT INTO entiny_deleted(user_id, dialog_id, msg_id, from_id, date, deleted_at, text, file_key, message) " +
                    "SELECT $userId, l.dialog_id, l.msg_id, l.from_id, l.date, l.deleted_at, l.text, NULLIF(l.media_path, ''), " +
                    "COALESCE(l.message, (SELECT m.data FROM legacy.messages_v2 m WHERE m.uid = l.dialog_id AND m.mid = l.msg_id)) " +
                    "FROM legacy.$DELETED l WHERE ${page(from, to)} " +
                    "ON CONFLICT(user_id, dialog_id, msg_id) DO UPDATE SET " +
                    "deleted_at = MIN(COALESCE(deleted_at, excluded.deleted_at), COALESCE(excluded.deleted_at, deleted_at)), " +
                    "text = COALESCE(NULLIF(text, ''), excluded.text), " +
                    "file_key = CASE WHEN file_key IN (SELECT key FROM entiny_files) THEN file_key ELSE excluded.file_key END, " +
                    "message = COALESCE(message, excluded.message)")
            }, "SELECT COUNT(*) FROM legacy.$DELETED l WHERE $HAS_KEY AND NOT ${parent(" AND (l.message IS NULL OR d.message IS NOT NULL)")}"),
            Step(EDITS, { from, to, base ->
                listOf(files(EDITS, "archived_at", from, to), "INSERT INTO entiny_edits(user_id, dialog_id, msg_id, from_id, date, archived_at, text, entities, media, file_key) " +
                    "SELECT $userId, l.dialog_id, l.msg_id, l.from_id, l.date, l.archived_at, l.text, l.entities, l.media, NULLIF(l.media_path, '') " +
                    "FROM legacy.$EDITS l WHERE ${page(from, to)} " +
                    "AND NOT EXISTS (SELECT 1 FROM entiny_edits e WHERE e.id <= $base AND $sameEdit) ORDER BY l.rowid")
            }, "SELECT COUNT(*) FROM legacy.$EDITS l WHERE $HAS_KEY AND NOT EXISTS (SELECT 1 FROM entiny_edits e WHERE $sameEdit)"),
            Step(TASKS, { from, to, _ ->
                listOf("INSERT OR IGNORE INTO entiny_media_tasks(user_id, dialog_id, msg_id, attempts) " +
                    "SELECT $userId, l.dialog_id, l.msg_id, l.attempts FROM legacy.$TASKS l " +
                    "WHERE ${page(from, to)} AND ${parent(" AND d.file_key IS NULL")}")
            }, null),
        )
    }

    private fun importFile(userId: Long, path: String) = ArchiveDatabase.use<Unit> { db ->
        db.finish("ATTACH DATABASE ? AS legacy", path)
        try {
            if (!hasTable(db, "inu_kv")) return@use
            val source = db.queryFinalized("SELECT value FROM legacy.inu_kv WHERE key = 'archive_source'")
                .useCursor { if (it.next()) it.stringValue(0) else null } ?: "unknown"
            val first = db.executeInt("SELECT 1 FROM entiny_imports WHERE user_id = ? AND source != ? LIMIT 1", userId, source) == null
            for (step in steps(userId, first)) {
                if (hasTable(db, step.table)) run(db, userId, source, step)
            }
        } finally {
            runCatching { db.finish("DETACH DATABASE legacy") }.onFailure { ArchiveDatabase.disconnect() }
        }
    }

    private fun hasTable(db: SQLiteDatabase, name: String): Boolean =
        db.executeInt("SELECT 1 FROM legacy.sqlite_master WHERE type = 'table' AND name = ?", name) != null

    private fun run(db: SQLiteDatabase, userId: Long, source: String, step: Step) {
        val state = arrayOf<Any?>(userId, source, step.table)
        val key = "WHERE user_id = ? AND source = ? AND name = ?"
        db.finish(
            "INSERT OR IGNORE INTO entiny_imports(user_id, source, name, cursor, base, done) " +
                "SELECT ?, ?, ?, 0, COALESCE((SELECT MAX(id) FROM entiny_edits), 0), 0", *state,
        )
        var position = 0L
        var base = 0L
        val done = db.queryFinalized("SELECT cursor, base, done FROM entiny_imports $key", *state).useCursor { c ->
            check(c.next())
            position = c.longValue(0)
            base = c.longValue(1)
            c.intValue(2) == 1
        }
        if (done) return
        while (true) {
            val last = db.queryFinalized(
                "SELECT MAX(r) FROM (SELECT rowid AS r FROM legacy.${step.table} WHERE rowid > ? ORDER BY rowid LIMIT $BATCH_ROWS)", position,
            ).useCursor { if (it.next() && !it.isNull(0)) it.longValue(0) else null } ?: break
            if (ArchiveDatabase.folder.usableSpace < MIN_FREE_BYTES) throw ArchiveException("Not enough space to import the archive")
            db.savepoint {
                step.copy(position, last, base).forEach { db.finish(it) }
                db.finish("UPDATE entiny_imports SET cursor = $last $key", *state)
            }
            position = last
        }
        val missing = step.missing?.let { db.executeInt(it) } ?: 0
        if (missing > 0) {
            db.finish("DELETE FROM entiny_imports $key", *state)
            throw ArchiveException("$missing rows of ${step.table} were not imported")
        }
        db.finish("UPDATE entiny_imports SET done = 1 $key", *state)
    }

    // entiny: exec ignores a busy database, a copy must not
    private fun SQLiteDatabase.finish(sql: String, vararg args: Any?) {
        val statement = executeFast(sql)
        try {
            statement.query(args)
            check(statement.step() == 1) { "Database is busy" }
        } finally {
            statement.dispose()
        }
    }
}

// entiny: what the user erases also leaves the old tables, or an older app version would bring it back
internal fun Archive.forgetLegacy(sql: String, vararg args: Any?) {
    if (account < 0) return
    val legacy = MessagesStorage.getInstance(account).database ?: return
    runCatching { legacy.exec(sql, *args) }.onFailure { FileLog.e("Old archive rows were not erased", it) }
}
