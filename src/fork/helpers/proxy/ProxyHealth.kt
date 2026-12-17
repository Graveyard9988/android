package desu.inugram.helpers.proxy

internal object ProxyHealth {
    private val retryDelays = longArrayOf(2_000L, 5_000L)

    fun retryDelay(attempt: Int, ping: Long): Long? =
        if (ping < 0) retryDelays.getOrNull(attempt) else null
}
