package desu.inugram.helpers.archive

import android.os.SystemClock
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.ui.settings.CacheManagementSettingsActivity
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.LaunchActivity

// entiny: per account; the oldest attachments go first, the message rows and their text stay
object ArchiveQuota {
    private class Scan(val generation: Long, var again: Boolean = false)
    private val scheduled = HashMap<Int, Scan>()
    const val PAUSE = -1
    private const val GIB = 1024L * 1024 * 1024
    internal const val PAUSE_BYTES = 5 * GIB
    private val OPTIONS_GB = intArrayOf(PAUSE, 0, 1, 2, 5)
    private class Usage(var bytes: Long, val limit: Long) {
        private val measured = SystemClock.elapsedRealtime()
        fun fresh(forLimit: Long) = limit == forLimit && SystemClock.elapsedRealtime() - measured < 300_000L
    }
    private val usage = HashMap<Long, Usage>()
    private val waiting = HashMap<Long, ArrayList<() -> Unit>>()
    private val refused = Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())
    private var refusalShown = false

    fun options(): IntArray = OPTIONS_GB

    fun label(gb: Int): String = when (gb) {
        PAUSE -> LocaleController.getString(R.string.InuArchiveQuotaPause) + " · " + AndroidUtilities.formatFileSize(PAUSE_BYTES)
        0 -> LocaleController.getString(R.string.InuArchiveQuotaOff)
        else -> AndroidUtilities.formatFileSize(gb * GIB)
    }

    internal fun pauseInfo(): String =
        LocaleController.formatString(R.string.InuArchiveQuotaPauseInfo, AndroidUtilities.formatFileSize(PAUSE_BYTES))

    internal fun isPaused(userId: Long, bytes: Long): Boolean =
        InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value == PAUSE && (bytes >= PAUSE_BYTES || userId in refused)

    // entiny: once per app start, and only when there is a screen to show it on
    private fun reportRefusal(userId: Long) {
        refused.add(userId)
        AndroidUtilities.runOnUIThread {
            if (refusalShown || ApplicationLoader.mainInterfacePaused) return@runOnUIThread
            val fragment = LaunchActivity.getSafeLastFragment() ?: return@runOnUIThread
            refusalShown = true
            BulletinFactory.global().createSimpleBulletin(
                R.raw.info, LocaleController.getString(R.string.InuArchiveMediaRefused), LocaleController.getString(R.string.InuArchiveMediaReview),
            ) { fragment.presentFragment(CacheManagementSettingsActivity()) }.show()
        }
    }

    private fun limitBytes(): Long = InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value.coerceAtLeast(0) * GIB

    // entiny: only the serial media queue measures and charges saved files, including those still waiting for a database write.
    internal fun whenMeasured(account: Int, userId: Long, size: Long, block: (Boolean) -> Unit) = ArchiveMediaHelper.postMediaWork {
        if (InuConfig.ARCHIVE_MEDIA_QUOTA_GB.value != PAUSE) return@postMediaWork block(true)
        val answer = {
            val fits = size <= PAUSE_BYTES - (usage[userId]?.bytes ?: PAUSE_BYTES)
            if (size > 0 && !fits) reportRefusal(userId)
            block(size > 0 && fits)
        }
        if (usage[userId]?.fresh(0L) == true) return@postMediaWork answer()
        val queued = waiting[userId]
        if (queued != null) {
            queued.add(answer)
            return@postMediaWork
        }
        waiting[userId] = arrayListOf(answer)
        val storage = MessagesStorage.getInstance(account)
        storage.storageQueue.postRunnable {
            val inPlace = runCatching { storage.database?.let { ArchiveStore.externalMediaPaths(it) } }.onFailure { FileLog.e(it) }.getOrNull()
            ArchiveMediaHelper.postMediaWork {
                usage[userId] = Usage(inPlace?.let { usedBytes(userId, it) } ?: PAUSE_BYTES, 0L)
                waiting.remove(userId)?.forEach { it() }
            }
        }
    }

    private fun usedBytes(userId: Long, inPlace: List<String>): Long {
        var bytes = 0L
        val complete = ArchiveMediaHelper.forEachCopy(userId) { _, length ->
            bytes += length
            if (bytes >= PAUSE_BYTES) return PAUSE_BYTES
        }
        ArchiveMediaHelper.forEachTelegramFile(inPlace) { _, length -> bytes += length }
        return if (complete) bytes else PAUSE_BYTES
    }

    internal fun needsScanAfterSave(userId: Long, size: Long): Boolean {
        val limit = limitBytes()
        val current = usage[userId] ?: return limit > 0
        current.bytes += size
        return limit > 0 && (!current.fresh(limit) || current.bytes > limit)
    }

    internal fun forgetUsage(userId: Long) {
        usage.remove(userId)
        refused.remove(userId)
    }

    @JvmStatic
    fun schedule(account: Int) = schedule(account, InuHooks.slotGeneration(account))

    internal fun schedule(account: Int, generation: Long) {
        if (limitBytes() <= 0) return
        val userId = UserConfig.getInstance(account).clientUserId
        if (userId == 0L || !InuHooks.isCurrentSlot(account, generation)) return
        val scan = synchronized(scheduled) {
            val active = scheduled[account]
            if (active?.generation == generation) {
                active.again = true
                return
            }
            Scan(generation).also { scheduled[account] = it }
        }
        fun finish() {
            val again = synchronized(scheduled) {
                if (scheduled[account] !== scan) return
                scheduled.remove(account)
                scan.again
            }
            if (again) schedule(account, generation)
        }
        val folder = ArchiveMediaHelper.SavedFolder(userId, account)
        val storage = MessagesStorage.getInstance(account)
        ArchiveMediaHelper.postMediaWork(1_000L) {
            if (!folder.isCurrent() || limitBytes() <= 0) return@postMediaWork finish()
            forgetUsage(userId)
            val snapshot = System.currentTimeMillis()
            synchronized(scheduled) { scan.again = false }
            storage.storageQueue.postRunnable {
                if (!folder.isCurrent() || limitBytes() <= 0) return@postRunnable finish()
                val db = storage.database ?: return@postRunnable finish()
                val paths = runCatching { ArchiveStore.mediaByAge(db) }.onFailure { FileLog.e(it) }.getOrNull() ?: return@postRunnable finish()
                ArchiveMediaHelper.postMediaWork {
                    runCatching { enforce(folder, paths, snapshot) }.onFailure { FileLog.e(it) }
                    finish()
                }
            }
        }
    }

    private class Orphan(val dir: File, val name: String, val modified: Long)

    private fun enforce(folder: ArchiveMediaHelper.SavedFolder, paths: List<String>, snapshot: Long) {
        val limit = limitBytes()
        fun current() = folder.isCurrent() && limitBytes() == limit
        if (limit <= 0 || !current()) return
        val linked = LinkedHashMap<String, String>()
        for (path in paths) {
            val real = runCatching { File(path).canonicalPath }.getOrDefault(path)
            val key = if (real == path) path else real
            linked.remove(key)
            linked[key] = path
        }
        val orphans = ArrayList<Orphan>()
        val dirs = HashMap<String, File>()
        var bytes = 0L
        ArchiveMediaHelper.forEachTelegramFile(paths) { _, length -> bytes += length }
        val complete = ArchiveMediaHelper.forEachCopy(folder.userId) { file, length ->
            if (file.path in linked) {
                bytes += length
            } else if (ArchiveMediaHelper.isStaleOrFinal(file)) {
                val modified = file.lastModified()
                if (modified in 1L until snapshot) {
                    bytes += length
                    val parent = file.parent ?: return@forEachCopy
                    orphans.add(Orphan(dirs.getOrPut(parent) { File(parent) }, file.name, modified))
                }
            }
        }
        if (!current()) return
        if (bytes <= limit) {
            if (complete) usage[folder.userId] = Usage(bytes, limit)
            return
        }
        orphans.sortBy { it.modified }
        folder.remove(allowTelegram = true) prune@{ delete ->
            fun remove(file: File) {
                val size = file.length()
                if (size > 0 && current() && delete(file)) bytes -= size
            }
            for (orphan in orphans) {
                if (bytes <= limit || !current()) return@prune true
                val file = File(orphan.dir, orphan.name)
                if (file.lastModified() == orphan.modified) remove(file)
            }
            for (path in linked.values) {
                if (bytes <= limit || !current()) break
                val file = File(path)
                if (file.lastModified() in 1L until snapshot) remove(file)
            }
            true
        }
    }
}
