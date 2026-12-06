package desu.inugram.helpers

import desu.inugram.InuHooks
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
import java.io.File

object CacheStatsHelper {
    enum class Kind { DELETED, EDITS, MEDIA, PRESENCE, RECENT, PILLS, TEMP, LOGS }

    data class Stat(val kind: Kind, val count: Int, val size: Long)

    fun load(account: Int, onResult: (List<Stat>?) -> Unit) {
        val generation = InuHooks.slotGeneration(account)
        val storage = MessagesStorage.getInstance(account)
        if (storage == null) {
            onResult(null)
            return
        }
        storage.storageQueue.postRunnable {
            val db = storage.database
            if (db == null || !InuHooks.isCurrentSlot(account, generation)) {
                AndroidUtilities.runOnUIThread { onResult(null) }
                return@postRunnable
            }
            val stats = runCatching {
                val deleted = InuDatabaseHelper.getTableStat(db, "inu_deleted_messages", "text", 250L)
                val edits = InuDatabaseHelper.getTableStat(db, "inu_edit_history", "text", 150L)
                val recent = InuDatabaseHelper.getTableStat(db, "inu_recent_dialogs", null, 16L)
                val presence = InuDatabaseHelper.getTableStat(db, "inu_presence_logs", "status_type", 24L)
                val media = ArchiveMediaHelper.savedMediaFiles(account, db)
                val temp = tempDirs().flatMap(::filesIn)
                val logs = logFiles()
                val pills = listOf(InuConfig.PILL_STACK_RATE_CACHE.value, InuConfig.PILL_STACK_GOLD_CACHE.value).filter { it.isNotEmpty() }
                listOf(
                    Stat(Kind.DELETED, deleted.count, deleted.estimatedSize),
                    Stat(Kind.EDITS, edits.count, edits.estimatedSize),
                    Stat(Kind.MEDIA, media.size, media.sumOf { it.length() }),
                    Stat(Kind.PRESENCE, presence.count, presence.estimatedSize),
                    Stat(Kind.RECENT, recent.count, recent.estimatedSize),
                    Stat(Kind.PILLS, pills.size, pills.sumOf { it.length.toLong() }),
                    Stat(Kind.TEMP, temp.size, temp.sumOf { it.length() }),
                    Stat(Kind.LOGS, logs.size, logs.sumOf { it.length() }),
                )
            }.onFailure { FileLog.e(it) }.getOrNull()
            AndroidUtilities.runOnUIThread {
                onResult(if (InuHooks.isCurrentSlot(account, generation)) stats else null)
            }
        }
    }

    fun clear(account: Int, kind: Kind, onDone: (Boolean) -> Unit) {
        when (kind) {
            Kind.DELETED -> ArchiveCache.clearCache(account, null, true, onDone)
            Kind.EDITS -> ArchiveCache.clearEditHistory(account, onDone)
            Kind.MEDIA -> InuHooks.runSlotStorageAction(account, onDone) { _, db ->
                val files = ArchiveMediaHelper.savedMediaFiles(account, db)
                ArchiveStore.detachSavedMedia(db)
                desu.inugram.helpers.archive.KeptMedia.release(account, db)
                files.forEach(ArchiveMediaHelper::deleteSavedMediaFile)
                ArchiveCache.invalidateMediaCache(account)
            }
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
