package desu.inugram.helpers.calendar

// entiny: no android imports, so the pattern rules stay testable on the JVM
object CalendarPatterns {
    // entiny: only date patterns are rewritten, anything with a clock is left alone
    fun applies(pattern: String?): Boolean {
        if (pattern == null) return false
        if (!pattern.contains('M')) return false
        if (pattern.contains(':')) return false
        return true
    }

    // entiny: the ICU pattern to print with, built from what the app asked for and the year and weekday switches
    fun target(pattern: String, year: Boolean, weekday: Boolean): String {
        val showWeekday = pattern.contains('E') || weekday
        if (!pattern.contains('d')) {
            // entiny: month separators, the month and the year unless it is switched off
            var text = if (pattern.contains("MMMM")) "MMMM" else "MMM"
            if (year) text += " y"
            return text
        }
        if (!pattern.contains("MMMM") && !pattern.contains("MMM")) {
            // entiny: numeric patterns, day then month then year, keeping the separator the app used
            var text = "dd/MM"
            if (pattern.contains('.')) text = "dd.MM"
            if (pattern.contains('-')) text = "dd-MM"
            if (year) {
                text = "dd/MM/yyyy"
                if (pattern.contains('.')) text = "dd.MM.yyyy"
                if (pattern.contains('-')) text = "dd-MM-yyyy"
            }
            return text
        }
        val day = if (pattern.contains("dd")) "dd" else "d"
        val month = if (pattern.contains("MMMM")) "MMMM" else "MMM"
        var text = "$day $month"
        if (year) text += " y"
        if (showWeekday) text = "EEEE $text"
        return text
    }

    fun dayMonth(year: Boolean, weekday: Boolean): String {
        var pattern = "d MMM"
        if (year) pattern = "d MMM y"
        if (weekday) pattern = "EEEE $pattern"
        return pattern
    }

    fun month(year: Boolean): String = if (year) "MMMM y" else "MMMM"
}
