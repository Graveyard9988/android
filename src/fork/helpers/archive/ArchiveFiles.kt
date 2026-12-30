package desu.inugram.helpers.archive

import android.os.Environment
import android.os.Looper
import android.system.Os
import android.system.OsConstants
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.exec
import desu.inugram.helpers.readList
import desu.inugram.helpers.savepoint
import desu.inugram.ui.settings.ArchiveLimitsActivity
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.AutoDeleteMediaTask
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.DispatchQueue
import org.telegram.messenger.DownloadController
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.LaunchActivity
import org.telegram.ui.PhotoViewer

// entiny: the archive owns a file exactly when entiny_files has a READY row for it; everything else belongs to telegram and its cleaners
object ArchiveFiles {
    internal const val PENDING = 0
    private const val READY = 1
    // entiny: recorded before entiny_files existed, still at its old path
    internal const val LEGACY = 2
    internal const val EXPORT_INDEX = "archive.json"

    private const val GIB = 1024L * 1024 * 1024
    const val DEFAULT_LIMIT_GB = 5
    private val LIMITS_GB = intArrayOf(1, 2, 5, 10)

    internal const val STARTUP_DELAY_MS = 20_000L
    private const val SWEEP_DELAY_MS = 2_000L
    private const val MIN_FREE_BYTES = 64L * 1024 * 1024
    private const val PARTIAL = ".partial"
    private const val BATCH = 100
    private const val MAX_ATTEMPTS = 3
    private val THUMB_TYPES = setOf("s", "m", "i", "j")
    private val STICKER_EXTENSIONS = setOf("webp", "tgs", "webm")
    private val UNSAFE_NAME = Regex("[\\\\/:*?\"<>|\\x00-\\x1f]")

    private class Row(val key: String, val path: String, val source: String?, val size: Long, val state: Int, val attempts: Int)
    private class Place(val path: String, val source: String?)

    // entiny: every file operation runs on this one thread, database locks stay short
    private val queue by lazy { DispatchQueue("inuArchiveMedia") }
    private val places = android.util.LruCache<String, Place>(2048)
    private var used = -1L
    private val reserved = HashMap<String, Long>()

    internal fun post(delay: Long = 0L, block: () -> Unit) {
        queue.postRunnable({ runCatching(block).onFailure { FileLog.e("Archive file work failed", it) } }, delay)
    }

    // region folders

    private val downloads: File
        get() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    private fun rootPath(): File? = ApplicationLoader.applicationContext.getExternalFilesDir(null)?.let { File(it, "archive") }

    private fun root(): File? = runCatching {
        rootPath()?.takeIf { (it.isDirectory || it.mkdirs()) && File(it, ".nomedia").let { mark -> mark.exists() || mark.createNewFile() } }
    }.getOrNull()

    private fun privateRoot() = File(ApplicationLoader.applicationContext.filesDir, "entinyGram/media")

    // entiny: older versions copied into account_ folders here; those files stay where they are
    private fun savedRoots() = listOf(File(downloads, "entinyGram/Saved Attachments"), privateRoot())

    private fun canonical(file: File?): String? = file?.let { runCatching { it.canonicalPath }.getOrNull() }

    // entiny: java.nio.file is missing below android 8 and desugaring does not bring it
    private fun isRegular(file: File): Boolean = runCatching { OsConstants.S_ISREG(Os.lstat(file.path).st_mode) }.getOrDefault(false)

    @JvmStatic
    fun isOwned(file: File): Boolean {
        if (file.name == ".nomedia") return false
        val folder = canonical(file.parentFile)?.let(::File) ?: return false
        if (folder.path == canonical(rootPath())) return true
        return folder.name.startsWith("account_") && savedRoots().any { canonical(it) == folder.parent }
    }

    // entiny: stickers are shared by every chat, public gallery folders and files outside telegram's folders belong to the user
    private fun isMovable(file: File): Boolean {
        if (file.extension.lowercase() in STICKER_EXTENSIONS || isOwned(file)) return false
        val path = canonical(file) ?: return false
        val telegram = intArrayOf(
            FileLoader.MEDIA_DIR_IMAGE, FileLoader.MEDIA_DIR_AUDIO, FileLoader.MEDIA_DIR_VIDEO,
            FileLoader.MEDIA_DIR_DOCUMENT, FileLoader.MEDIA_DIR_FILES, FileLoader.MEDIA_DIR_CACHE,
        ).map { FileLoader.getDirectory(it) }
        val old = setOf("entinyGram", InuConfig.DOWNLOAD_DIRECTORY.value).map { File(downloads, "$it/media") }
        return (telegram + old + privateRoot()).any { folder -> canonical(folder)?.let { path.startsWith(it + File.separator) } == true }
    }

    private fun fileName(key: String): String {
        val name = if ('/' in key) "${Utilities.MD5(key).take(8)}_${File(key).name}" else key
        val safe = name.replace(UNSAFE_NAME, "_")
        return if (safe.toByteArray().size <= 200) safe else Utilities.MD5(key) + "." + safe.substringAfterLast('.', "bin").take(10)
    }

    // endregion
    // region files stock cleaners must leave alone until they are in the archive

    @Volatile
    private var awaited: MutableSet<String> = newNames()
    private val unimported = ConcurrentHashMap<Int, Set<String>>()
    private val guarded = Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())

    private fun newNames(): MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    @JvmStatic
    fun isAwaited(file: File): Boolean = file.name in awaited || isUnimported(file)

    private fun isUnimported(file: File): Boolean = unimported.values.any { file.name in it }

    // entiny: an archive that does not open blocks the cleaners only while some file is known to be on its way
    @JvmStatic
    fun isReady(): Boolean =
        isLoaded() || !InuConfig.ARCHIVE_KEPT_MEDIA_PRESENT.value && (InuConfig.ARCHIVE_FILES_SETTLED.value || !ArchiveDatabase.exists())

    private fun isLoaded(): Boolean =
        guarded.isNotEmpty() && (0 until UserConfig.MAX_ACCOUNT_COUNT).all { !UserConfig.getInstance(it).isClientActivated || it in guarded }

    @JvmStatic
    fun mayDelete(file: File): Boolean = !isAwaited(file) && isReady()

    private fun loadAwaited() = ArchiveDatabase.use { db ->
        val names = newNames()
        db.readList("SELECT source FROM entiny_files WHERE state = $PENDING AND source IS NOT NULL") { names.add(File(it.stringValue(0)).name) }
        db.readList("SELECT path FROM entiny_files WHERE state = $LEGACY") { names.add(File(it.stringValue(0)).name) }
        db.readList("SELECT name FROM entiny_kept_media") { names.add(it.stringValue(0)) }
        if (names.isNotEmpty()) setWaiting(true) else settle()
        // entiny: a download has no source yet, its name is only guarded until the next start
        db.readList("SELECT path FROM entiny_files WHERE state = $PENDING AND source IS NULL") { names.add(File(it.stringValue(0)).name) }
        awaited = names
    }

    private fun settle() {
        if (unimported.isEmpty() && isLoaded()) setWaiting(false)
    }

    private fun setWaiting(waiting: Boolean) {
        if (InuConfig.ARCHIVE_FILES_SETTLED.value == waiting) InuConfig.ARCHIVE_FILES_SETTLED.value = !waiting
        if (!waiting && InuConfig.ARCHIVE_KEPT_MEDIA_PRESENT.value) InuConfig.ARCHIVE_KEPT_MEDIA_PRESENT.value = false
    }

    // entiny: runs on the storage queue inside stock openDatabase and must not throw into it
    internal fun onArchiveOpened(account: Int, storage: MessagesStorage) {
        try {
            if (ArchiveImport.isComplete(account)) {
                unimported.remove(account)
            } else {
                val names = HashSet<String>()
                val db = storage.database
                db.readList("SELECT name FROM inu_kept_media") { names.add(it.stringValue(0)) }
                for (table in arrayOf("inu_deleted_messages", "inu_edit_history")) {
                    db.readList("SELECT media_path FROM $table WHERE media_path != ''") { names.add(File(it.stringValue(0)).name) }
                }
                unimported[account] = names
            }
            if (ArchiveDatabase.exists()) {
                loadAwaited()
                queue.cancelRunnable(startup)
                queue.postRunnable(startup, STARTUP_DELAY_MS)
            }
            guarded.add(account)
        } catch (e: Throwable) {
            FileLog.e("Archive files were not prepared", e)
        }
    }

    // endregion
    // region rows

    private const val COLUMNS = "f.key, f.path, f.source, f.size, f.state, f.attempts"

    private fun rows(db: SQLiteDatabase, where: String, vararg args: Any?): List<Row> =
        db.readList("SELECT $COLUMNS FROM entiny_files f WHERE $where", *args) { c ->
            Row(c.stringValue(0), c.stringValue(1), if (c.isNull(2)) null else c.stringValue(2), c.longValue(3), c.intValue(4), c.intValue(5))
        }

    private fun row(db: SQLiteDatabase, key: String): Row? = rows(db, "f.key = ?", key).firstOrNull()

    private fun existing(path: String): File? = File(path).takeIf { it.isFile && it.length() > 0 }

    // entiny: a file that is being moved is at one of its two paths, so the target is asked twice
    private fun existing(path: String, source: String?): File? =
        existing(path) ?: source?.let { existing(it) ?: existing(path) }

    // entiny: called while the row is read under the database lock; a place already known is never older than the row
    internal fun remember(key: String, path: String, source: String?) {
        if (places.get(key) == null) places.put(key, Place(path, source))
    }

    internal fun find(key: String): File? = places.get(key)?.let { existing(it.path, it.source) }

    private fun insert(db: SQLiteDatabase, key: String, path: String, source: File?, state: Int, attempts: Int, usedAt: Long) {
        db.exec(
            "INSERT OR REPLACE INTO entiny_files(key, path, source, size, state, attempts, used_at) VALUES(?, ?, ?, ?, ?, ?, ?)",
            key, path, source?.absolutePath, source?.length() ?: 0L, state, attempts, usedAt,
        )
        places.put(key, Place(path, source?.absolutePath))
        guard(source ?: File(path))
    }

    private fun guard(file: File) {
        setWaiting(true)
        awaited.add(file.name)
    }

    private fun markReady(db: SQLiteDatabase, key: String, target: File, size: Long) {
        db.exec("UPDATE entiny_files SET path = ?, source = NULL, size = ?, state = $READY WHERE key = ?", target.absolutePath, size, key)
        places.put(key, Place(target.absolutePath, null))
    }

    // entiny: the file goes first, a row left without its file is dropped by the next sweep or eviction
    private fun remove(db: SQLiteDatabase, row: Row): Boolean {
        val file = File(row.path)
        if (isOwned(file) && file.exists() && (isUnimported(file) || !file.delete())) return false
        db.exec("DELETE FROM entiny_files WHERE key = ?", row.key)
        places.remove(row.key)
        used = -1L
        return true
    }

    // endregion
    // region saving

    internal class Plan(val key: String, val target: File, val source: File?, private val download: Download?, val message: TLRPC.Message) {
        internal fun start(account: Int) {
            if (source != null) post { store(key, isMovable(source) && message.ttl == 0 && MessageObject.getMedia(message)?.ttl_seconds == 0) }
            else if (download != null) startFetch(account, key, message, download)
        }
    }

    internal fun isUsable(file: File, message: TLRPC.Message): Boolean {
        if (!file.isFile || file.length() <= 0 || file.name.endsWith(".enc")) return false
        val expected = MessageObject.getMedia(message)?.document?.size ?: 0L
        return expected <= 0 || file.length() == expected
    }

    // entiny: same pick as stock getPathToMessage, so the archive downloads and looks for one size
    private fun targetPhotoSize(photo: TLRPC.Photo?): TLRPC.PhotoSize? =
        FileLoader.getClosestPhotoSizeWithSize(photo?.sizes, AndroidUtilities.getPhotoSize(true), false, null, true)?.takeIf(::isFullPhoto)

    private fun isFullPhoto(size: TLRPC.PhotoSize): Boolean =
        size !is TLRPC.TL_photoSizeEmpty && size !is TLRPC.TL_photoStrippedSize &&
            size !is TLRPC.TL_photoCachedSize && size !is TLRPC.TL_photoPathSize && size.type !in THUMB_TYPES

    // entiny: a full photo of another resolution is fine, thumbnails never
    private fun fullPhotoSizes(photo: TLRPC.Photo?): List<TLRPC.PhotoSize> {
        val full = photo?.sizes.orEmpty().filter(::isFullPhoto).sortedByDescending { maxOf(it.w, it.h) }
        return (listOfNotNull(targetPhotoSize(photo)) + full).distinct()
    }

    // entiny: one content has one key; media that never reached the server has no id of its own and is not shared
    private fun keyOf(media: TLRPC.MessageMedia, source: File?): String {
        val document = media.document
        val name = if (document != null) {
            if (document.id == 0L) null else FileLoader.getAttachFileName(document)
        } else {
            fullPhotoSizes(media.photo).firstOrNull()
                ?.takeIf { size -> size.location?.let { it.volume_id != Int.MIN_VALUE.toLong() } == true }?.let { FileLoader.getAttachFileName(it) }
        }
        if (!name.isNullOrEmpty()) return name
        return "m_${UUID.randomUUID()}" + source?.extension?.takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty()
    }

    private fun locate(account: Int, message: TLRPC.Message): File? {
        val media = MessageObject.getMedia(message) ?: return null
        val loader = FileLoader.getInstance(account)
        val candidates = sequence<File?> {
            message.attachPath?.takeIf { it.isNotBlank() }?.let { yield(File(it)) }
            if (media.document != null) {
                yield(loader.getPathToMessage(message))
                yield(loader.getPathToMessage(message, true, true))
            } else {
                for (size in fullPhotoSizes(media.photo)) {
                    yield(loader.getPathToAttach(size, null, false, true))
                    yield(loader.getPathToAttach(size, null, true, true))
                }
            }
        }
        return candidates.firstOrNull { it != null && isUsable(it, message) }
    }

    internal fun plan(account: Int, message: TLRPC.Message?, kind: ArchiveScope.Kind): Plan? {
        if (message?.media == null || message.media is TLRPC.TL_messageMediaWebPage || !InuConfig.ARCHIVE_MEDIA_ENABLED.value) return null
        return try {
            val media = MessageObject.getMedia(message) ?: return null
            if (media.document == null && media.photo == null) return null
            if (!ArchiveScope.allows(account, MessageObject.getDialogId(message), message, kind)) return null
            val source = locate(account, message)
            if (source != null && source.length() > ArchiveScope.mediaLimitBytes(false)) return null
            val download = if (source == null && kind == ArchiveScope.Kind.DELETED) downloadOf(account, message) else null
            if (source == null && download == null) return null
            val folder = root() ?: run {
                reportRefusal()
                return null
            }
            val key = keyOf(media, source)
            Plan(key, File(folder, fileName(key)), source, download, message)
        } catch (e: Throwable) {
            FileLog.e("Archive media was not planned", e)
            null
        }
    }

    // entiny: part of the transaction that saves the message; from here on the source is guarded, also after a restart
    internal fun enqueue(archive: Archive, plan: Plan) {
        val now = System.currentTimeMillis() / 1000L
        val row = row(archive.db, plan.key)
        if (row != null && existing(row.path, row.source) != null) {
            archive.db.exec("UPDATE entiny_files SET used_at = ? WHERE key = ?", now, plan.key)
            remember(plan.key, row.path, row.source)
        } else {
            insert(archive.db, plan.key, plan.target.absolutePath, plan.source, PENDING, row?.attempts ?: 0, now)
        }
    }

    private fun store(key: String, movable: Boolean) {
        val row = ArchiveDatabase.use { row(it, key) } ?: return
        if (row.state != PENDING) return
        val target = File(row.path)
        val source = row.source?.let { path -> File(path).takeIf { it.isFile } ?: File(moved[path] ?: path) } ?: return
        if (!source.isFile) {
            if (row.size > 0 && target.length() == row.size) finish(row, target, row.size) else retryAsDownload(row)
            used = -1L
            return
        }
        val size = source.length()
        if (target.length() != size && !admit(size)) return drop(row)
        if (!transfer(row, source, target, movable)) return reportRefusal()
        if (used >= 0) used += size
    }

    private fun finish(row: Row, target: File, size: Long) = ArchiveDatabase.use { markReady(it, row.key, target, size) }

    private fun drop(row: Row) {
        ArchiveDatabase.use { remove(it, row) }
        loadAwaited()
    }

    private fun retryAsDownload(row: Row) = ArchiveDatabase.use { db ->
        if (db.executeInt("SELECT 1 FROM entiny_deleted WHERE file_key = ? LIMIT 1", row.key) == null) {
            remove(db, row)
        } else {
            db.exec("UPDATE entiny_files SET source = NULL, size = 0 WHERE key = ?", row.key)
        }
    }

    // entiny: another record still points at this very file and will take it itself
    private fun isShared(db: SQLiteDatabase, row: Row, source: File): Boolean {
        val path = source.absolutePath
        return isUnimported(source) || rows(db, "f.path = ? AND f.key != ? AND f.state != $READY LIMIT 1", path, row.key).isNotEmpty() ||
            rows(db, "f.state = $PENDING AND f.source = ? AND f.key != ? LIMIT 1", path, row.key).isNotEmpty()
    }

    // entiny: a player may open the file again by its path, an upload certainly does
    private fun isBusy(file: File): Boolean =
        file.absolutePath in AutoDeleteMediaTask.usingFilePaths || MediaController.getInstance().playingMessageObject != null ||
            PhotoViewer.hasInstance() && PhotoViewer.getInstance().isVisible() || PhotoViewer.getPipInstance() != null

    // entiny: a record planned from a path that was renamed a moment later still finds its file here
    private val moved = ConcurrentHashMap<String, String>()

    // entiny: the source is given up only under the lock, after the archive committed its own whole file and nobody else asked for this one
    private fun transfer(row: Row, source: File, target: File, movable: Boolean): Boolean {
        var size = source.length()
        if (size <= 0) return false
        val move = movable && !isOwned(source) && !isBusy(source)
        if (target.length() != size) {
            if (move && ArchiveDatabase.use { !isShared(it, row, source) && source.renameTo(target) }) {
                if (moved.size >= 1000) moved.clear()
                moved[source.absolutePath] = target.absolutePath
                size = target.length()
            } else if (!copy(source, target)) return false
        }
        syncFolder(target)
        if (target.length() != size) return false
        ArchiveDatabase.use { db ->
            markReady(db, row.key, target, size)
            if (!isShared(db, row, source)) {
                if (move) source.delete()
                awaited.remove(source.name)
                if (awaited.isEmpty()) settle()
            }
        }
        return true
    }

    private fun syncFolder(target: File) {
        runCatching {
            val folder = Os.open(target.parent, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(folder)
            } finally {
                Os.close(folder)
            }
        }
    }

    private fun copy(source: File, target: File): Boolean = copy(target, source.length()) { source.inputStream() }

    private fun copy(target: File, size: Long, open: () -> InputStream): Boolean {
        val partial = File(target.path + PARTIAL)
        return try {
            if ((target.parentFile?.usableSpace ?: 0L) < size + MIN_FREE_BYTES) return false
            open().use { input ->
                FileOutputStream(partial).use { output ->
                    // entiny: an imported stream may be longer than it claims
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (written <= size) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                    }
                    output.fd.sync()
                }
            }
            partial.length() == size && partial.renameTo(target)
        } catch (e: Throwable) {
            FileLog.e("Archive file was not copied", e)
            false
        } finally {
            partial.delete()
        }
    }

    // entiny: media queue only, so no sweep runs between this and keepImported
    internal fun stageImport(key: String, size: Long, open: () -> InputStream): File? {
        ArchiveDatabase.use { row(it, key) }?.let { row -> existing(row.path, row.source)?.let { return it } }
        if (key.isBlank() || key == "." || key == ".." || key == ".nomedia" || key.endsWith(PARTIAL) || size <= 0) return null
        val target = root()?.let { File(it, fileName(key)) }
        if (target != null && target.length() == size) return target
        // entiny: unlike a new download, an import never evicts what is already kept
        if (target == null || usedBytes() + size > limitBytes() || !copy(target, size, open)) return null
        if (used >= 0) used += size
        return target
    }

    internal fun keepImported(db: SQLiteDatabase, key: String, file: File) {
        if (row(db, key)?.let { existing(it.path, it.source) } != null) return
        insert(db, key, file.absolutePath, null, READY, 0, System.currentTimeMillis() / 1000L)
        markReady(db, key, file, file.length())
    }

    // endregion
    // region limit

    fun limitOptions(): IntArray = LIMITS_GB

    // entiny: older versions stored -1 for a pause and 0 for no limit
    fun normalizeLimit(gb: Int): Int = if (gb > 0) gb else DEFAULT_LIMIT_GB

    fun limitLabel(gb: Int): String = AndroidUtilities.formatFileSize(normalizeLimit(gb) * GIB)

    private fun limitBytes(): Long = normalizeLimit(InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value) * GIB

    private fun usedBytes(): Long {
        if (used < 0) {
            var bytes = 0L
            val legacy = ArchiveDatabase.use { db ->
                bytes = db.readList("SELECT COALESCE(SUM(size), 0) FROM entiny_files WHERE state = $READY") { it.longValue(0) }.first()
                db.readList("SELECT path FROM entiny_files WHERE state = $LEGACY") { it.stringValue(0) }
            }
            for (path in legacy) bytes += File(path).length()
            used = bytes
        }
        return used
    }

    // entiny: an archive that is over the limit already takes nothing new, only the user may have it cut down
    private fun admit(size: Long): Boolean {
        val limit = limitBytes()
        val current = usedBytes()
        if (current <= limit && size <= limit) {
            val waiting = reserved.values.sum()
            evict(current + waiting + size - limit)
            if (usedBytes() + waiting + size <= limit) return true
        }
        reportRefusal()
        return false
    }

    private fun evict(excess: Long) {
        var left = excess
        var stuck = 0
        while (left > 0) {
            val oldest = ArchiveDatabase.use { rows(it, "f.state = $READY ORDER BY f.used_at, f.size, f.key LIMIT $BATCH OFFSET ?", stuck) }
            if (oldest.isEmpty()) return
            ArchiveDatabase.use { db ->
                db.savepoint {
                    for (row in oldest) {
                        if (left <= 0) break
                        if (remove(db, row)) left -= row.size else stuck++
                    }
                }
            }
        }
    }

    internal fun isOverLimit(gb: Int, onResult: (Boolean) -> Unit) = post {
        val over = runCatching { ArchiveDatabase.exists() && usedBytes() > normalizeLimit(gb) * GIB }.onFailure { FileLog.e(it) }.getOrDefault(false)
        AndroidUtilities.runOnUIThread { onResult(over) }
    }

    // entiny: called only after the user agreed to the limit
    internal fun applyLimit(done: () -> Unit) = post {
        if (ArchiveDatabase.exists()) evict(usedBytes() - limitBytes())
        AndroidUtilities.runOnUIThread(done)
    }

    private var refusalShown = false

    // entiny: once per app start, and only when there is a screen to show it on
    private fun reportRefusal() = AndroidUtilities.runOnUIThread {
        if (refusalShown || ApplicationLoader.mainInterfacePaused) return@runOnUIThread
        val fragment = LaunchActivity.getSafeLastFragment() ?: return@runOnUIThread
        refusalShown = true
        BulletinFactory.global().createSimpleBulletin(
            R.raw.info, LocaleController.getString(R.string.InuArchiveMediaRefused), LocaleController.getString(R.string.InuArchiveMediaReview),
        ) { fragment.presentFragment(ArchiveLimitsActivity()) }.show()
    }

    // endregion
    // region startup and cleanup

    private val startup = Runnable {
        if (!ArchiveDatabase.exists()) return@Runnable
        for (step in listOf(::dropOldMirror, ::dropPartials, ::drainLegacyTables, ::sweep, ::adoptLegacyFiles, ::resumeMoves, ::loadAwaited)) {
            runCatching { step() }.onFailure { FileLog.e("Archive startup step failed", it) }
        }
        post { resumeDownloads("") }
    }

    private fun dropOldMirror() {
        val index = File(ApplicationLoader.applicationContext.filesDir, "entinyGram/mirror_index.tsv")
        if (!index.exists()) return
        for (dir in setOf("entinyGram", InuConfig.DOWNLOAD_DIRECTORY.value)) File(downloads, "$dir/Ghosts").deleteRecursively()
        index.delete()
    }

    private fun dropPartials() {
        for (folder in folders {}) folder.listFiles { file -> file.name.endsWith(PARTIAL) }?.forEach { it.delete() }
    }

    // entiny: files that were only protected by name become records of their own, the rest goes back to telegram
    private fun drainLegacyTables() {
        while (true) {
            val messages = ArchiveDatabase.use { ArchiveStore.legacyMedia(it, BATCH) }
            if (messages.isEmpty()) return
            val folder = root() ?: return
            val found = messages.map { item ->
                val message = item.message
                val media = message?.let { MessageObject.getMedia(it) }
                if (message == null) item.paths.mapNotNull { existing(it) }.maxByOrNull { it.length() }
                else if (media == null || media.document == null && media.photo == null) null
                else locate(accountOf(item.userId) ?: 0, message) ?: item.paths.map(::File).firstOrNull { isMainFile(it, media) && isUsable(it, message) }
            }
            ArchiveDatabase.use { db ->
                db.savepoint {
                    messages.forEachIndexed { index, item ->
                        val source = found[index]
                        val media = item.message?.let { MessageObject.getMedia(it) }
                        val key = if (media != null) keyOf(media, source) else source?.name
                        if (item.archived && key != null && item.fileKey?.let { hasFile(db, it) } != true && (source != null || item.attempts != null || hasFile(db, key))) {
                            if (!hasFile(db, key)) {
                                if (source != null) insert(db, key, source.absolutePath, null, LEGACY, 0, item.deletedAt)
                                else insert(db, key, File(folder, fileName(key)).absolutePath, null, PENDING, item.attempts ?: 0, item.deletedAt)
                            }
                            ArchiveStore.setFileKey(db, item, key)
                        }
                        ArchiveStore.deleteLegacyMedia(db, item)
                    }
                }
            }
        }
    }

    private fun hasFile(db: SQLiteDatabase, key: String): Boolean = row(db, key)?.let { existing(it.path, it.source) } != null

    private fun isMainFile(file: File, media: TLRPC.MessageMedia): Boolean =
        media.document != null || fullPhotoSizes(media.photo).any { FileLoader.getAttachFileName(it) == file.name }

    // entiny: the target name depends only on the key, so a move cut off before its commit is found again
    private fun adoptLegacyFiles() {
        val folder = root() ?: return
        var after = ""
        while (true) {
            val batch = ArchiveDatabase.use { rows(it, "f.state = $LEGACY AND f.key > ? ORDER BY f.key LIMIT $BATCH", after) }
            if (batch.isEmpty()) {
                used = -1L
                return
            }
            after = batch.last().key
            val (own, foreign) = batch.partition { isOwned(File(it.path)) }
            val settled = own.map { it.key to File(it.path) }.filter { (_, file) -> file.isFile || isGone(file) }
            ArchiveDatabase.use { db -> db.savepoint { for ((key, file) in settled) markReady(db, key, file, file.length()) } }
            for (row in foreign) runCatching { adopt(row, File(folder, fileName(row.key))) }.onFailure { FileLog.e("Archive file was not moved", it) }
        }
    }

    private fun adopt(row: Row, target: File) {
        val source = File(row.path)
        if (!source.isFile) {
            if (target.length() > 0) finish(row, target, target.length()) else if (isGone(source)) finish(row, source, 0L)
            return
        }
        places.put(row.key, Place(target.absolutePath, source.absolutePath))
        transfer(row, source, target, isMovable(source))
    }

    // entiny: a folder that is there and readable tells a deleted file from a removed card
    private fun isGone(file: File): Boolean = !file.exists() && file.parentFile?.let { it.isDirectory && it.canRead() } == true

    // entiny: the reason a move was cut off is unknown, so the source is only copied and left to telegram
    private fun resumeMoves() {
        for (row in ArchiveDatabase.use { rows(it, "f.state = $PENDING AND f.source IS NOT NULL") }) {
            runCatching { store(row.key, false) }.onFailure { FileLog.e(it) }
        }
    }

    // entiny: a file goes only after the rows that used it are gone for every account
    private fun sweep() {
        var after = ""
        while (true) {
            val rows = ArchiveDatabase.use { db ->
                rows(
                    db, "f.key > ? AND NOT EXISTS (SELECT 1 FROM entiny_deleted WHERE file_key = f.key) " +
                        "AND NOT EXISTS (SELECT 1 FROM entiny_edits WHERE file_key = f.key) ORDER BY f.key LIMIT $BATCH", after,
                ).also { batch -> if (batch.isNotEmpty()) db.savepoint { batch.forEach { remove(db, it) } } }
            }
            after = rows.lastOrNull()?.key ?: return
        }
    }

    private val sweepTask = Runnable {
        runCatching {
            if (ArchiveDatabase.exists()) {
                sweep()
                loadAwaited()
            }
        }.onFailure { FileLog.e(it) }
    }

    internal fun sweepSoon() {
        queue.cancelRunnable(sweepTask)
        queue.postRunnable(sweepTask, SWEEP_DELAY_MS)
    }

    internal fun eraseUser(userId: Long, done: () -> Unit) = post {
        if (ArchiveDatabase.exists()) sweep()
        for (root in savedRoots()) {
            for (file in File(root, "account_$userId").listFiles().orEmpty()) {
                if (isRegular(file) && isOwned(file) && !isAwaited(file) && recordsOf(file).isEmpty()) file.delete()
            }
        }
        done()
    }

    private fun recordsOf(file: File): List<Row> =
        if (!ArchiveDatabase.exists()) emptyList()
        else ArchiveDatabase.use { rows(it, "f.path = ? OR f.path = ?", file.absolutePath, canonical(file) ?: file.absolutePath) }

    // endregion
    // region files on the settings screens, with and without records

    internal class Usage(
        val count: Int, val bytes: Long, val paused: Boolean, val inaccessible: Boolean, val scannedAt: Long,
        val orphans: List<File>, val orphanBytes: Long,
    )

    // entiny: a file has no record only if every account has already handed its records over
    private fun knownPaths(): Set<String>? {
        if (!ArchiveDatabase.exists() || !isLoaded() || unimported.isNotEmpty()) return null
        val paths = ArchiveDatabase.use { db ->
            db.readList("SELECT path FROM entiny_files UNION ALL SELECT source FROM entiny_files WHERE source IS NOT NULL") { it.stringValue(0) }
        }
        return paths.mapNotNullTo(HashSet()) { canonical(File(it)) }
    }

    internal fun usage(onResult: (Usage) -> Unit) = post {
        val usage = measure()
        AndroidUtilities.runOnUIThread { onResult(usage) }
    }

    internal fun forEachFile(visit: (File, Long) -> Unit): Boolean {
        var complete = true
        for (folder in folders { complete = false }) {
            for (name in names(folder) { complete = false }) {
                if (name == ".nomedia" || name.endsWith(PARTIAL)) continue
                val file = File(folder, name)
                val stat = runCatching { Os.lstat(file.path) }.getOrNull()
                if (stat == null) complete = false
                else if (OsConstants.S_ISREG(stat.st_mode)) visit(file, stat.st_size)
            }
        }
        // entiny: files not yet taken out of telegram's folders are archived too
        runCatching {
            if (!ArchiveDatabase.exists()) return@runCatching
            val paths = ArchiveDatabase.use { db -> db.readList("SELECT path FROM entiny_files WHERE state = $LEGACY") { it.stringValue(0) } }
            for (path in paths) {
                val file = File(path)
                if (!isOwned(file) && file.isFile) visit(file, file.length())
            }
        }.onFailure {
            FileLog.e(it)
            complete = false
        }
        return complete
    }

    private fun folders(onFailure: () -> Unit): List<File> =
        listOfNotNull(rootPath()) + savedRoots().flatMap { root ->
            names(root, onFailure).filter { it.startsWith("account_") }.map { File(root, it) }
        }

    private fun names(folder: File, onFailure: () -> Unit): List<String> {
        val names = runCatching { folder.list() }.getOrNull()
        if (names != null) return names.asList()
        val parent = generateSequence(folder) { it.parentFile }.firstOrNull { it.exists() }
        if (folder.exists() || parent?.canRead() == false) onFailure()
        return emptyList()
    }

    internal fun measure(): Usage {
        val scannedAt = System.currentTimeMillis()
        var count = 0
        var bytes = 0L
        var orphanBytes = 0L
        val orphans = ArrayList<File>()
        val known = runCatching { knownPaths() }.onFailure { FileLog.e(it) }.getOrNull()
        val complete = forEachFile { file, size ->
            count++
            bytes += size
            if (known != null && isOwned(file) && !isAwaited(file) && canonical(file)?.let { it !in known } == true) {
                orphans.add(file)
                orphanBytes += size
            }
        }
        val paused = runCatching { ArchiveDatabase.exists() && usedBytes() > limitBytes() }.onFailure { FileLog.e(it) }.getOrDefault(false)
        return Usage(count, bytes, paused, !complete, scannedAt, orphans, orphanBytes)
    }

    internal fun delete(files: List<File>, done: (Boolean) -> Unit) = post {
        var success = true
        for (batch in files.chunked(BATCH)) {
            val removed = runCatching { batch.count(::deleteFile) == batch.size }.onFailure { FileLog.e(it) }
            success = removed.getOrDefault(false) && success
        }
        AndroidUtilities.runOnUIThread { done(success) }
    }

    private fun deleteFile(file: File): Boolean {
        val records = recordsOf(file)
        if (records.isNotEmpty()) return ArchiveDatabase.use { db -> records.all { remove(db, it) } }
        return isOwned(file) && file.delete()
    }

    internal fun clear(before: Long, done: (Boolean) -> Unit) = post {
        val files = ArrayList<File>()
        val complete = forEachFile { file, _ -> if (file.lastModified() <= before) files.add(file) }
        delete(files) { done(it && complete) }
    }

    // endregion
    // region downloads

    internal class Download(val media: TLRPC.MessageMedia, val document: TLRPC.Document?, val photoSize: TLRPC.PhotoSize?, val name: String, val size: Long)

    private const val FETCH_CHECK_MS = 60_000L
    private const val FETCH_MAX_MS = 30 * 60_000L
    private const val FETCH_HARD_MS = 6 * 60 * 60_000L
    private const val MAX_FETCHES = 8
    private const val MAX_LIVE_FETCHES = MAX_FETCHES * 2

    private val fetches = HashMap<String, Fetch>()
    private val waitingFetches = ArrayDeque<Fetch>()
    private val watchingByAccount = HashMap<Int, HashMap<String, MutableList<Fetch>>>()
    private val fileObservers = HashMap<Int, NotificationCenter.NotificationCenterDelegate>()
    private var activeFetches = 0
    private var liveFetches = 0
    private var nextPage: String? = null

    private fun registerFetchObserver(fetch: Fetch) {
        val byName = watchingByAccount.getOrPut(fetch.account) { HashMap() }
        val list = byName.getOrPut(fetch.targetName) { ArrayList(1) }
        if (fetch !in list) list.add(fetch)
        if (fetch.account !in fileObservers) {
            val account = fetch.account
            val delegate = NotificationCenter.NotificationCenterDelegate { id, _, args ->
                val name = args.getOrNull(0) as? String ?: return@NotificationCenterDelegate
                val targets = watchingByAccount[account]?.get(name)?.toList() ?: return@NotificationCenterDelegate
                val loaded = if (id == NotificationCenter.fileLoaded) args.getOrNull(1) as? File else null
                for (target in targets) target.onFileEvent(loaded)
            }
            val center = NotificationCenter.getInstance(account)
            center.addObserver(delegate, NotificationCenter.fileLoaded)
            center.addObserver(delegate, NotificationCenter.fileLoadFailed)
            fileObservers[account] = delegate
        }
    }

    private fun unregisterFetchObserver(fetch: Fetch) {
        val byName = watchingByAccount[fetch.account] ?: return
        val list = byName[fetch.targetName]
        if (list != null) {
            list.remove(fetch)
            if (list.isEmpty()) byName.remove(fetch.targetName)
        }
        if (byName.isEmpty()) {
            watchingByAccount.remove(fetch.account)
            fileObservers.remove(fetch.account)?.let {
                val center = NotificationCenter.getInstance(fetch.account)
                center.removeObserver(it, NotificationCenter.fileLoaded)
                center.removeObserver(it, NotificationCenter.fileLoadFailed)
            }
        }
    }

    internal fun resetSlot(account: Int) {
        val reset = Runnable {
            waitingFetches.removeAll { it.account == account && !InuHooks.isCurrentSlot(it.account, it.generation) }
            fetches.values.filter { it.account == account && !InuHooks.isCurrentSlot(it.account, it.generation) }.forEach { it.finish() }
            pumpFetches()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) reset.run() else AndroidUtilities.runOnUIThread(reset)
    }

    private fun accountOf(userId: Long): Int? = (0 until UserConfig.MAX_ACCOUNT_COUNT).firstOrNull { ArchiveDatabase.owner(it) == userId }

    // entiny: called on the storage queue, the chat lookup of a cold process only works there
    private fun downloadOf(account: Int, message: TLRPC.Message): Download? {
        if (!InuConfig.ARCHIVE_MEDIA_ENABLED.value || message.media == null || message.media is TLRPC.TL_messageMediaWebPage) return null
        if (!DeletedMessagesHelper.isSaveDeletedEnabled() || !UserConfig.getInstance(account).isClientActivated) return null
        val dialogId = MessageObject.getDialogId(message)
        if (DialogObject.isEncryptedDialog(dialogId) || !ArchiveScope.allows(account, dialogId, message)) return null
        if (dialogId < 0 && ArchiveScope.chat(account, -dialogId).let { it == null || (ChatObject.isPublic(it) && !InuConfig.ARCHIVE_MEDIA_PUBLIC.value) }) return null
        val media = MessageObject.getMedia(message) ?: return null
        if (media.ttl_seconds != 0) return null
        val document = media.document
        val photoSize = if (document == null) targetPhotoSize(media.photo) else null
        val size = document?.size ?: photoSize?.size?.toLong() ?: return null
        val name = FileLoader.getAttachFileName(document ?: photoSize)
        if (size <= 0 || size > ArchiveScope.mediaLimitBytes(true) || name.isNullOrEmpty()) return null
        if (DownloadController.getInstance(account).canDownloadMedia(message) != 1) return null
        return Download(media, document, photoSize, name, size)
    }

    private fun startFetch(account: Int, key: String, message: TLRPC.Message, download: Download) {
        val generation = InuHooks.slotGeneration(account)
        AndroidUtilities.runOnUIThread {
            if (key in fetches || !InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
            val fetch = Fetch(account, generation, key, message, download)
            fetches[key] = fetch
            waitingFetches.addLast(fetch)
            pumpFetches()
        }
    }

    // entiny: only work that was started and not finished comes back, a page at a time
    private fun resumeDownloads(after: String) {
        val page = ArchiveDatabase.use { ArchiveStore.pendingDownloads(it, after, BATCH) }
        val next = page.lastOrNull()?.key?.takeIf { page.size == BATCH }
        for ((account, items) in page.groupBy { accountOf(it.userId) }) {
            if (account == null) continue
            MessagesStorage.getInstance(account).storageQueue.postRunnable {
                for (item in items) {
                    val message = item.message
                    val download = if (message == null || item.attempts >= MAX_ATTEMPTS) null
                        else runCatching { downloadOf(account, message) }.onFailure { FileLog.e(it) }.getOrNull()
                    if (message != null && download != null) startFetch(account, item.key, message, download)
                    else post { ArchiveDatabase.use { row(it, item.key) }?.takeIf { it.state == PENDING && it.source == null }?.let { drop(it) } }
                }
            }
        }
        if (next != null) AndroidUtilities.runOnUIThread({
            nextPage = next
            pumpFetches()
        }, 1_000L)
    }

    private fun pumpFetches() {
        while (activeFetches < MAX_FETCHES && liveFetches < MAX_LIVE_FETCHES) {
            val fetch = waitingFetches.removeFirstOrNull() ?: break
            if (InuHooks.isCurrentSlot(fetch.account, fetch.generation)) fetch.start() else fetch.finish()
        }
        val page = nextPage ?: return
        if (waitingFetches.isNotEmpty()) return
        nextPage = null
        post { resumeDownloads(page) }
    }

    private class Fetch(val account: Int, val generation: Long, val key: String, private val message: TLRPC.Message, private val target: Download) {
        val targetName: String get() = target.name
        private var slotHeld = false
        private var liveHeld = false
        private var watching = false
        private var timer: Runnable? = null

        private fun isCurrent() = InuHooks.isCurrentSlot(account, generation)

        fun start() {
            slotHeld = true
            activeFetches++
            liveHeld = true
            liveFetches++
            post {
                val allowed = runCatching { reserve() }.onFailure { FileLog.e("Archive download was not prepared", it) }.getOrDefault(false)
                AndroidUtilities.runOnUIThread {
                    if (fetches[key] === this && allowed && isCurrent()) download() else end()
                }
            }
        }

        private fun reserve(): Boolean {
            if (!isCurrent()) return false
            val row = ArchiveDatabase.use { row(it, key) } ?: return false
            if (!isCurrent() || row.state != PENDING || row.source != null) return false
            if (!admit(target.size)) {
                drop(row)
                return false
            }
            reserved[key] = target.size
            ArchiveDatabase.use { it.exec("UPDATE entiny_files SET attempts = attempts + 1 WHERE key = ?", key) }
            return true
        }

        fun onFileEvent(loaded: File?) {
            complete(loaded)
        }

        private fun download() {
            try {
                val loader = FileLoader.getInstance(account)
                val began = android.os.SystemClock.elapsedRealtime()
                watching = true
                registerFetchObserver(this)
                val check = object : Runnable {
                    override fun run() {
                        if (fetches[key] !== this@Fetch) return
                        val elapsed = android.os.SystemClock.elapsedRealtime() - began
                        if (!isCurrent() || !loader.isLoadingFile(target.name) || elapsed >= FETCH_HARD_MS) {
                            complete(null)
                            return
                        }
                        if (slotHeld && elapsed >= FETCH_MAX_MS) {
                            releaseSlot()
                            pumpFetches()
                        }
                        AndroidUtilities.runOnUIThread(this, FETCH_CHECK_MS)
                    }
                }
                timer = check
                AndroidUtilities.runOnUIThread(check, FETCH_CHECK_MS)
                if (target.document != null) {
                    val parent: Any = if (MessageObject.isVoiceDocument(target.document)) MessageObject(account, message, false, false) else message
                    loader.loadFile(target.document, parent, FileLoader.PRIORITY_LOW, 0)
                } else {
                    loader.loadFile(ImageLocation.getForPhoto(target.photoSize, target.media.photo), message, "jpg", FileLoader.PRIORITY_LOW, 0)
                }
            } catch (e: Throwable) {
                FileLog.e("Archive fetch failed to start", e)
                if (watching) complete(null) else end()
            }
        }

        private fun complete(loaded: File?) {
            if (fetches[key] !== this || !watching) return
            detach()
            post {
                try {
                    reserved.remove(key)
                    if (!isCurrent()) return@post
                    val file = loaded?.takeIf { isUsable(it, message) } ?: locate(account, message) ?: return@post
                    if (isCurrent() && take(file) && isCurrent()) store(key, isMovable(file))
                } finally {
                    AndroidUtilities.runOnUIThread { end() }
                }
            }
        }

        // entiny: from this commit the downloaded file is guarded like any other source
        private fun take(file: File): Boolean = ArchiveDatabase.use { db ->
            val row = row(db, key)
            if (!isCurrent() || row == null || row.state != PENDING || row.source != null) return@use false
            guard(file)
            db.exec("UPDATE entiny_files SET source = ?, size = ? WHERE key = ?", file.absolutePath, file.length(), key)
            places.put(key, Place(row.path, file.absolutePath))
            true
        }

        private fun end() {
            finish()
            pumpFetches()
        }

        fun finish() {
            if (fetches[key] === this) {
                fetches.remove(key)
                post { reserved.remove(key) }
            }
            detach()
            releaseSlot()
            if (liveHeld) {
                liveHeld = false
                liveFetches--
            }
        }

        private fun detach() {
            timer?.let(AndroidUtilities::cancelRunOnUIThread)
            timer = null
            if (watching) {
                watching = false
                unregisterFetchObserver(this)
            }
        }

        private fun releaseSlot() {
            if (!slotHeld) return
            slotHeld = false
            activeFetches--
        }
    }

    // endregion
    // region reading back; the archive holds the only copy, so this does not depend on the settings

    // entiny: image loaders resolve files by the stock path, so a kept message without its stock file reads the archived one
    @JvmStatic
    fun archivedImage(account: Int, parent: MessageObject, location: ImageLocation, stock: File): File? {
        if (parent.currentAccount != account || EditHistoryHelper.isHistoryPreview(parent)) return null
        val message = parent.messageOwner ?: return null
        val media = MessageObject.getMedia(message) ?: return null
        if (media.ttl_seconds != 0 || !isMainMedia(media, location) || stock.exists() || !ArchiveDatabase.exists()) return null
        return archivedFile(account, message)
    }

    private fun isMainMedia(media: TLRPC.MessageMedia, location: ImageLocation): Boolean {
        media.document?.let { return location.document?.id == it.id }
        val photo = media.photo ?: return false
        val requested = location.location ?: return false
        return location.photo?.id == photo.id && photo.sizes.any { size ->
            isFullPhoto(size) && size.location?.let {
                it.volume_id == requested.volume_id && it.local_id == requested.local_id
            } == true
        }
    }

    @JvmStatic
    fun restoreArchived(account: Int, message: TLRPC.Message, stock: File): File {
        if (stock.exists() || !ArchiveDatabase.exists()) return stock
        return archivedFile(account, message) ?: cachedKeptVoice(account, message) ?: stock
    }

    @JvmStatic
    fun hasKeptVoiceFile(message: MessageObject): Boolean {
        if (!message.isVoice || !ArchiveDatabase.exists() || EditHistoryHelper.isHistoryPreview(message)) return false
        val owner = message.messageOwner ?: return false
        return archivedFile(message.currentAccount, owner) != null || cachedKeptVoice(message.currentAccount, owner) != null
    }

    private fun cachedKeptVoice(account: Int, message: TLRPC.Message): File? {
        val media = MessageObject.getMedia(message) ?: return null
        val document = media.document ?: return null
        if (media.ttl_seconds != 0 || document.key != null || !MessageObject.isVoiceDocument(document)) return null
        val dialogId = MessageObject.getDialogId(message)
        if (DialogObject.isEncryptedDialog(dialogId) || !ArchiveCache.isKept(account, dialogId, message.id)) return null
        return FileLoader.getInstance(account).getPathToAttach(document, null, true, false).takeIf { isUsable(it, message) }
    }

    private fun archivedFile(account: Int, message: TLRPC.Message): File? {
        ArchiveCache.ensureAccountLoaded(account)
        val key = ArchiveCache.fileKey(account, MessageObject.getDialogId(message), message.id) ?: return null
        return find(key)?.takeIf { isUsable(it, message) }
    }

    // endregion
}
