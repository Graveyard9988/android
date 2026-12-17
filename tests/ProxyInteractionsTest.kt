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

    val health = ProxyHealth<String>()
    val h = ProxyHealth.History("a")
    health.record(h, -1, true, 0)
    health.record(h, -1, true, 60000)
    check(!health.canDelete(h, "a", 60000, 60000))
    health.record(ProxyHealth.History("b"), 3200, true, 60001)
    check(health.canDelete(h, "a", 60000, 60002))
    check(!health.canDelete(h, "edited", 60000, 60002))
    check(!ProxyHealth<String>().canDelete(h, "a", 60000, 60002))
    health.record(h, -2, false, 60003)
    check(!health.canDelete(h, "a", 60003, 60004))
    check(health.retryDelay(0, 4200L) == null)
    println("Proxy ownership, rotation, slow links and deletion checks passed")
}
