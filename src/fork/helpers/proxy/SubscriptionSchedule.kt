package desu.inugram.helpers.proxy

import java.util.Calendar

internal object SubscriptionSchedule {
    fun dueAt(now: Long, last: Long, hours: Int, minute: Int): Long {
        if (minute !in 0..1439) return if (last <= 0 || last > now) now else last + hours.coerceAtLeast(1) * 3600000L
        val target = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, minute / 60)
            set(Calendar.MINUTE, minute % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (last >= target.timeInMillis && last <= now) target.add(Calendar.DATE, 1)
        return target.timeInMillis
    }
}
