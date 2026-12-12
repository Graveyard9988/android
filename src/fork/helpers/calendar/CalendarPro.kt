package desu.inugram.helpers.calendar

import android.icu.text.SimpleDateFormat
import android.icu.util.ULocale
import android.util.Log
import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import java.util.Calendar
import java.util.Date
import java.util.HashMap

// entiny: Calendar Pro, rewrites the dates the app prints into the calendar picked in settings.
// The stock callers ask first and keep their own text when this returns null, so with the region off nothing changes.
object CalendarPro {
    private const val TAG = "CalendarPro"
    private const val DUAL_SEPARATOR = "  ·  "
    private const val CACHE_LIMIT = 512

    // entiny: ICU formats are not thread safe, and chat cells format on several threads
    private val formats: ThreadLocal<HashMap<String, SimpleDateFormat>> = ThreadLocal.withInitial { HashMap() }

    // entiny: FastDateFormat.format(long)
    @JvmStatic
    fun convertMillis(pattern: String?, millis: Long): String? = convert(pattern, Date(millis))

    // entiny: FastDateFormat.format(Date)
    @JvmStatic
    fun convertDate(pattern: String?, date: Date?): String? = if (date == null) null else convert(pattern, date)

    // entiny: LocaleController.formatYearMonthDay, the stock caller passes seconds
    @JvmStatic
    fun dayMonth(seconds: Long): String? {
        val calendar = CalendarRegions.currentCalendar()
        if (calendar.isEmpty()) return null
        return try {
            val date = Date(seconds * 1000)
            if (InuConfig.CALENDAR_TODAY.value) relativeDay(date)?.let { return it }
            render(CalendarPatterns.dayMonth(InuConfig.CALENDAR_YEAR.value, InuConfig.CALENDAR_WEEKDAY.value), date, calendar)
        } catch (e: Throwable) {
            Log.w(TAG, "dayMonth failed", e)
            null
        }
    }

    // entiny: LocaleController.formatYearMont, the stock caller passes seconds
    @JvmStatic
    fun month(seconds: Long): String? {
        val calendar = CalendarRegions.currentCalendar()
        if (calendar.isEmpty()) return null
        return try {
            val date = Date(seconds * 1000)
            render(CalendarPatterns.month(InuConfig.CALENDAR_YEAR.value), date, calendar)
        } catch (e: Throwable) {
            Log.w(TAG, "month failed", e)
            null
        }
    }

    private fun convert(pattern: String?, date: Date): String? {
        val calendar = CalendarRegions.currentCalendar()
        if (calendar.isEmpty()) return null
        if (pattern == null || !CalendarPatterns.applies(pattern)) return null
        return try {
            // entiny: chat headers reach this format, today and yesterday read better as words
            if (InuConfig.CALENDAR_TODAY.value) relativeDay(date)?.let { return it }
            render(CalendarPatterns.target(pattern, InuConfig.CALENDAR_YEAR.value, InuConfig.CALENDAR_WEEKDAY.value), date, calendar)
        } catch (e: Throwable) {
            Log.w(TAG, "convert failed", e)
            null
        }
    }

    // entiny: calendar fields keep this right across months, years and time zones
    private fun relativeDay(date: Date): String? {
        val day = Calendar.getInstance()
        day.time = date
        val now = Calendar.getInstance()
        if (day.get(Calendar.YEAR) == now.get(Calendar.YEAR) && day.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)) {
            return LocaleController.getString(R.string.InuCalendarWordToday)
        }
        now.add(Calendar.DAY_OF_YEAR, -1)
        if (day.get(Calendar.YEAR) == now.get(Calendar.YEAR) && day.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)) {
            return LocaleController.getString(R.string.InuCalendarWordYesterday)
        }
        return null
    }

    private fun render(pattern: String, date: Date, calendar: String): String {
        val base = LocaleController.getInstance().currentLocale
        val cache = formats.get()!!
        val key = "$calendar|$base|$pattern"
        var format = cache[key]
        if (format == null) {
            val locale = ULocale.forLocale(base).setKeywordValue("calendar", calendar)
            format = SimpleDateFormat(pattern, locale)
            if (cache.size > CACHE_LIMIT) cache.clear()
            cache[key] = format
        }
        var text = format.format(date)
        if (InuConfig.CALENDAR_DUAL.value) {
            val plainKey = "g|$base|$pattern"
            var plain = cache[plainKey]
            if (plain == null) {
                plain = SimpleDateFormat(pattern, ULocale.forLocale(base))
                cache[plainKey] = plain
            }
            text = text + DUAL_SEPARATOR + plain.format(date)
        }
        return text
    }

    // entiny: today as the settings page and the confirmation bulletin show it
    @JvmStatic
    fun previewToday(calendar: String, weekday: Boolean, year: Boolean, dual: Boolean): String {
        if (calendar.isEmpty()) return ""
        var pattern = "d MMMM"
        if (year) pattern += " y"
        if (weekday) pattern = "EEEE $pattern"
        val chosen = previewFormat(pattern, calendar)
        if (!dual || chosen.isEmpty()) return chosen
        val plain = previewFormat(pattern, "")
        if (plain.isEmpty()) return chosen
        return chosen + DUAL_SEPARATOR + plain
    }

    private fun previewFormat(pattern: String, calendar: String): String {
        return try {
            var locale = ULocale.forLocale(LocaleController.getInstance().currentLocale)
            if (calendar.isNotEmpty()) locale = locale.setKeywordValue("calendar", calendar)
            SimpleDateFormat(pattern, locale).format(Date())
        } catch (e: Throwable) {
            Log.w(TAG, "preview failed", e)
            ""
        }
    }
}
