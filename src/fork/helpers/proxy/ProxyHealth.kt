package desu.inugram.helpers.proxy

internal class ProxyHealth<T : Any> {
    private val retryDelays = longArrayOf(2_000L, 5_000L)
    private var lastNativeSuccess: Long? = null

    class History<T>(val settings: T) {
        var lastSuccess: Long? = null
        var firstFailure: Long? = null
        var confirmedAt: Long? = null
    }

    fun retryDelay(attempt: Int, ping: Long): Long? =
        if (ping < 0) retryDelays.getOrNull(attempt) else null

    fun record(history: History<T>, ping: Long, native: Boolean, now: Long) {
        if (ping >= 0 || !native) {
            history.firstFailure = null
            history.confirmedAt = null
            if (ping >= 0) {
                history.lastSuccess = now
                if (native) lastNativeSuccess = now
            }
            return
        }

        val first = history.firstFailure
        if (first == null || now - first > 30 * 60_000L) {
            history.firstFailure = now
            history.confirmedAt = null
        } else if (now - first >= 60_000L) {
            history.confirmedAt = now
        }
    }

    fun canDelete(history: History<T>, settings: T, checkedAt: Long, now: Long): Boolean {
        if (history.settings != settings || history.confirmedAt != checkedAt) return false
        if (now - checkedAt !in 0L..5 * 60_000L) return false
        if (history.lastSuccess?.let { now - it < 30 * 60_000L } == true) return false
        // entiny: a network outage can make every endpoint fail at once.
        val working = lastNativeSuccess ?: return false
        return working >= (history.firstFailure ?: return false) && now - working in 0L..120_000L
    }
}
