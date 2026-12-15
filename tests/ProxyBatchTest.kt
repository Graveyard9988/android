package desu.inugram.helpers.proxy

import java.util.Calendar
import java.util.TimeZone

fun main() {
    val zone = TimeZone.getDefault()
    try {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tehran"))
        val now = Calendar.getInstance().apply {
            clear()
            set(2026, 11, 16, 12, 0)
        }.timeInMillis
        val hour = 3600000L
        for (hours in listOf(1, 6, 24, 72, 168, 336)) {
            check(SubscriptionSchedule.dueAt(now, now, hours, -1) == now + hour * hours)
            check(SubscriptionSchedule.dueAt(now, 0, hours, -1) == now)
        }
        check(SubscriptionSchedule.dueAt(now, 0, 6, 780) == now + hour)
        check(SubscriptionSchedule.dueAt(now, now, 6, 660) == now + 23 * hour)
        check(SubscriptionSchedule.dueAt(now, now - 24 * hour, 6, 720) == now)
        check(SubscriptionSchedule.dueAt(now, now, 6, 720) == now + 24 * hour)
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        val dst = Calendar.getInstance().apply {
            clear()
            set(2026, 2, 7, 8, 0)
        }.timeInMillis
        check(SubscriptionSchedule.dueAt(dst, dst, 6, 480) == dst + 23 * hour)
    } finally {
        TimeZone.setDefault(zone)
    }
    val links = (1..200).map { "https://example.org/اشتراک?token=AbC+$it%2F" }
    val pages = qrPages(links)
    check(pages.size > 1 && pages.all { it.toByteArray().size <= 850 })
    check(pages.flatMap { it.lines() } == links)
    check(qrPages(links.take(1)) == links.take(1))
    check(qrPages(listOf("x".repeat(1000), "y")).size == 2)
    check(runCatching { qrPages(listOf("a\nb")) }.isFailure)
    println("Subscription schedule and QR page tests passed")
}
