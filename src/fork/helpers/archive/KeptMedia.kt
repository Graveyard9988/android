package desu.inugram.helpers.archive

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.exec
import desu.inugram.helpers.useCursor
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC

// entiny: files of archived deleted messages stay in the telegram folders; the stock cleaners ask here before deleting
object KeptMedia {
    private class Snapshot {
        val names = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
        val paths = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    }

    private class Protection(
        val snapshots: Array<Snapshot?>,
        val retired: Snapshot? = null,
    )

    private const val RELEASE_DELAY_MS = 2_000L

    private val lock = Any()
    @Volatile
    private var protection = Protection(arrayOfNulls(UserConfig.MAX_ACCOUNT_COUNT))
    private val loading = HashMap<Int, Long>()
    private val releasing = HashMap<Int, Long>()

    private fun enabled(current: Protection) =
        current.retired != null || InuConfig.ARCHIVE_KEPT_MEDIA_PRESENT.value ||
            (DeletedMessagesHelper.isSaveDeletedEnabled() && InuConfig.ARCHIVE_MEDIA_ENABLED.value)

    internal fun invalidateSlot(account: Int) {
        synchronized(lock) {
            val current = protection
            val previous = current.snapshots[account]
            val retired = if (previous == null || previous.names.isEmpty() && previous.paths.isEmpty()) {
                current.retired
            } else {
                val old = current.retired
                old?.apply {
                    names.addAll(previous.names)
                    paths.addAll(previous.paths)
                } ?: previous
            }
            val next = current.snapshots.copyOf()
            next[account] = null
            loading.remove(account)
            releasing.remove(account)
            // entiny: publish the active and retired protection together so stock sees no deletion window.
            protection = Protection(next, retired)
        }
    }

    // entiny: an account whose index is not loaded yet protects everything, a cleaner run then simply does nothing
    @JvmStatic
    fun isProtected(file: File?): Boolean {
        val current = protection
        if (file == null || !enabled(current)) return false
        if (!isReady(current)) {
            prepare()
            return true
        }
        return matchesSnapshot(current, file)
    }

    private fun matchesSnapshot(current: Protection, file: File): Boolean {
        val name = file.name
        val path = file.absolutePath
        val retired = current.retired
        if (retired != null && (name in retired.names || path in retired.paths)) return true
        for (snapshot in current.snapshots) {
            if (snapshot != null && (name in snapshot.names || path in snapshot.paths)) return true
        }
        return false
    }

    @JvmStatic
    fun isKnownProtected(file: File?): Boolean {
        val current = protection
        return file != null && enabled(current) && matchesSnapshot(current, file)
    }

    @JvmStatic
    fun hasProtectedFiles(): Boolean {
        val current = protection
        return enabled(current) && (current.retired != null ||
            current.snapshots.any { it != null && (it.names.isNotEmpty() || it.paths.isNotEmpty()) })
    }

    @JvmStatic
    fun runWhenPrepared(action: Runnable) {
        fun loadNext(start: Int) {
            val current = protection
            if (enabled(current)) {
                for (account in start until UserConfig.MAX_ACCOUNT_COUNT) {
                    if (current.snapshots[account] != null || !holdsIndex(account)) continue
                    val generation = InuHooks.slotGeneration(account)
                    val storage = MessagesStorage.getInstance(account)
                    storage.storageQueue.postRunnable {
                        if (InuHooks.isCurrentSlot(account, generation)) ensureLoaded(account, generation)
                        loadNext(account + 1)
                    }
                    return
                }
            }
            action.run()
        }
        loadNext(0)
    }

    // entiny: the size limit counts only files the cleaner may delete
    @JvmStatic
    fun protectedBytes(dirs: android.util.SparseArray<File>): Long {
        if (!enabled(protection)) return 0L
        var total = 0L
        fun walk(dir: File) {
            for (name in dir.list() ?: return) {
                val entry = File(dir, name)
                if (entry.isDirectory) walk(entry) else if (isProtected(entry)) total += entry.length()
            }
        }
        for (i in 0 until dirs.size()) dirs.valueAt(i)?.let(::walk)
        return total
    }

    @JvmStatic
    fun isReady(): Boolean = isReady(protection)

    private fun isReady(current: Protection): Boolean {
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (current.snapshots[account] == null && holdsIndex(account)) return false
        }
        return true
    }

    // entiny: files of signed-out users stay protected too, and with nobody signed in the first slot keeps their index
    private fun holdsIndex(account: Int): Boolean = UserConfig.getInstance(account).isClientActivated ||
        account == 0 && (1 until UserConfig.MAX_ACCOUNT_COUNT).none { UserConfig.getInstance(it).isClientActivated }

    // entiny: true when every signed-in account has its index; otherwise loading starts and the caller skips this run
    @JvmStatic
    fun prepare(): Boolean {
        val current = protection
        if (!enabled(current) || isReady(current)) return true
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (current.snapshots[account] != null || !holdsIndex(account)) continue
            val generation = InuHooks.slotGeneration(account)
            val claimed = synchronized(lock) {
                if (!InuHooks.isCurrentSlot(account, generation) || loading[account] == generation) false
                else {
                    loading[account] = generation
                    true
                }
            }
            if (!claimed) continue
            val storage = MessagesStorage.getInstance(account)
            storage.storageQueue.postRunnable {
                // entiny: a failed load stays claimed, so the cleaners wait instead of asking again for every file
                if (InuHooks.isCurrentSlot(account, generation) && !reload(account, generation)) return@postRunnable
                synchronized(lock) { if (loading[account] == generation) loading.remove(account) }
            }
        }
        return false
    }

    // entiny: false leaves the account without an index, and then every file stays protected
    private fun reload(account: Int, generation: Long): Boolean {
        if (!InuHooks.isCurrentSlot(account, generation)) return false
        val snapshot = Snapshot()
        fun load(db: SQLiteDatabase, from: String) = db.queryFinalized("SELECT name, path FROM $from").useCursor { cursor ->
            while (cursor.next()) {
                cursor.stringValue(0)?.takeIf { it.isNotEmpty() }?.let(snapshot.names::add)
                if (!cursor.isNull(1)) cursor.stringValue(1)?.takeIf { it.isNotEmpty() }?.let(snapshot.paths::add)
            }
        }
        val others = (0 until UserConfig.MAX_ACCOUNT_COUNT).filter { it != account }.map { UserConfig.getInstance(it).clientUserId }
        try {
            if (ArchiveDatabase.exists()) ArchiveDatabase.use { load(it, "entiny_kept_media WHERE user_id NOT IN (${others.joinToString(",")})") }
            if (!ArchiveImport.isComplete(account)) MessagesStorage.getInstance(account).database?.let { load(it, "inu_kept_media") }
        } catch (e: Throwable) {
            FileLog.e("Kept media index load failed", e)
            return false
        }
        synchronized(lock) {
            if (!InuHooks.isCurrentSlot(account, generation)) return false
            publish(account, snapshot)
        }
        return true
    }

    private fun publish(account: Int, snapshot: Snapshot) {
        val current = protection
        val next = current.snapshots.copyOf()
        next[account] = snapshot
        protection = Protection(next, current.retired)
    }

    private fun ensureLoaded(account: Int, generation: Long) {
        if (protection.snapshots[account] == null) reload(account, generation)
    }

    // entiny: runs on the storage queue before stock deletes anything; the index changes first, the rows follow in the same queue run
    internal fun protect(archive: Archive, dialogId: Long, msgId: Int, message: TLRPC.Message) {
        val account = archive.account
        val generation = InuHooks.slotGeneration(account)
        val entries = entriesOf(account, message)
        if (entries.isEmpty()) return
        ensureLoaded(account, generation)
        synchronized(lock) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            if (!InuConfig.ARCHIVE_KEPT_MEDIA_PRESENT.value) InuConfig.ARCHIVE_KEPT_MEDIA_PRESENT.value = true
            protection.snapshots[account]?.let { current ->
                for ((name, path) in entries) {
                    current.names.add(name)
                    if (path != null) current.paths.add(path)
                }
            }
        }
        val state = archive.db.executeFast("INSERT OR REPLACE INTO entiny_kept_media(user_id, dialog_id, msg_id, name, path) VALUES(${archive.userId}, ?, ?, ?, ?)")
        try {
            for ((name, path) in entries) {
                state.requery()
                state.bindLong(1, dialogId)
                state.bindInteger(2, msgId)
                state.bindString(3, name)
                if (path != null) state.bindString(4, path) else state.bindNull(4)
                state.step()
            }
        } finally {
            state.dispose()
        }
    }

    internal fun releaseSoon(account: Int, generation: Long) {
        synchronized(lock) {
            if (!InuHooks.isCurrentSlot(account, generation) || releasing[account] == generation) return
            releasing[account] = generation
        }
        val storage = MessagesStorage.getInstance(account)
        storage.storageQueue.postRunnable({
            synchronized(lock) {
                if (releasing[account] != generation) return@postRunnable
                releasing.remove(account)
            }
            if (InuHooks.isCurrentSlot(account, generation)) release(account)
        }, RELEASE_DELAY_MS)
    }

    // entiny: the rows are already gone from entiny_kept_media here; the index is rebuilt so a shared file stays covered by its other rows
    internal fun release(account: Int) {
        val generation = InuHooks.slotGeneration(account)
        if (protection.snapshots[account] != null) reload(account, generation)
        synchronized(lock) {
            if (!InuHooks.isCurrentSlot(account, generation) || !InuHooks.isSlotReady(account)) return
            val current = protection
            if (current.retired != null || !isReady(current)) return
            val empty = current.snapshots.all { it == null || it.names.isEmpty() && it.paths.isEmpty() }
            if (empty && InuConfig.ARCHIVE_KEPT_MEDIA_PRESENT.value) InuConfig.ARCHIVE_KEPT_MEDIA_PRESENT.value = false
        }
    }

    internal fun recordPath(archive: Archive, dialogId: Long, msgId: Int, file: File) {
        val account = archive.account
        val generation = InuHooks.slotGeneration(account)
        val path = file.absolutePath
        archive.db.exec("UPDATE entiny_kept_media SET path = ? WHERE ${archive.own} AND dialog_id = ? AND msg_id = ? AND name = ?", path, dialogId, msgId, file.name)
        synchronized(lock) {
            if (InuHooks.isCurrentSlot(account, generation)) protection.snapshots[account]?.paths?.add(path)
        }
    }

    private fun entriesOf(account: Int, message: TLRPC.Message): List<Pair<String, String?>> {
        val media = MessageObject.getMedia(message) ?: return emptyList()
        if (media is TLRPC.TL_messageMediaEmpty || media is TLRPC.TL_messageMediaWebPage) return emptyList()
        val objects = ArrayList<TLObject>()
        media.photo?.sizes?.filterTo(objects) {
            it !is TLRPC.TL_photoSizeEmpty && it !is TLRPC.TL_photoStrippedSize && it !is TLRPC.TL_photoCachedSize && it !is TLRPC.TL_photoPathSize
        }
        media.document?.let { document ->
            objects.add(document)
            document.thumbs?.filterTo(objects) { it !is TLRPC.TL_photoStrippedSize && it !is TLRPC.TL_photoCachedSize && it !is TLRPC.TL_photoPathSize }
        }
        val loader = FileLoader.getInstance(account)
        val result = LinkedHashMap<String, String?>()
        for (obj in objects) {
            val name = FileLoader.getAttachFileName(obj)
            if (name.isNullOrEmpty() || '/' in name) continue
            val path = try {
                loader.getPathToAttach(obj, null, false, true)?.takeIf { it.isFile }?.absolutePath
                    ?: loader.getPathToAttach(obj, null, true, true)?.takeIf { it.isFile }?.absolutePath
            } catch (e: Throwable) {
                null
            }
            result[name] = path
            if (obj is TLRPC.Document) result["q_$name"] = path?.let { File(File(it).parentFile, "q_${File(it).name}").absolutePath }
        }
        return result.entries.map { it.key to it.value }
    }
}
