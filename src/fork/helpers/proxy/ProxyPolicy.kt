package desu.inugram.helpers.proxy

internal class ProxyPolicy<T : Any> {
    private val uses = mutableMapOf<T, Int>()

    fun choose(mode: Int, order: List<T>, current: T?, ping: Map<T, Long>): T? {
        val ready = order.filter { (ping[it] ?: -1L) >= 0 }
        return when (mode) {
            1 -> ready.minWithOrNull(compareBy<T> { uses[it] ?: 0 }.thenBy { ping[it] })
            2 -> {
                val next = order.indexOf(current) + 1
                (order.drop(next) + order.take(next)).firstOrNull { (ping[it] ?: -1L) >= 0 }
            }
            else -> ready.minByOrNull { ping.getValue(it) }
        }
    }

    fun connected(proxy: T, all: List<T>) {
        uses.keys.retainAll(all.toSet())
        uses[proxy] = (uses[proxy] ?: 0) + 1
    }
}
