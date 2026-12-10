package desu.inugram.helpers.download

// entiny: no android imports in this file so the queue rules stay unit-testable on the JVM
object DownloadStatus {
    const val QUEUED = 0
    const val DOWNLOADING = 1
    const val PAUSED = 2
    const val COMPLETED = 3
    const val FAILED = 4
}

enum class DownloadCategory(val id: Int) {
    OTHER(0), PHOTO(1), VIDEO(2), AUDIO(3), VOICE(4), DOCUMENT(5);

    companion object {
        fun fromId(id: Int): DownloadCategory = values().firstOrNull { it.id == id } ?: OTHER
    }
}

object DownloadQueueLogic {
    const val MAX_ATTEMPTS = 3
    const val MAX_PARALLEL = 4

    // entiny: 0 means nothing may run right now
    fun concurrencyLimit(configured: Int, wifiOnly: Boolean, onWifi: Boolean): Int {
        if (wifiOnly && !onWifi) return 0
        return configured.coerceIn(1, MAX_PARALLEL)
    }

    fun statusAfterFailure(attempts: Int): Int =
        if (attempts >= MAX_ATTEMPTS) DownloadStatus.FAILED else DownloadStatus.QUEUED

    // entiny: a download that was running when the process died has nothing running behind it anymore
    fun statusAfterRestart(status: Int): Int =
        if (status == DownloadStatus.DOWNLOADING) DownloadStatus.QUEUED else status

    fun isPending(status: Int): Boolean = status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING

    fun <T> pickToStart(items: List<T>, status: (T) -> Int, limit: Int): List<T> {
        val free = limit - items.count { status(it) == DownloadStatus.DOWNLOADING }
        if (free <= 0) return emptyList()
        return items.filter { status(it) == DownloadStatus.QUEUED }.take(free)
    }

    fun excessRunning(running: Int, limit: Int): Int = (running - limit).coerceAtLeast(0)

    fun progress(downloaded: Long, size: Long): Float =
        if (size <= 0L) 0f else (downloaded.toFloat() / size.toFloat()).coerceIn(0f, 1f)
}
