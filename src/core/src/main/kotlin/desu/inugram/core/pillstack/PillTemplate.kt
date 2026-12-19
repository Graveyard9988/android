package desu.inugram.core.pillstack

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

class PillTemplate(
    private val root: Any? = null,
    private val status: Int? = null,
    private val latency: Long? = null,
    private val updated: Long? = null,
    private val body: String? = null,
    private val now: Long = System.currentTimeMillis() / 1000,
) {
    fun render(text: String): String = token.replace(text) { match ->
        val parts = match.groupValues[1].split('|')
        format(resolve(parts.first().trim()), parts.drop(1)).take(256)
    }.take(2048)

    fun matches(path: String, op: String, expected: String): Boolean {
        val value = resolve(path)
        if (op == "empty") return value == null || value == ""
        val a = number(value)
        val b = number(expected)
        val equal = if (a != null && b != null) a == b else value != null && scalar(value) == expected
        return when (op) {
            "<" -> a != null && b != null && a < b
            ">" -> a != null && b != null && a > b
            "=" -> equal
            "!=" -> !equal
            else -> false
        }
    }

    private fun resolve(path: String): Any? {
        if (path.isBlank()) return null
        when (path) {
            "\$status" -> return status
            "\$ms" -> return latency
            "\$updated" -> return updated
            "\$now" -> return now
            "\$body" -> return body?.trim()?.take(256)
            "$" -> return root
        }
        var values = listOf(root)
        var many = false
        for (match in segment.findAll(path.removePrefix("$."))) {
            val index = match.groups[1]?.value
            val key = match.groups[2]?.value ?: match.groupValues[3]
            val next = ArrayList<Any?>()
            for (value in values) {
                when {
                    value is List<*> && index == "*" -> {
                        many = true
                        for (child in value) {
                            if (next.size >= MAX_VALUES) break
                            next.add(child)
                        }
                    }
                    value is List<*> && index != null -> {
                        val i = index.toIntOrNull() ?: continue
                        val position = if (i < 0) value.size + i else i
                        if (position in value.indices) next.add(value[position])
                    }
                    value is List<*> && key == "length" -> next.add(value.size)
                    value is Map<*, *> && index == null -> if (value.containsKey(key)) next.add(value[key])
                }
            }
            values = next
            if (values.isEmpty()) break
        }
        return if (many) values else values.firstOrNull()
    }

    private fun format(initial: Any?, filters: List<String>): String {
        var value = initial
        var precision: Int? = null
        var compact = false
        var sign = false
        var percent = false
        var fallback = "—"
        var casing = ""
        var clock = ""
        for (raw in filters) {
            val op = raw.substringBefore(':').trim()
            val arg = raw.substringAfter(':', "")
            when (op) {
                "default" -> fallback = arg
                "upper", "lower" -> casing = op
                "round" -> precision = 0
                "fixed" -> precision = arg.trim().toIntOrNull()?.coerceIn(0, 8)
                "compact" -> compact = true
                "sign" -> sign = true
                "percent" -> percent = true
                "sum", "avg", "min", "max", "first", "last", "count", "join" ->
                    if (value is List<*>) value = aggregate(value, op, arg)
                "abs" -> value = number(value)?.let { abs(it) }
                "add", "sub", "mul", "div" -> {
                    val x = number(value)
                    val y = number(arg)
                    value = if (x == null || y == null) null else when (op) {
                        "add" -> x + y
                        "sub" -> x - y
                        "mul" -> x * y
                        else -> if (y == 0.0) null else x / y
                    }?.takeIf { it.isFinite() }
                }
                "until" -> value = date(arg)?.let { ceil((it - (number(value) ?: now.toDouble())) / 86400).coerceAtLeast(0.0) }
                "time", "ago" -> clock = op
            }
        }
        if (value == null || value == "") return fallback
        val numeric = number(value)
        var result = if (clock.isNotEmpty()) {
            val time = numeric?.toLong() ?: return fallback
            val seconds = if (time > 1_000_000_000_000L) time / 1000 else time
            if (clock == "time") DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(seconds * 1000))
            else elapsed((now - seconds).coerceAtLeast(0))
        } else if (numeric != null && (value is Double || compact || sign || percent || precision != null)) {
            val amount = numeric * if (percent) 100 else 1
            if (!amount.isFinite()) return fallback
            val suffix = if (!compact) 0 else when {
                abs(amount) >= 1e12 -> 4
                abs(amount) >= 1e9 -> 3
                abs(amount) >= 1e6 -> 2
                abs(amount) >= 1e3 -> 1
                else -> 0
            }
            val decimal = BigDecimal.valueOf(amount).movePointLeft(3 * suffix)
            val digits = precision
            val scale = when {
                !compact -> 6
                suffix == 0 -> 2
                abs(decimal.toDouble()) >= 100 -> 0
                else -> 1
            }
            val formatted = if (digits != null) decimal.setScale(digits, RoundingMode.HALF_UP)
                else decimal.setScale(scale, RoundingMode.HALF_UP).stripTrailingZeros()
            (if (sign && amount > 0) "+" else "") + formatted.toPlainString() +
                units[suffix] + (if (percent) "%" else "")
        } else scalar(value) ?: return fallback
        if (casing == "upper") result = result.uppercase(Locale.ROOT)
        if (casing == "lower") result = result.lowercase(Locale.ROOT)
        return result
    }

    private fun aggregate(values: List<*>, op: String, arg: String): Any? {
        when (op) {
            "first" -> return values.firstOrNull()
            "last" -> return values.lastOrNull()
            "count" -> return values.size
            "join" -> return values.asSequence().mapNotNull(::scalar).take(128)
                .joinToString(arg.ifEmpty { ", " }) { it.take(256) }.take(256)
        }
        val numbers = values.mapNotNull(::number)
        if (numbers.isEmpty()) return if (op == "sum") 0 else null
        return when (op) {
            "sum" -> numbers.sum()
            "avg" -> numbers.average()
            "min" -> numbers.minOrNull()
            else -> numbers.maxOrNull()
        }?.takeIf { it.isFinite() }
    }

    private fun scalar(value: Any?): String? = when (value) {
        is Map<*, *> -> "{…}"
        is List<*> -> "[${value.size}]"
        is String, is Number, is Boolean -> value.toString()
        else -> null
    }

    private fun number(value: Any?): Double? = when (value) {
        is Number -> value.toDouble()
        is String -> if (value.length <= 64) value.toDoubleOrNull() else null
        else -> null
    }?.takeIf { it.isFinite() }

    private fun date(input: String): Long? {
        val pattern = when (input.length) {
            10 -> "yyyy-MM-dd"
            16 -> "yyyy-MM-dd HH:mm"
            else -> return null
        }
        return runCatching {
            SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                .parse(input.replace('T', ' '))?.time?.div(1000)
        }.getOrNull()
    }

    private fun elapsed(seconds: Long) = when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m"
        seconds < 86400 -> "${seconds / 3600}h"
        else -> "${seconds / 86400}d"
    }

    companion object {
        private const val MAX_VALUES = 10000
        private val token = Regex("""\{([^{}]+)\}""")
        private val segment = Regex("""\[(-?\d+|\*)]|\["([^"]*)"]|([^.\[\]]+)""")
        private val units = listOf("", "K", "M", "B", "T")
    }
}
