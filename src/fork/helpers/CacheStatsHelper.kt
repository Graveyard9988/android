package desu.inugram.helpers

import desu.inugram.InuHooks
import desu.inugram.helpers.archive.ArchiveDatabase
import desu.inugram.helpers.archive.ArchiveStore
import desu.inugram.InuConfig
import desu.inugram.helpers.archive.ArchiveCache
import desu.inugram.helpers.archive.ArchiveMediaHelper
import desu.inugram.helpers.dialogs.RecentChatsHelper
import desu.inugram.helpers.pillstack.ExchangeRates
import desu.inugram.helpers.pillstack.GoldPrice
import desu.inugram.helpers.security.PresenceHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserConfig
import java.io.File

object CacheStatsHelper {
    enum class Kind { DELETED, EDITS, MEDIA, PRESENCE, RECENT, PILLS, TEMP, LOGS }

    data class Stat(val kind: Kind, val count: Int, val size: Long)

    internal class Snapshot(val stats: List<Stat>, val media: ArchiveMediaHelper.SavedUsage)

    internal fun load(account: Int, onResult: (Snapshot?) -> Unit) {
        val generation = InuHooks.slotGeneration(account)
        val userId = UserConfig.getInstance(account).clientUserId
        fun scan(rows: List<Stat>, paths: List<String>) {
            ArchiveMediaHelper.postMediaWork {
                val media = ArchiveMediaHelper.scanSavedUsage(userId, paths)
                val aggregate = Stat(Kind.MEDIA, media.accounts.values.sumOf { it.count }, media.accounts.values.sumOf { it.bytes })
                AndroidUtilities.runOnUIThread {
                    val current = InuHooks.isCurrentSlot(account, generation) &&
                        UserConfig.getInstance(account).clientUserId == userId
                    onResult(if (current) Snapshot(rows + aggregate, media) else null)
                }
            }
        }
        val storage = MessagesStorage.getInstance(account)
        if (storage == null) {
            scan(emptyList(), emptyList())
            return
        }
        storage.storageQueue.postRunnable {
            val db = storage.database
            if (db == null || !InuHooks.isCurrentSlot(account, generation)) {
                scan(emptyList(), emptyList())
                return@postRunnable
            }
            val paths = runCatching { ArchiveDatabase.read(account) { ArchiveStore.externalMediaPaths(it) }.orEmpty() }.onFailure { FileLog.e(it) }.getOrDefault(emptyList())
            val rows = runCatching {
                val deleted = ArchiveDatabase.read(account) { ArchiveStore.rowStat(it, edits = false) }
                val edits = ArchiveDatabase.read(account) { ArchiveStore.rowStat(it, edits = true) }
                val recent = InuDatabaseHelper.getTableStat(db, "inu_recent_dialogs", null, 16L)
                val presence = InuDatabaseHelper.getTableStat(db, "inu_presence_logs", "status_type", 24L)
                val temp = tempDirs().flatMap(::filesIn)
                val logs = logFiles()
                val pills = listOf(InuConfig.PILL_STACK_RATE_CACHE.value, InuConfig.PILL_STACK_GOLD_CACHE.value).filter { it.isNotEmpty() }
                listOf(
                    Stat(Kind.DELETED, deleted?.count ?: 0, deleted?.estimatedSize ?: 0L),
                    Stat(Kind.EDITS, edits?.count ?: 0, edits?.estimatedSize ?: 0L),
                    Stat(Kind.PRESENCE, presence.count, presence.estimatedSize),
                    Stat(Kind.RECENT, recent.count, recent.estimatedSize),
                    Stat(Kind.PILLS, pills.size, pills.sumOf { it.length.toLong() }),
                    Stat(Kind.TEMP, temp.size, temp.sumOf { it.length() }),
                    Stat(Kind.LOGS, logs.size, logs.sumOf { it.length() }),
                )
            }.onFailure { FileLog.e(it) }.getOrDefault(emptyList())
            scan(rows, paths)
        }
    }

    fun clear(account: Int, kind: Kind, onDone: (Boolean) -> Unit) {
        when (kind) {
            Kind.DELETED -> ArchiveCache.clearCache(account, null, true, onDone)
            Kind.EDITS -> ArchiveCache.clearEditHistory(account, onDone)
            Kind.MEDIA -> onDone(false)
            Kind.PRESENCE -> PresenceHelper.clearLogs(account, null, onDone)
            Kind.RECENT -> RecentChatsHelper.clearRecentDialogs(account, onDone)
            Kind.PILLS -> {
                InuConfig.PILL_STACK_RATE_CACHE.value = ""
                InuConfig.PILL_STACK_RATE_CACHE_TIME.value = 0L
                InuConfig.PILL_STACK_GOLD_CACHE.value = ""
                InuConfig.PILL_STACK_GOLD_CACHE_TIME.value = 0L
                ExchangeRates.clearCache()
                GoldPrice.clearCache()
                onDone(true)
            }
            Kind.TEMP -> onFiles(onDone) { tempDirs().flatMap(::filesIn).forEach { runCatching { it.delete() } } }
            Kind.LOGS -> onFiles(onDone) {
                FileLog.cleanupLogs()
                for (f in listOf(CrashReporter.getLogFile(), CrashReporter.getHeapDumpFile())) runCatching { f.delete() }
            }
        }
    }

    private fun onFiles(onDone: (Boolean) -> Unit, block: () -> Unit) {
        Thread {
            val result = runCatching(block).onFailure { FileLog.e(it) }
            AndroidUtilities.runOnUIThread { onDone(result.isSuccess) }
        }.start()
    }

    private fun filesIn(dir: File): List<File> =
        dir.listFiles()?.flatMap { if (it.isDirectory) filesIn(it) else listOf(it) }?.filter { it.isFile && it.name != ".nomedia" } ?: emptyList()

    private fun tempDirs(): List<File> = listOf(
        File(ApplicationLoader.applicationContext.filesDir, "cache/inu_share_once"),
        File(FileLoader.getInternalCacheDir(), "inu_forward_once"),
    )

    private fun logFiles(): List<File> {
        val result = LinkedHashMap<String, File>()
        AndroidUtilities.getLogsDir()?.let { dir -> filesIn(dir).forEach { result[it.absolutePath] = it } }
        for (f in listOf(CrashReporter.getLogFile(), CrashReporter.getHeapDumpFile())) result[f.absolutePath] = f
        return result.values.filter { it.isFile && it.length() > 0 }
    }
}
