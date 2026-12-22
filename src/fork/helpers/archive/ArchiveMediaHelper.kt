package desu.inugram.helpers.archive

import android.system.Os
import android.system.OsConstants
import desu.inugram.InuHooks
import desu.inugram.InuConfig
import desu.inugram.helpers.exec
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.DownloadController
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC

object ArchiveMediaHelper {
    private const val TAG = "ArchiveMediaHelper"
    private const val FOLDER = "entinyGram/Saved Attachments"

    private val downloads: File
        get() = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)

    private fun privateRoot() = File(ApplicationLoader.applicationContext.filesDir, "entinyGram/media")

    internal fun archiveRoots(): List<File> = listOf(File(downloads, FOLDER), privateRoot())

    internal fun hasSavedArchive(context: android.content.Context): Boolean =
        File(downloads, FOLDER).exists() || File(context.filesDir, "entinyGram/media").exists()

    private val savedDirs = HashMap<Long, File>()

    // entiny: one hidden folder in Download; the app-private one is only the fallback when shared storage is not writable
    private fun getSavedMediaDir(userId: Long): File {
        synchronized(savedDirs) {
            savedDirs[userId]?.takeIf(File::isDirectory)?.let { return it }
            val dir = File(downloads, "$FOLDER/account_$userId").takeIf(::prepare) ?: File(privateRoot(), "account_$userId").also(::prepare)
            savedDirs[userId] = dir
            return dir
        }
    }

    private fun prepare(dir: File): Boolean = try {
        (dir.isDirectory || dir.mkdirs()) && File(dir.parentFile, ".nomedia").let { it.exists() || it.createNewFile() }
    } catch (e: Throwable) {
        false
    }

    internal const val STARTUP_DELAY_MS = 20_000L
    private const val FETCH_CHECK_MS = 60_000L
    private const val FETCH_MAX_MS = 30 * 60_000L
    private const val FETCH_HARD_MS = 6 * 60 * 60_000L
    private const val MAX_FETCHES = 8

    // entiny: file copies run here so storageQueue only sees short database writes
    private val mediaQueue by lazy { org.telegram.messenger.DispatchQueue("inuArchiveMedia") }
    private class Owner(val account: Int, val generation: Long) {
        val userId = UserConfig.getInstance(account).clientUserId

        fun isCurrent() = userId != 0L && InuHooks.isCurrentSlot(account, generation) &&
            UserConfig.getInstance(account).clientUserId == userId
    }

    private data class TaskKey(val account: Int, val generation: Long, val key: String)

    private val pendingCopies = HashSet<TaskKey>()
    private val fetches = HashMap<TaskKey, Fetch>()
    private val waitingFetches = ArrayDeque<Fetch>()
    private val resumePages = HashMap<Int, () -> Unit>()
    private var activeFetches = 0
    private val migratedAccounts = HashMap<Int, Long>()
    private val migrationTimers = HashMap<Int, Runnable>()

    internal fun resetSlot(account: Int) {
        synchronized(migratedAccounts) {
            migratedAccounts.remove(account)
            migrationTimers.remove(account)?.let(mediaQueue::cancelRunnable)
        }
        synchronized(pendingCopies) { pendingCopies.removeAll { it.account == account } }
        resumePages.remove(account)
        waitingFetches.removeAll { it.owner.account == account }
        fetches.values.filter { it.owner.account == account }.forEach { it.finish() }
        pumpFetches()
    }

    // entiny: media saved by older builds (app-private folder, old public folder) moves into the current folder once
    internal fun scheduleMediaMigration(account: Int, generation: Long) {
        val owner = Owner(account, generation)
        synchronized(migratedAccounts) {
            if (!owner.isCurrent() || migratedAccounts[account] == generation) return
            migratedAccounts[account] = generation
            val task = Runnable {
                synchronized(migratedAccounts) {
                    if (!owner.isCurrent()) return@Runnable
                    migrationTimers.remove(account)
                }
                if (!owner.isCurrent()) return@Runnable
                dropOldMirror(owner)
                val storage = MessagesStorage.getInstance(account)
                storage.storageQueue.postRunnable {
                    if (!owner.isCurrent()) return@postRunnable
                    val paths = try {
                        ArchiveDatabase.read(account) { ArchiveStore.externalMediaPaths(it, listOf(File(downloads, FOLDER))) }.orEmpty()
                    } catch (e: Throwable) {
                        FileLog.e("Archive media migration query failed", e)
                        emptyList()
                    }
                    if (!owner.isCurrent()) return@postRunnable
                    DeletedMessagesHelper.resumePendingMedia(account, generation)
                    ArchiveQuota.schedule(account, generation)
                    mediaQueue.postRunnable { migrateSavedMedia(owner, paths) }
                }
            }
            migrationTimers[account] = task
            mediaQueue.postRunnable(task, STARTUP_DELAY_MS)
        }
    }

    private fun dropOldMirror(owner: Owner) {
        val index = File(ApplicationLoader.applicationContext.filesDir, "entinyGram/mirror_index.tsv")
        if (!index.exists()) return
        for (dir in setOf("entinyGram", InuConfig.DOWNLOAD_DIRECTORY.value)) {
            if (!owner.isCurrent()) return
            File(downloads, "$dir/Ghosts").deleteRecursively()
        }
        if (owner.isCurrent()) index.delete()
    }

    private fun migrateSavedMedia(owner: Owner, paths: List<String>) {
        if (!owner.isCurrent()) return
        val account = owner.account
        val storage = MessagesStorage.getInstance(account)
        val legacy = (listOf(privateRoot()) + setOf("entinyGram", InuConfig.DOWNLOAD_DIRECTORY.value).map { File(downloads, "$it/media") })
            .mapNotNull { runCatching { it.canonicalFile.path + File.separator }.getOrNull() }
        val targetRoot by lazy { getSavedMediaDir(owner.userId).canonicalFile }
        var moved = 0
        for (path in paths) {
            if (!owner.isCurrent()) break
            try {
                val source = File(path).canonicalFile
                if (!source.isFile || source.length() <= 0 || legacy.none { source.path.startsWith(it) }) continue
                if (!owner.isCurrent() || source.path.startsWith(targetRoot.path + File.separator)) continue
                val copiedPath = runMediaCopy(owner, PendingMediaCopy(source, source.name)) ?: continue
                moved++
                storage.storageQueue.postRunnable {
                    var committed = false
                    try {
                        if (!owner.isCurrent()) return@postRunnable
                        committed = ArchiveDatabase.write(account) { archive ->
                            val referenced = ArchiveStore.isMediaReferenced(archive, path)
                            if (referenced) ArchiveStore.replaceSavedMediaPath(archive, path, copiedPath)
                            referenced
                        }
                        if (!committed) return@postRunnable
                        if (owner.isCurrent()) source.delete()
                    } catch (e: Throwable) {
                        FileLog.e("Archive media migration update failed", e)
                    } finally {
                        if (!committed) File(copiedPath).delete()
                    }
                }
            } catch (e: Throwable) {
                FileLog.e("Archive media migration failed", e)
            }
        }
        if (moved == 0) return
        ArchiveQuota.forgetUsage(owner.userId)
        storage.storageQueue.postRunnable {
            AndroidUtilities.runOnUIThread {
                if (!owner.isCurrent()) return@runOnUIThread
                ArchiveCache.invalidateMediaCache(account)
                ArchiveCache.ensureAccountLoaded(account)
            }
        }
    }

    internal class PendingMediaCopy(val source: File, val fileName: String, val dialogId: Long = 0L, val msgId: Int = 0) {
        val size = source.length()
        private var pinned: InputStream? = null

        // entiny: stock deletes replaced media right after it stores an edit, an open stream keeps the old bytes readable
        fun pin() = apply { pinned = runCatching { source.inputStream() }.getOrNull() }

        fun open(): InputStream = pinned ?: source.inputStream()

        fun release() {
            runCatching { pinned?.close() }
        }
    }

    internal fun isUsable(file: File, message: TLRPC.Message?): Boolean {
        if (!file.isFile || file.length() <= 0 || file.name.endsWith(".enc")) return false
        val expected = MessageObject.getMedia(message)?.document?.size ?: 0L
        return expected <= 0 || file.length() == expected
    }

    private val THUMB_TYPES = setOf("s", "m", "i", "j")

    // entiny: same pick as stock getPathToMessage, so the archive downloads and looks for one size
    internal fun targetPhotoSize(photo: TLRPC.Photo?): TLRPC.PhotoSize? =
        FileLoader.getClosestPhotoSizeWithSize(photo?.sizes, AndroidUtilities.getPhotoSize(true), false, null, true)

    private fun isFullPhoto(size: TLRPC.PhotoSize?): Boolean =
        size != null && size !is TLRPC.TL_photoSizeEmpty && size !is TLRPC.TL_photoStrippedSize &&
            size !is TLRPC.TL_photoCachedSize && size !is TLRPC.TL_photoPathSize && size.type !in THUMB_TYPES

    // entiny: a full photo of another resolution is fine, thumbnails never
    private fun fullPhotoSizes(photo: TLRPC.Photo?): List<TLRPC.PhotoSize> {
        val full = photo?.sizes.orEmpty().filter(::isFullPhoto).sortedByDescending { maxOf(it.w, it.h) }
        return (listOfNotNull(targetPhotoSize(photo)?.takeIf(::isFullPhoto)) + full).distinct()
    }

    internal fun planMediaCopy(account: Int, message: TLRPC.Message?, kind: ArchiveScope.Kind, maxBytes: Long = ArchiveScope.mediaLimitBytes(false), loaded: File? = null): PendingMediaCopy? {
        if (message?.media == null || message.media is TLRPC.TL_messageMediaWebPage || !InuConfig.ARCHIVE_MEDIA_ENABLED.value) return null
        if (!ArchiveScope.allows(account, MessageObject.getDialogId(message), message, kind)) return null
        return try {
            val fileLoader = FileLoader.getInstance(account) ?: return null
            val media = MessageObject.getMedia(message)
            val photoSizes = if (media?.document == null) fullPhotoSizes(media?.photo) else emptyList()
            val candidates = sequenceOf(
                loaded,
                message.attachPath?.takeIf { it.isNotBlank() }?.let { File(it) },
            ) + (if (media?.document != null) sequenceOf(
                fileLoader.getPathToMessage(message),
                fileLoader.getPathToMessage(message, true, true),
            ) else emptySequence()) + photoSizes.asSequence().flatMap {
                sequenceOf(fileLoader.getPathToAttach(it, null, false, true), fileLoader.getPathToAttach(it, null, true, true))
            }
            val source = candidates.filterNotNull().firstOrNull { isUsable(it, message) } ?: return null
            // entiny: the size limit is for copies; a deleted message's file kept in a telegram media folder costs no extra space
            val copies = kind == ArchiveScope.Kind.EDITED || !isTelegramMediaFile(source)
            val dialog = if (kind == ArchiveScope.Kind.DELETED) MessageObject.getDialogId(message) else 0L
            PendingMediaCopy(source, originalName(message, source), dialog, message.id).takeIf { !copies || it.size <= maxBytes }
        } catch (e: Throwable) {
            android.util.Log.e(TAG, "planMediaCopy error", e)
            null
        }
    }

    private val TELEGRAM_MEDIA_DIRS = intArrayOf(
        FileLoader.MEDIA_DIR_IMAGE, FileLoader.MEDIA_DIR_AUDIO, FileLoader.MEDIA_DIR_VIDEO, FileLoader.MEDIA_DIR_DOCUMENT,
        FileLoader.MEDIA_DIR_FILES, FileLoader.MEDIA_DIR_IMAGE_PUBLIC, FileLoader.MEDIA_DIR_VIDEO_PUBLIC,
    )

    private fun canonical(file: File?): String? = file?.let { runCatching { it.canonicalPath }.getOrNull() }

    private fun telegramMediaPrefixes(): List<String> {
        val cache = canonical(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE))
        return TELEGRAM_MEDIA_DIRS.asIterable().mapNotNull { type ->
            canonical(FileLoader.getDirectory(type))?.takeIf { it != cache }?.let { it + File.separator }
        }
    }

    // entiny: telegram's own media folders are app files the system leaves alone, unlike the cache folder
    internal fun isTelegramMediaFile(file: File): Boolean = isTelegramMediaFile(file, telegramMediaPrefixes())

    private fun isTelegramMediaFile(file: File, prefixes: List<String>): Boolean {
        val path = canonical(file) ?: return false
        return prefixes.any { path.startsWith(it) }
    }

    internal class CopyAliases {
        private val roots = HashMap<String, String>()

        init {
            for (root in archiveRoots()) {
                val real = canonical(root) ?: continue
                if (real == root.absolutePath) continue
                roots[real] = root.absolutePath
                roots[root.absolutePath] = real
            }
        }

        operator fun get(file: File): String? {
            if (roots.isEmpty()) return null
            val dir = file.parentFile ?: return null
            val root = roots[dir.parent ?: return null] ?: return null
            return File(File(root, dir.name), file.name).absolutePath
        }
    }

    internal class SavedFolder(
        val userId: Long,
        val account: Int? = (0 until UserConfig.MAX_ACCOUNT_COUNT).firstOrNull { UserConfig.getInstance(it).clientUserId == userId },
    ) {
        private val owner = account?.let { Owner(it, InuHooks.slotGeneration(it)) }

        fun isCurrent(): Boolean = owner?.let { it.userId == userId && it.isCurrent() }
            ?: (userId > 0 && (0 until UserConfig.MAX_ACCOUNT_COUNT).none { UserConfig.getInstance(it).clientUserId == userId })

        fun read(block: (List<String>) -> Unit) {
            val storage = account?.let(MessagesStorage::getInstance)
            if (storage == null) {
                postMediaWork { if (isCurrent()) block(emptyList()) }
                return
            }
            storage.storageQueue.postRunnable {
                if (!isCurrent()) return@postRunnable
                val paths = runCatching { ArchiveDatabase.read(account!!) { ArchiveStore.externalMediaPaths(it) }.orEmpty() }
                    .onFailure { FileLog.e(it) }.getOrDefault(emptyList())
                postMediaWork { if (isCurrent()) block(paths) }
            }
        }

        fun clearCopies(scannedAt: Long, done: (Boolean) -> Unit) = postMediaWork {
            remove(false, done) { delete ->
                forEachCopy(userId) { file, _ ->
                    if (isStaleOrFinal(file) && file.lastModified() in 1L..scannedAt) delete(file)
                }
            }
        }

        fun deleteSelected(files: List<File>, done: (Boolean) -> Unit) = postMediaWork {
            remove(true, done) { delete ->
                for (file in files) delete(file)
                true
            }
        }

        internal fun remove(allowTelegram: Boolean, done: ((Boolean) -> Unit)? = null, select: ((File) -> Boolean) -> Boolean) {
            val slot = account
            val storage = slot?.let(MessagesStorage::getInstance)
            var success = true
            var storageFailed = false
            var changed = false
            val paths = ArrayList<String>(250)
            val aliases = CopyAliases()
            val ownedDirs = ownedCopyDirs(userId)
            val tgPrefixes = if (allowTelegram && slot != null) telegramMediaPrefixes() else emptyList()
            val now = System.currentTimeMillis()
            fun flush() {
                if (storage == null || slot == null || paths.isEmpty()) return
                val batch = paths.toList()
                paths.clear()
                storage.storageQueue.postRunnable {
                    if (!isCurrent()) return@postRunnable
                    runCatching { ArchiveDatabase.write(slot) { ArchiveStore.detachMediaPaths(it, batch) } }.onFailure {
                        storageFailed = true
                        FileLog.e(it)
                    }
                }
            }
            fun delete(file: File): Boolean {
                if (!isCurrent()) return false
                val removed = (isOwnedCopy(userId, file, ownedDirs) && isStaleOrFinal(file, now) && runCatching { file.delete() }.getOrDefault(false)) ||
                    allowTelegram && slot != null && file.isFile && isTelegramMediaFile(file, tgPrefixes) && runCatching { file.delete() }.getOrDefault(false)
                if (!removed) success = false
                else {
                    changed = true
                    if (storage != null) {
                        paths.add(file.absolutePath)
                        aliases[file]?.let(paths::add)
                        if (paths.size >= 250) flush()
                    }
                }
                return removed
            }
            val complete = runCatching { isCurrent() && select(::delete) }.onFailure { FileLog.e(it) }.getOrDefault(false)
            flush()
            if (changed) ArchiveQuota.forgetUsage(userId)
            fun finish() {
                if (done != null) AndroidUtilities.runOnUIThread { done(success && complete && !storageFailed && isCurrent()) }
            }
            if (!changed || storage == null || slot == null) finish()
            else storage.storageQueue.postRunnable {
                if (isCurrent()) {
                    ArchiveCache.invalidateMediaCache(slot)
                    KeptMedia.release(slot)
                }
                finish()
            }
        }
    }

    internal class FolderUsage(val count: Int, val bytes: Long, val copyBytes: Long, val scannedAt: Long)
    internal class SavedUsage(val accounts: Map<Long, FolderUsage>, val inaccessible: Boolean)

    internal fun postMediaWork(delay: Long = 0L, block: () -> Unit) {
        mediaQueue.postRunnable({ block() }, delay)
    }

    private fun children(dir: File): Array<String>? = try {
        if (dir.exists()) {
            dir.list()
        } else {
            var parent = dir.parentFile
            while (parent != null && !parent.exists()) parent = parent.parentFile
            if (parent?.canRead() == false) null else emptyArray()
        }
    } catch (_: SecurityException) {
        null
    }

    // entiny: java.nio.file is missing below android 8 and desugaring does not bring it
    private fun isSymbolicLink(file: File): Boolean =
        runCatching { OsConstants.S_ISLNK(Os.lstat(file.path).st_mode) }.getOrDefault(false)

    internal inline fun forEachCopy(userId: Long, visit: (File, Long) -> Unit): Boolean {
        if (userId <= 0L) return false
        var complete = true
        for (root in archiveRoots()) {
            val dir = File(root, "account_$userId")
            val parent = runCatching { root.canonicalFile }.getOrNull()
            val canonical = runCatching { dir.canonicalFile }.getOrNull()
            if (canonical == null || parent == null || isSymbolicLink(root) || isSymbolicLink(dir) || canonical != File(parent, dir.name)) {
                complete = false
                continue
            }
            val names = children(canonical)
            if (names == null) {
                complete = false
                continue
            }
            for (name in names) {
                if (name == ".nomedia") continue
                val file = File(canonical, name)
                val stat = runCatching { Os.lstat(file.path) }.getOrNull()
                if (stat == null) complete = false
                else if (OsConstants.S_ISREG(stat.st_mode)) visit(file, stat.st_size)
            }
        }
        return complete
    }

    internal fun forEachTelegramFile(paths: List<String>, visit: (File, Long) -> Unit) {
        if (paths.isEmpty()) return
        val roots = telegramMediaPrefixes()
        val seen = HashSet<String>()
        for (path in paths) {
            val file = runCatching { File(path).canonicalFile }.getOrNull() ?: continue
            if (roots.any { file.path.startsWith(it) } && seen.add(file.path) && file.isFile) visit(File(path), file.length())
        }
    }

    internal fun scanSavedUsage(userId: Long, paths: List<String>): SavedUsage {
        val ids = linkedSetOf<Long>()
        var inaccessible = false
        for (root in archiveRoots()) {
            val entries = children(root)
            if (entries == null) {
                inaccessible = true
                continue
            }
            for (name in entries) {
                if (name.startsWith("account_")) name.removePrefix("account_").toLongOrNull()?.takeIf { it > 0 }?.let(ids::add)
            }
        }
        if (userId > 0) ids.add(userId)
        val accounts = LinkedHashMap<Long, FolderUsage>()
        for (id in ids) {
            var bytes = 0L
            var count = 0
            val scannedAt = System.currentTimeMillis()
            fun add(file: File, size: Long) {
                if (!isStaleOrFinal(file, scannedAt)) return
                count++
                bytes += size
            }
            if (!forEachCopy(id, ::add)) inaccessible = true
            val copyBytes = bytes
            if (id == userId) forEachTelegramFile(paths, ::add)
            if (count > 0) accounts[id] = FolderUsage(count, bytes, copyBytes, scannedAt)
        }
        return SavedUsage(accounts, inaccessible)
    }

    private fun ownedCopyDirs(userId: Long): List<File> {
        if (userId <= 0) return emptyList()
        return archiveRoots().mapNotNull { root ->
            val parent = runCatching { root.canonicalFile }.getOrNull() ?: return@mapNotNull null
            if (isSymbolicLink(root)) null else File(parent, "account_$userId")
        }
    }

    internal fun isOwnedCopy(userId: Long, file: File): Boolean = isOwnedCopy(userId, file, ownedCopyDirs(userId))

    private fun isOwnedCopy(userId: Long, file: File, ownedDirs: List<File>): Boolean {
        if (userId <= 0 || ownedDirs.isEmpty() || file.name == ".nomedia" || !file.isFile || isSymbolicLink(file)) return false
        val path = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val parentPath = runCatching { file.parentFile?.canonicalFile }.getOrNull() ?: return false
        return path == File(parentPath, file.name) && parentPath in ownedDirs
    }

    internal fun isStaleOrFinal(file: File, now: Long = System.currentTimeMillis()): Boolean =
        !file.name.endsWith(".partial") || file.lastModified().let { it > 0 && it < now - 86_400_000L }

    internal fun deleteManagedCopy(userId: Long, file: File): Boolean =
        isOwnedCopy(userId, file) && isStaleOrFinal(file) && runCatching { file.delete() }.getOrDefault(false)

    // entiny: a deleted message's file in a telegram media folder is referenced and kept by KeptMedia, everything else is copied
    internal fun keepOrCopy(
        account: Int, key: String, plan: PendingMediaCopy, generation: Long, store: (Archive, String) -> Boolean,
    ) = keepOrCopy(Owner(account, generation), key, plan, store)

    private fun keepOrCopy(owner: Owner, key: String, plan: PendingMediaCopy, store: (Archive, String) -> Boolean) {
        val task = TaskKey(owner.account, owner.generation, key)
        synchronized(pendingCopies) {
            if (!owner.isCurrent() || !pendingCopies.add(task)) {
                plan.release()
                return
            }
        }
        ArchiveQuota.whenMeasured(owner.account, owner.userId, plan.size) { allowed ->
            if (!allowed || !owner.isCurrent()) {
                plan.release()
                synchronized(pendingCopies) { pendingCopies.remove(task) }
                if (plan.dialogId != 0L) dropTask(owner, plan.dialogId, plan.msgId)
                return@whenMeasured
            }
            val inPlace = plan.dialogId != 0L && isTelegramMediaFile(plan.source)
            val saved = if (inPlace) plan.source.absolutePath else runMediaCopy(owner, plan)
            if (saved == null) {
                synchronized(pendingCopies) { pendingCopies.remove(task) }
                return@whenMeasured
            }
            val scan = ArchiveQuota.needsScanAfterSave(owner.userId, plan.size)
            val storage = MessagesStorage.getInstance(owner.account)
            storage.storageQueue.postRunnable {
                val kept = try {
                    owner.isCurrent() && ArchiveDatabase.write(owner.account) { store(it, saved) }
                } catch (e: Throwable) {
                    FileLog.e("Archive media store failed", e)
                    false
                }
                if (kept) {
                    if (scan) ArchiveQuota.schedule(owner.account, owner.generation)
                } else if (inPlace || File(saved).delete()) {
                    postMediaWork { ArchiveQuota.forgetUsage(owner.userId) }
                }
                synchronized(pendingCopies) { pendingCopies.remove(task) }
            }
        }
    }

    internal fun dropTask(account: Int, generation: Long, dialogId: Long, msgId: Int) = dropTask(Owner(account, generation), dialogId, msgId)

    private fun dropTask(owner: Owner, dialogId: Long, msgId: Int) {
        if (!owner.isCurrent()) return
        val storage = MessagesStorage.getInstance(owner.account)
        storage.storageQueue.postRunnable {
            if (!owner.isCurrent()) return@postRunnable
            val dropped = runCatching { ArchiveDatabase.write(owner.account) { ArchiveStore.skipMediaTask(it, dialogId, msgId) } }
                .onFailure { FileLog.e(it) }.getOrDefault(false)
            if (dropped) KeptMedia.releaseSoon(owner.account, owner.generation)
        }
    }

    private class FetchTarget(val media: TLRPC.MessageMedia, val document: TLRPC.Document?, val photoSize: TLRPC.PhotoSize?, val name: String, val limit: Long)

    // entiny: called on the storage queue, the chat lookup of a cold process only works there
    private fun fetchTarget(account: Int, message: TLRPC.Message): FetchTarget? {
        if (!InuConfig.ARCHIVE_MEDIA_ENABLED.value || message.media == null || message.media is TLRPC.TL_messageMediaWebPage) return null
        if (!UserConfig.getInstance(account).isClientActivated) return null
        val dialogId = MessageObject.getDialogId(message)
        if (DialogObject.isEncryptedDialog(dialogId) || !ArchiveScope.allows(account, dialogId, message)) return null
        if (dialogId < 0 && ArchiveScope.chat(account, -dialogId).let { it == null || (ChatObject.isPublic(it) && !InuConfig.ARCHIVE_MEDIA_PUBLIC.value) }) return null
        val media = MessageObject.getMedia(message) ?: return null
        if (media.ttl_seconds != 0) return null
        val document = media.document
        val photoSize = if (document == null) targetPhotoSize(media.photo)?.takeIf(::isFullPhoto) else null
        val size = document?.size ?: photoSize?.size?.toLong() ?: return null
        val limit = ArchiveScope.mediaLimitBytes(true)
        val name = FileLoader.getAttachFileName(document ?: photoSize)
        if (size <= 0 || size > limit || name.isNullOrEmpty()) return null
        if (DownloadController.getInstance(account).canDownloadMedia(message) != 1) return null
        return FetchTarget(media, document, photoSize, name, limit)
    }

    internal fun fetchThenStore(
        account: Int, key: String, message: TLRPC.Message, store: (Archive, String) -> Boolean,
        generation: Long = InuHooks.slotGeneration(account),
    ): Boolean {
        val owner = Owner(account, generation)
        if (!owner.isCurrent()) return false
        val target = fetchTarget(account, message) ?: return false
        val size = target.document?.size ?: target.photoSize?.size?.toLong() ?: return false
        ArchiveQuota.whenMeasured(account, owner.userId, size) { allowed ->
            if (!allowed) {
                dropTask(owner, MessageObject.getDialogId(message), message.id)
                return@whenMeasured
            }
            AndroidUtilities.runOnUIThread {
                if (!owner.isCurrent()) return@runOnUIThread
                val task = TaskKey(account, generation, key)
                if (task in fetches) return@runOnUIThread
                val fetch = Fetch(owner, task, message, store)
                fetches[task] = fetch
                waitingFetches.addLast(fetch)
                pumpFetches()
            }
        }
        return true
    }

    internal fun afterMediaBatch(account: Int, generation: Long, resume: () -> Unit) = ArchiveQuota.whenMeasured(account, UserConfig.getInstance(account).clientUserId, 0L) {
        AndroidUtilities.runOnUIThread {
            if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
            if (waitingFetches.isEmpty()) resume() else resumePages[account] = resume
        }
    }

    private fun pumpFetches() {
        while (activeFetches < MAX_FETCHES) {
            val fetch = waitingFetches.removeFirstOrNull() ?: break
            if (fetch.owner.isCurrent()) fetch.start() else fetch.finish()
        }
        if (waitingFetches.isEmpty()) {
            resumePages.values.forEach { it() }
            resumePages.clear()
        }
    }

    private class Fetch(
        val owner: Owner,
        private val task: TaskKey,
        private val message: TLRPC.Message,
        private val store: (Archive, String) -> Boolean,
    ) {
        private val dialogId = MessageObject.getDialogId(message)
        private val msgId = message.id
        private var slotHeld = false
        private var observer: NotificationCenter.NotificationCenterDelegate? = null
        private var timer: Runnable? = null

        fun start() {
            slotHeld = true
            activeFetches++
            val storage = MessagesStorage.getInstance(owner.account)
            storage.storageQueue.postRunnable {
                val target = try {
                    if (!owner.isCurrent() || ArchiveDatabase.read(owner.account) { ArchiveStore.hasMediaTask(it, dialogId, msgId) } != true) null
                    else fetchTarget(owner.account, message)?.also {
                        if (owner.isCurrent()) ArchiveDatabase.write(owner.account) { ArchiveStore.bumpMediaTask(it, dialogId, msgId) }
                    }
                } catch (e: Throwable) {
                    FileLog.e("Archive fetch preparation failed", e)
                    null
                }
                AndroidUtilities.runOnUIThread {
                    if (fetches[task] !== this) return@runOnUIThread
                    if (target == null || !owner.isCurrent()) {
                        finish()
                        pumpFetches()
                    } else {
                        download(target)
                    }
                }
            }
        }

        private fun download(target: FetchTarget) {
            val center = NotificationCenter.getInstance(owner.account)
            val loader = FileLoader.getInstance(owner.account)
            val began = android.os.SystemClock.elapsedRealtime()
            val delegate = NotificationCenter.NotificationCenterDelegate { id, _, args ->
                if (args.getOrNull(0) == target.name) {
                    val file = if (id == NotificationCenter.fileLoaded) args.getOrNull(1) as? File else null
                    complete(target, file)
                }
            }
            observer = delegate
            center.addObserver(delegate, NotificationCenter.fileLoaded)
            center.addObserver(delegate, NotificationCenter.fileLoadFailed)
            val check = object : Runnable {
                override fun run() {
                    if (fetches[task] !== this@Fetch) return
                    val elapsed = android.os.SystemClock.elapsedRealtime() - began
                    if (!owner.isCurrent() || !loader.isLoadingFile(target.name) || elapsed >= FETCH_HARD_MS) {
                        complete(target, null)
                        return
                    }
                    if (elapsed >= FETCH_MAX_MS) {
                        releaseSlot()
                        pumpFetches()
                    }
                    AndroidUtilities.runOnUIThread(this, FETCH_CHECK_MS)
                }
            }
            timer = check
            AndroidUtilities.runOnUIThread(check, FETCH_CHECK_MS)
            try {
                if (target.document != null) {
                    val parent: Any = if (MessageObject.isVoiceDocument(target.document)) {
                        MessageObject(owner.account, message, false, false)
                    } else message
                    loader.loadFile(target.document, parent, FileLoader.PRIORITY_LOW, 0)
                } else {
                    loader.loadFile(ImageLocation.getForPhoto(target.photoSize, target.media.photo), message, "jpg", FileLoader.PRIORITY_LOW, 0)
                }
            } catch (e: Throwable) {
                FileLog.e("Archive fetch failed to start", e)
                complete(target, null)
            }
        }

        private fun complete(target: FetchTarget, file: File?) {
            if (fetches[task] !== this || observer == null) return
            detachDownload()
            if (!owner.isCurrent()) {
                finish()
                pumpFetches()
                return
            }
            if (file != null) {
                val storage = MessagesStorage.getInstance(owner.account)
                storage.storageQueue.postRunnable {
                    if (!owner.isCurrent()) return@postRunnable
                    runCatching { ArchiveDatabase.write(owner.account) { KeptMedia.recordPath(it, dialogId, msgId, file) } }.onFailure { FileLog.e(it) }
                }
            }
            mediaQueue.postRunnable {
                try {
                    if (!owner.isCurrent()) return@postRunnable
                    planMediaCopy(owner.account, message, ArchiveScope.Kind.DELETED, target.limit, file)
                        ?.let { keepOrCopy(owner, task.key, it, store) }
                } finally {
                    AndroidUtilities.runOnUIThread {
                        finish()
                        pumpFetches()
                    }
                }
            }
        }

        fun finish() {
            if (fetches[task] !== this) return
            fetches.remove(task)
            detachDownload()
            releaseSlot()
        }

        private fun detachDownload() {
            timer?.let(AndroidUtilities::cancelRunOnUIThread)
            timer = null
            observer?.let {
                val center = NotificationCenter.getInstance(owner.account)
                center.removeObserver(it, NotificationCenter.fileLoaded)
                center.removeObserver(it, NotificationCenter.fileLoadFailed)
            }
            observer = null
        }

        private fun releaseSlot() {
            if (!slotHeld) return
            slotHeld = false
            activeFetches--
        }
    }

    // entiny: a row gone means the archive was cleared meanwhile; a live copy wins, a dead path is replaced
    internal fun updateMediaPath(archive: Archive, table: String, where: String, path: String): Boolean {
        val cursor = archive.db.queryFinalized("SELECT media_path FROM $table WHERE ${archive.own} AND $where")
        val current = try {
            if (!cursor.next()) return false
            cursor.stringValue(0)
        } finally {
            cursor.dispose()
        }
        if (!current.isNullOrEmpty() && current != path && File(current).let { it.isFile && it.length() > 0 }) return false
        archive.db.exec("UPDATE $table SET media_path = ? WHERE ${archive.own} AND $where", path)
        return true
    }

    private val UNSAFE_FILE_CHARS = Regex("[\\\\/:*?\"<>|\\x00-\\x1f]")

    private fun originalName(message: TLRPC.Message, source: File): String {
        val document = MessageObject.getMedia(message)?.document ?: return source.name
        return FileLoader.getDocumentFileName(document)
            ?.replace(UNSAFE_FILE_CHARS, "_")
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
            ?: source.name
    }

    // entiny: two copies of the same name can run at once, so the free name is claimed by creating its .partial
    private fun reserveTarget(target: File): File = synchronized(savedDirs) {
        val base = target.nameWithoutExtension
        val ext = target.extension.let { if (it.isEmpty()) "" else ".$it" }
        var candidate = target
        var index = 2
        while (candidate.exists() || !File(candidate.parentFile, "${candidate.name}.partial").createNewFile()) {
            candidate = File(target.parentFile, "$base ($index)$ext")
            index++
        }
        candidate
    }

    private fun runMediaCopy(owner: Owner, plan: PendingMediaCopy): String? {
        var temporary: File? = null
        return try {
            if (!owner.isCurrent()) return null
            plan.open().use { input ->
                if (!owner.isCurrent()) return null
                val target = reserveTarget(File(getSavedMediaDir(owner.userId), plan.fileName))
                val partial = File(target.parentFile, "${target.name}.partial").also { temporary = it }
                val copied = partial.outputStream().use { copyWhileCurrent(owner, input, it) }
                if (!copied) return null
                check(plan.size > 0 && partial.length() == plan.size)
                if (!owner.isCurrent()) return null
                check(partial.renameTo(target))
                target.absolutePath
            }
        } catch (e: Throwable) {
            android.util.Log.e(TAG, "copyMediaFile error", e)
            null
        } finally {
            temporary?.delete()
            plan.release()
        }
    }

    private fun copyWhileCurrent(owner: Owner, input: InputStream, output: OutputStream): Boolean {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (InuHooks.isCurrentSlot(owner.account, owner.generation)) {
            val size = input.read(buffer)
            if (size < 0) return true
            output.write(buffer, 0, size)
        }
        return false
    }

    // entiny: image loaders resolve files by the stock path, so a kept message without its stock file reads the archived one
    @JvmStatic
    fun archivedImage(account: Int, parent: MessageObject, location: ImageLocation, stock: File): File? {
        if (parent.currentAccount != account || !DeletedMessagesHelper.isSaveDeletedEnabled()) return null
        val message = parent.messageOwner ?: return null
        val media = MessageObject.getMedia(message) ?: return null
        if (media.ttl_seconds != 0 || !isMainMedia(media, location)) return null
        if (!DeletedMessagesHelper.isKept(parent) || stock.exists()) return null
        return getArchivedMediaPath(account, message)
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
        if (!DeletedMessagesHelper.isSaveDeletedEnabled()) return stock
        return getArchivedMediaPath(account, message) ?: cachedKeptVoice(account, message) ?: stock
    }

    @JvmStatic
    fun hasKeptVoiceFile(message: MessageObject): Boolean {
        if (!DeletedMessagesHelper.isSaveDeletedEnabled() || !message.isVoice || !DeletedMessagesHelper.isKept(message)) return false
        return getArchivedMediaPath(message.currentAccount, message.messageOwner) != null ||
            cachedKeptVoice(message.currentAccount, message.messageOwner) != null
    }

    private fun cachedKeptVoice(account: Int, message: TLRPC.Message): File? {
        val media = MessageObject.getMedia(message) ?: return null
        val document = media.document ?: return null
        if (media.ttl_seconds != 0 || document.key != null || !MessageObject.isVoiceDocument(document)) return null
        val dialogId = MessageObject.getDialogId(message)
        if (DialogObject.isEncryptedDialog(dialogId) || !ArchiveCache.isKept(account, dialogId, message.id)) return null
        return FileLoader.getInstance(account).getPathToAttach(document, null, true, false).takeIf { isUsable(it, message) }
    }

    private fun getArchivedMediaPath(account: Int, message: TLRPC.Message): File? {
        ArchiveCache.ensureAccountLoaded(account)
        val path = ArchiveCache.mediaPath(account, MessageObject.getDialogId(message), message.id) ?: return null
        return File(path).takeIf { isUsable(it, message) }
    }
}
