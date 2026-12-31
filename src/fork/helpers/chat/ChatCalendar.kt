package desu.inugram.helpers.chat

import android.icu.text.DateFormat
import android.icu.text.SimpleDateFormat
import android.icu.util.Calendar
import android.icu.util.TimeZone
import android.icu.util.ULocale
import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.time.FastDateFormat
import java.util.Date

object ChatCalendar {
    val choices = listOf(
        "", "persian", "islamic-umalqura", "islamic-civil", "islamic", "islamic-tbla",
        "indian", "hebrew", "buddhist", "japanese", "roc", "chinese", "dangi", "ethiopic", "coptic",
    )

    private class Cached(val locale: ULocale, val zone: String, val format: DateFormat)
    private val last = ThreadLocal<Cached>()

    private fun locale(id: String) = ULocale.forLocale(LocaleController.getInstance().currentLocale)
        .setKeywordValue("calendar", id)

    fun label(id: String): String {
        if (id.isEmpty() || id !in choices) return LocaleController.getString(R.string.Default)
        return locale(id).getDisplayKeywordValue("calendar", ULocale.forLocale(LocaleController.getInstance().currentLocale))
    }

    @JvmStatic
    fun format(seconds: Long): String? = render(InuConfig.CHAT_CALENDAR.value, seconds)

    fun render(id: String, seconds: Long): String? {
        if (id.isEmpty() || id !in choices) return null
        return try {
            val locale = locale(id)
            val zone = java.util.TimeZone.getDefault().id
            val cached = last.get()
            val formatter = if (cached != null && cached.locale == locale && cached.zone == zone) {
                cached.format
            } else {
                val format = when (id) {
                    "ethiopic", "coptic" -> SimpleDateFormat("d MMMM y", locale)
                    else -> DateFormat.getInstanceForSkeleton("yMMMd", locale)
                }
                if (format.calendar.type != id) return null
                format.timeZone = TimeZone.getTimeZone(zone)
                // entiny: older ICU data can still label modern Japanese dates as Heisei.
                if (id == "japanese") {
                    format.calendar.timeInMillis = 1556798400000L // 2 May 2019 UTC
                    if (format.calendar.get(Calendar.YEAR) != 1) return null
                }
                last.set(Cached(locale, zone, format))
                format
            }
            formatter.format(Date(seconds * 1000L))
        } catch (_: RuntimeException) {
            null
        }
    }

    // entiny: only labels change. Telegram retains the original timestamps and day positions.
    @JvmStatic
    fun schedule(stock: FastDateFormat, millis: Long): String {
        val id = InuConfig.CHAT_CALENDAR.value
        if (id.isNotEmpty() && render(id, millis / 1000L) != null) {
            try {
                val pattern = stock.pattern
                val date = SimpleDateFormat(pattern, locale(id))
                date.timeZone = TimeZone.getTimeZone(stock.timeZone.id)
                return date.format(Date(millis))
            } catch (_: RuntimeException) {
                // A custom language pack can supply a pattern unsupported by ICU.
            }
        }
        return stock.format(millis)
    }

    class Grid(@JvmField val title: String, @JvmField val days: Array<String>)

    @JvmStatic
    fun grid(year: Int, month: Int, count: Int): Grid? {
        val id = InuConfig.CHAT_CALENDAR.value
        if (id.isEmpty() || id !in choices) return null
        return try {
            val cursor = java.util.GregorianCalendar().apply {
                clear()
                set(year, month, 1, 12, 0)
            }
            if (render(id, cursor.timeInMillis / 1000L) == null) return null
            val zone = TimeZone.getTimeZone(cursor.timeZone.id)
            val day = SimpleDateFormat("d", locale(id)).apply { timeZone = zone }
            val heading = DateFormat.getInstanceForSkeleton("yMMM", locale(id)).apply { timeZone = zone }
            val months = linkedSetOf<String>()
            val days = Array(count) {
                val instant = cursor.time
                months.add(heading.format(instant))
                cursor.add(java.util.Calendar.DAY_OF_MONTH, 1)
                day.format(instant)
            }
            Grid(months.joinToString(" – "), days)
        } catch (_: RuntimeException) {
            null
        }
    }
}
