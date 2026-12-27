package desu.inugram.helpers.archive

import desu.inugram.helpers.exec
import desu.inugram.helpers.savepoint
import desu.inugram.helpers.useCursor
import java.io.File
import java.util.concurrent.atomic.AtomicLongArray
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.SQLite.SQLiteException
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserConfig

// entiny: account is the slot whose stock database still holds the old copy, or -1 for a user who is not signed in
class Archive internal constructor(val account: Int, val userId: Long, val db: SQLiteDatabase) {
    internal val own = "user_id = $userId"
}

// entiny: never an SQLiteException, stock would take "malformed" from the archive for its own database and reset it
class ArchiveException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

// entiny: one file and one connection for every account, outside the folders stock and "clear cache" delete
object ArchiveDatabase {
    // entiny: one list per version, applied in order; a released list never changes
    private val MIGRATIONS = listOf(listOf(
        "CREATE TABLE entiny_deleted(user_id INTEGER NOT NULL, dialog_id INTEGER NOT NULL, msg_id INTEGER NOT NULL, from_id INTEGER, " +
            "date INTEGER, deleted_at INTEGER, text TEXT, media_path TEXT, message BLOB, PRIMARY KEY(user_id, dialog_id, msg_id))",
        "CREATE INDEX idx_entiny_deleted_dialog_date ON entiny_deleted(user_id, dialog_id, date, msg_id)",
        "CREATE INDEX idx_entiny_deleted_date ON entiny_deleted(user_id, date)",
        "CREATE INDEX idx_entiny_deleted_deleted_at ON entiny_deleted(user_id, deleted_at)",
        "CREATE INDEX idx_entiny_deleted_media ON entiny_deleted(media_path)",
        "CREATE TABLE entiny_edits(id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER NOT NULL, dialog_id INTEGER NOT NULL, " +
            "msg_id INTEGER NOT NULL, from_id INTEGER DEFAULT 0, date INTEGER, archived_at INTEGER, text TEXT, entities BLOB, media BLOB, media_path TEXT)",
        "CREATE INDEX idx_entiny_edits_message ON entiny_edits(user_id, dialog_id, msg_id, date)",
        "CREATE INDEX idx_entiny_edits_dialog_date ON entiny_edits(user_id, dialog_id, date)",
        "CREATE INDEX idx_entiny_edits_date ON entiny_edits(user_id, date)",
        "CREATE INDEX idx_entiny_edits_archived_at ON entiny_edits(user_id, archived_at)",
        "CREATE INDEX idx_entiny_edits_media ON entiny_edits(media_path)",
        "CREATE TABLE entiny_media_tasks(user_id INTEGER NOT NULL, dialog_id INTEGER NOT NULL, msg_id INTEGER NOT NULL, " +
            "attempts INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(user_id, dialog_id, msg_id))",
        "CREATE TABLE entiny_kept_media(user_id INTEGER NOT NULL, dialog_id INTEGER NOT NULL, msg_id INTEGER NOT NULL, " +
            "name TEXT NOT NULL, path TEXT, PRIMARY KEY(user_id, dialog_id, msg_id, name))",
        "CREATE TABLE entiny_imports(user_id INTEGER NOT NULL, source TEXT NOT NULL, name TEXT NOT NULL, cursor INTEGER NOT NULL, " +
            "base INTEGER NOT NULL, done INTEGER NOT NULL, PRIMARY KEY(user_id, source, name))",
    ), listOf(
        "CREATE TABLE entiny_files(key TEXT PRIMARY KEY, path TEXT NOT NULL, source TEXT, size INTEGER NOT NULL DEFAULT 0, " +
            "state INTEGER NOT NULL, attempts INTEGER NOT NULL DEFAULT 0, used_at INTEGER NOT NULL DEFAULT 0)",
        "CREATE INDEX idx_entiny_files_age ON entiny_files(state, used_at, size)",
        "CREATE INDEX idx_entiny_files_path ON entiny_files(path)",
        "ALTER TABLE entiny_deleted RENAME COLUMN media_path TO file_key",
        "ALTER TABLE entiny_edits RENAME COLUMN media_path TO file_key",
        "UPDATE entiny_deleted SET file_key = NULL WHERE file_key = ''",
        "UPDATE entiny_edits SET file_key = NULL WHERE file_key = ''",
        "INSERT INTO entiny_files(key, path, state, used_at) SELECT file_key, file_key, ${ArchiveFiles.LEGACY}, MAX(t) FROM (" +
            "SELECT file_key, COALESCE(deleted_at, date, 0) AS t FROM entiny_deleted WHERE file_key IS NOT NULL UNION ALL " +
            "SELECT file_key, COALESCE(archived_at, date, 0) FROM entiny_edits WHERE file_key IS NOT NULL) GROUP BY file_key",
    ), listOf(
        "CREATE INDEX IF NOT EXISTS idx_entiny_files_source ON entiny_files(source) WHERE source IS NOT NULL",
    ))
    private val VERSION = MIGRATIONS.size

    internal val folder: File
        get() = File(ApplicationLoader.applicationContext.noBackupFilesDir, "entiny")
    private val file: File
        get() = File(folder, "archive.db")

    private val lock = Any()
    private var database: SQLiteDatabase? = null
    private var depth = 0

    // entiny: set when stock opens the slot's database, so work queued before a login or logout never lands on the wrong user
    private val owners = AtomicLongArray(UserConfig.MAX_ACCOUNT_COUNT)

    @Volatile
    private var opened = false
    private val found by lazy { file.exists() }

    internal fun exists(): Boolean = opened || found

    internal fun owner(account: Int): Long = owners.get(account)

    internal fun unbind(account: Int) = owners.set(account, 0L)

    // entiny: runs on the storage queue inside stock openDatabase and must not throw into it
    internal fun bind(account: Int, storage: MessagesStorage) {
        try {
            val userId = signedInUser(account)
            owners.set(account, userId)
            ArchiveErase.resume(account, userId)
            ArchiveImport.start(account, userId, storage)
        } catch (e: Throwable) {
            FileLog.e("Archive was not prepared", e)
        }
        ArchiveFiles.onArchiveOpened(account, storage)
    }

    internal fun signedInUser(account: Int): Long {
        val config = UserConfig.getInstance(account)
        if (!config.isConfigLoaded) config.loadConfig()
        return config.clientUserId
    }

    // entiny: null means nothing was ever archived; reading does not create the file
    internal fun <T> read(account: Int, block: (Archive) -> T): T? = synchronized(lock) {
        if (database == null && !exists()) null else use { block(archive(account, it)) }
    }

    // entiny: one transaction; it either commits as a whole or throws ArchiveException
    internal fun <T> write(account: Int, block: (Archive) -> T): T = use { db ->
        val archive = archive(account, db)
        db.savepoint { block(archive) }
    }

    private fun archive(account: Int, db: SQLiteDatabase): Archive {
        val userId = owners.get(account)
        if (userId == 0L) throw ArchiveException("Archive slot $account has no owner")
        return Archive(account, userId, db)
    }

    internal fun <T> use(block: (SQLiteDatabase) -> T): T = synchronized(lock) {
        depth++
        try {
            block(database ?: connect())
        } catch (e: Throwable) {
            if (depth == 1) settle(e)
            throw e as? ArchiveException ?: ArchiveException("Archive is unavailable", e)
        } finally {
            depth--
        }
    }

    internal fun disconnect() = synchronized(lock) {
        database?.close()
        database = null
    }

    // entiny: gives freed pages back and drops the erased rows from the write-ahead log
    internal fun compact() {
        if (!exists()) return
        runCatching {
            use { db ->
                val vacuum = db.executeFast("PRAGMA incremental_vacuum")
                try {
                    while (vacuum.step() == 0) Unit
                } finally {
                    vacuum.dispose()
                }
                db.exec("PRAGMA wal_checkpoint(TRUNCATE)")
            }
        }.onFailure { FileLog.e(it) }
    }

    private fun connect(): SQLiteDatabase {
        if (!folder.isDirectory && !folder.mkdirs()) throw ArchiveException("Archive folder is not writable")
        val db = try {
            open(file)
        } catch (e: SQLiteException) {
            if (!isCorruption(e)) throw e
            setAside()
            open(file)
        }
        database = db
        opened = true
        return db
    }

    private fun open(file: File): SQLiteDatabase {
        val db = SQLiteDatabase(file.path)
        try {
            // entiny: auto_vacuum only takes effect before the first table and before WAL
            for (pragma in arrayOf("auto_vacuum = INCREMENTAL", "secure_delete = ON", "temp_store = MEMORY", "journal_mode = WAL", "journal_size_limit = 10485760")) {
                db.exec("PRAGMA $pragma")
            }
            val version = db.executeInt("PRAGMA user_version") ?: 0
            if (version > VERSION) throw ArchiveException("Archive version $version is newer than this app")
            if (version < VERSION) db.savepoint {
                for (statements in MIGRATIONS.drop(version)) statements.forEach { db.exec(it) }
                db.exec("PRAGMA user_version = $VERSION")
            }
            return db
        } catch (e: Throwable) {
            db.close()
            throw e
        }
    }

    private fun settle(error: Throwable) {
        val db = database ?: return
        if (db.tryTransactionState() == 2 && runCatching { db.exec("ROLLBACK") }.isFailure) {
            disconnect()
        } else if (isCorruption(error) && !isHealthy(db)) {
            disconnect()
            runCatching { setAside() }.onFailure { FileLog.e(it) }
        }
    }

    // entiny: an attached database fails with the same words, only the archive's own pages count
    private fun isHealthy(db: SQLiteDatabase): Boolean = runCatching {
        db.queryFinalized("PRAGMA main.quick_check(1)").useCursor { it.next() && it.stringValue(0) == "ok" }
    }.getOrDefault(false)

    internal fun isCorruption(error: Throwable): Boolean = generateSequence(error) { it.cause }.any {
        it is SQLiteException && it.message.orEmpty().let { text -> "malformed" in text || "not a database" in text }
    }

    // entiny: the damaged file stays next to a new one, and the rows still in the stock database are imported again at the next start
    private fun setAside() {
        FileLog.e("Archive database is damaged, starting a new one")
        dropDamaged()
        if (!file.renameTo(File(folder, "archive-damaged.db"))) throw ArchiveException("Damaged archive could not be moved")
        File("${file.path}-wal").renameTo(File(folder, "archive-damaged.db-wal"))
        File("${file.path}-shm").delete()
    }

    internal fun dropDamaged() {
        for (suffix in arrayOf("", "-wal", "-shm")) File(folder, "archive-damaged.db$suffix").delete()
    }
}
