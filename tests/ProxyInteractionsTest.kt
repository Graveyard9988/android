package desu.inugram.helpers.proxy

fun main() {
    val shared = setOf("shared")
    val second = ProxyOwnership.retained(emptySet(), shared + "manual", shared, false, null)
    check(second == shared)
    check(ProxyOwnership.obsolete(shared, emptySet(), second).isEmpty())
    check(ProxyOwnership.obsolete(second, emptySet(), emptySet()) == shared)
    val old = shared + "selected" + "gone"
    val keep = ProxyOwnership.retained(old, emptySet(), second, false, "selected")
    check(keep == setOf("selected"))
    check(ProxyOwnership.obsolete(old, keep, second) == setOf("gone"))
    check(ProxyOwnership.retained(old, emptySet(), second, true, null) == old)

    val policy = ProxyPolicy<String>()
    val order = listOf("a", "b", "c")
    val pings = mapOf("a" to 1700L, "b" to -1L, "c" to 80L)
    check(policy.choose(2, order, "c", pings) == "a")
    check(policy.choose(2, order, "a", pings) == "c")
    check(policy.choose(3, order, "a", pings) == "c")
    policy.connected("c", order)
    check(policy.choose(1, order, "c", pings) == "a")
    check(policy.choose(1, order, "c", emptyMap()) == null)

    for (ping in listOf(0L, 999L, 1000L, 4200L, 9999L, 12000L)) {
        check(ProxyHealth.retryDelay(0, ping) == null)
        for (mode in 1..3) check(policy.choose(mode, order, "a", mapOf("b" to ping)) == "b")
    }
    for (failure in listOf(-1L, -2L, -3L)) {
        check(ProxyHealth.retryDelay(0, failure) == 2000L)
        check(ProxyHealth.retryDelay(1, failure) == 5000L)
        check(ProxyHealth.retryDelay(2, failure) == null)
    }
    println("Proxy ownership, rotation, high latency and bounded retries passed")
}
