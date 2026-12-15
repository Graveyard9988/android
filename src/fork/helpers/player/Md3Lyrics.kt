package desu.inugram.helpers.player

import java.util.Locale
import kotlin.math.max

class Md3Lyrics private constructor(
    val lines: List<Line>,
    val synced: Boolean,
    val instrumental: Boolean,
    val online: Boolean,
) {
    class Line(val time: Long, val text: String)

    fun toText(): String {
        val sb = StringBuilder()
        for (line in lines) {
            if (synced) {
                val t = max(0L, line.time)
                sb.append(String.format(Locale.US, "[%02d:%02d.%02d]", t / 60000, t / 1000 % 60, t % 1000 / 10))
            }
            sb.append(line.text).append('\n')
        }
        return sb.toString()
    }

    fun indexAt(ms: Long): Int {
        if (!synced) return -1
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].time <= ms) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    companion object {
        private val TIME = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
        private val WORD_TIME = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")
        private val OFFSET = Regex("^\\[offset:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
        private val META = Regex("^\\[[a-zA-Z#]+:.*]$")

        fun instrumental(online: Boolean) = Md3Lyrics(emptyList(), false, true, online)

        fun parse(text: String?, online: Boolean): Md3Lyrics? {
            if (text.isNullOrEmpty()) return null
            val raw = text.lines()
            var offset = 0L
            val timed = ArrayList<Line>()
            val times = ArrayList<Long>()
            for (row in raw) {
                val line = row.trim()
                if (!line.startsWith('[')) continue
                val off = OFFSET.find(line)
                if (off != null) {
                    off.groupValues[1].toLongOrNull()?.let { offset = it }
                    continue
                }
                var end = 0
                times.clear()
                while (end < line.length && line[end] == '[') {
                    val m = TIME.matchAt(line, end) ?: break
                    times.add(toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3]))
                    end = m.range.last + 1
                }
                if (times.isEmpty()) continue
                val content = WORD_TIME.replace(line.substring(end), "").trim()
                for (t in times) timed.add(Line(max(0L, t - offset), content))
            }
            if (timed.isNotEmpty()) {
                timed.sortBy { it.time }
                val out = ArrayList<Line>(timed.size)
                for (i in timed.indices) {
                    val l = timed[i]
                    if (l.text.isEmpty() && (out.isEmpty() || out.last().text.isEmpty() || i == timed.size - 1)) continue
                    out.add(l)
                }
                return if (out.isEmpty()) null else Md3Lyrics(out, true, false, online)
            }
            val plain = ArrayList<Line>()
            for (row in raw) {
                val line = row.trim()
                if (META.matches(line)) continue
                if (line.isEmpty() && (plain.isEmpty() || plain.last().text.isEmpty())) continue
                plain.add(Line(-1, line))
            }
            while (plain.isNotEmpty() && plain.last().text.isEmpty()) plain.removeAt(plain.size - 1)
            return if (plain.isEmpty()) null else Md3Lyrics(plain, false, false, online)
        }

        private fun toMillis(min: String, sec: String, frac: String): Long {
            var ms = min.toLong() * 60_000L + sec.toLong() * 1000L
            if (frac.isNotEmpty()) {
                val f = frac.toLong()
                ms += when (frac.length) {
                    1 -> f * 100L
                    2 -> f * 10L
                    else -> f
                }
            }
            return ms
        }
    }
}
