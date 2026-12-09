package desu.inugram.helpers.search

import java.util.GregorianCalendar
import java.util.TimeZone
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

class AdvancedSearchQuery private constructor(
    @JvmField val serverQuery: String,
    @JvmField val types: Set<Kind>,
    @JvmField val from: String?,
    @JvmField val extensions: Set<String>,
    @JvmField val after: Int,
    @JvmField val before: Int,
    @JvmField val active: Boolean,
    @JvmField val regexInvalid: Boolean,
    @JvmField val regexLiteral: String?,
    private val phrases: List<String>,
    private val terms: List<String>,
    private val excluded: List<String>,
    private val pattern: Pattern?,
    private val caseSensitive: Boolean,
    private val deepText: Boolean,
) {
    enum class Kind { PHOTO, VIDEO, VOICE, FILE, LINK, FORWARDED, GIF, MUSIC, ROUND, STICKER, POLL }

    class Options(
        @JvmField val regex: Boolean,
        @JvmField val exact: Boolean,
        @JvmField val caseSensitive: Boolean,
        @JvmField val deepText: Boolean,
    ) {
        val any: Boolean get() = regex || exact || caseSensitive || deepText
    }

    class Candidate(
        @JvmField val text: String,
        @JvmField val urls: List<String>,
        @JvmField val fileNames: List<String>,
        @JvmField val kinds: Set<Kind>,
        @JvmField val date: Int,
        @JvmField val fromId: Long,
        @JvmField val fromUsername: String?,
        @JvmField val fromName: String?,
    )

    val hasTextTerms: Boolean get() = serverQuery.isNotEmpty()

    val needsFullScan: Boolean get() = pattern != null || deepText

    private val verifyTerms: Boolean get() = caseSensitive || pattern != null || deepText

    fun matches(c: Candidate): Boolean {
        if (regexInvalid) return false
        if (types.isNotEmpty() && c.kinds.none { it in types }) return false
        if (extensions.isNotEmpty() && c.fileNames.none { extensionOf(it) in extensions }) return false
        if (after != 0 && c.date < after) return false
        if (before != 0 && c.date >= before) return false
        if (from != null && !matchesSender(c)) return false
        val hay = haystack(c)
        for (word in excluded) {
            if (hay.contains(word, ignoreCase = !caseSensitive)) return false
        }
        for (phrase in phrases) {
            if (!hay.contains(phrase, ignoreCase = !caseSensitive)) return false
        }
        if (verifyTerms) {
            for (term in terms) {
                if (!hay.contains(term, ignoreCase = !caseSensitive)) return false
            }
        }
        if (pattern != null) {
            val limited = Deadline(hay.take(MAX_TEXT), System.nanoTime() + REGEX_BUDGET_NS)
            try {
                if (!pattern.matcher(limited).find()) return false
            } catch (_: RegexTimeout) {
                return false
            }
        }
        return true
    }

    private fun haystack(c: Candidate): String {
        if (!deepText || c.urls.isEmpty() && c.fileNames.isEmpty()) return c.text
        val sb = StringBuilder(c.text)
        for (url in c.urls) sb.append('\n').append(url)
        for (name in c.fileNames) sb.append('\n').append(name)
        return sb.toString()
    }

    private fun matchesSender(c: Candidate): Boolean {
        val wanted = from ?: return true
        val id = wanted.toLongOrNull()
        if (id != null) return c.fromId == id || c.fromId == -id
        if (c.fromUsername != null && c.fromUsername.equals(wanted, ignoreCase = true)) return true
        return c.fromName != null && c.fromName.contains(wanted, ignoreCase = true)
    }

    private class Draft {
        val types = LinkedHashSet<Kind>()
        val extensions = LinkedHashSet<String>()
        var from: String? = null
        var after = 0
        var before = 0

        fun apply(key: String, value: String, zone: TimeZone): Boolean {
            when (key) {
                "from" -> {
                    val v = value.trim().removePrefix("@")
                    if (v.isEmpty()) return false
                    from = v
                }
                "type" -> {
                    val kinds = value.split(',').mapNotNull { kindOf(it.trim()) }
                    if (kinds.isEmpty()) return false
                    types.addAll(kinds)
                }
                "ext" -> {
                    val exts = value.split(',').map { it.trim().trimStart('.').lowercase() }.filter { it.isNotEmpty() }
                    if (exts.isEmpty()) return false
                    extensions.addAll(exts)
                }
                "after" -> after = dayStart(value.trim(), zone) ?: return false
                "before" -> before = dayStart(value.trim(), zone) ?: return false
                else -> return false
            }
            return true
        }
    }

    private class RegexTimeout : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    private class Deadline(private val inner: CharSequence, private val limit: Long) : CharSequence {
        private var calls = 0
        override val length: Int get() = inner.length
        override fun get(index: Int): Char {
            if ((++calls and 0xFFF) == 0 && System.nanoTime() > limit) throw RegexTimeout()
            return inner[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            Deadline(inner.subSequence(startIndex, endIndex), limit)

        override fun toString(): String = inner.toString()
    }

    companion object {
        private const val MAX_TEXT = 50_000
        private const val REGEX_BUDGET_NS = 60_000_000L

        private val OPERATORS = setOf("from", "type", "ext", "after", "before")
        private val TOKEN = Regex("""(-?)(?:(\w+):)?(?:"([^"]*)"?|(\S+))""")
        private val OPERATOR_TOKEN =
            Regex("""(?<![^\s])(from|type|ext|after|before):(?:"([^"]*)"|(\S+))""", RegexOption.IGNORE_CASE)
        private val DAY = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""")

        @JvmStatic
        fun parse(raw: String, options: Options, zone: TimeZone = TimeZone.getDefault()): AdvancedSearchQuery {
            val draft = Draft()
            val terms = ArrayList<String>()
            val phrases = ArrayList<String>()
            val excluded = ArrayList<String>()
            var pattern: Pattern? = null
            var literal: String? = null
            var regexInvalid = false
            var operatorUsed = false

            if (options.regex) {
                val remainder = StringBuilder(raw)
                for (m in OPERATOR_TOKEN.findAll(raw).toList().asReversed()) {
                    val value = m.groups[2]?.value ?: m.groups[3]?.value ?: ""
                    if (draft.apply(m.groupValues[1].lowercase(), value, zone)) {
                        operatorUsed = true
                        remainder.delete(m.range.first, m.range.last + 1)
                    }
                }
                val source = remainder.toString().trim()
                if (source.isNotEmpty()) {
                    var flags = Pattern.MULTILINE
                    if (!options.caseSensitive) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                    try {
                        pattern = Pattern.compile(source, flags)
                        literal = literalOf(source)
                    } catch (_: PatternSyntaxException) {
                        regexInvalid = true
                    }
                }
            } else {
                for (m in TOKEN.findAll(raw)) {
                    val negated = m.groupValues[1] == "-"
                    val key = m.groups[2]?.value
                    val quoted = m.groups[3]?.value
                    val bare = m.groups[4]?.value
                    val value = quoted ?: bare ?: ""
                    if (!negated && key != null && key.lowercase() in OPERATORS &&
                        draft.apply(key.lowercase(), value, zone)
                    ) {
                        operatorUsed = true
                        continue
                    }
                    val text = if (key != null) "$key:$value" else value
                    if (text.isBlank()) continue
                    when {
                        negated -> excluded.add(text)
                        quoted != null && key == null -> phrases.add(text)
                        else -> terms.add(text)
                    }
                }
                if (options.exact && terms.isNotEmpty()) {
                    phrases.add(0, terms.joinToString(" "))
                    terms.clear()
                }
            }

            val serverWords = ArrayList<String>(terms)
            for (phrase in phrases) serverWords.addAll(phrase.split(Regex("\\s+")).filter { it.isNotEmpty() })
            val active = options.any || operatorUsed || excluded.isNotEmpty() || phrases.isNotEmpty()
            return AdvancedSearchQuery(
                if (pattern != null || regexInvalid) "" else serverWords.joinToString(" "),
                draft.types, draft.from, draft.extensions, draft.after, draft.before,
                active, regexInvalid, literal, phrases, terms, excluded, pattern,
                options.caseSensitive, options.deepText,
            )
        }

        @JvmStatic
        fun literalOf(source: String): String? {
            if (source.contains('|')) return null
            var best = ""
            val cur = StringBuilder()
            var depth = 0
            var i = 0
            fun flush() {
                if (cur.length > best.length) best = cur.toString()
                cur.setLength(0)
            }
            while (i < source.length) {
                val ch = source[i]
                when {
                    ch == '\\' -> {
                        flush()
                        i += 2
                        continue
                    }
                    ch == '[' -> {
                        flush()
                        i = classEnd(source, i)
                        continue
                    }
                    ch == '(' -> {
                        flush()
                        depth++
                    }
                    ch == ')' -> {
                        flush()
                        if (depth > 0) depth--
                    }
                    depth > 0 -> flush()
                    ch.isLetterOrDigit() -> {
                        val next = source.getOrNull(i + 1)
                        if (next == '?' || next == '*' || next == '{') flush() else cur.append(ch)
                    }
                    else -> flush()
                }
                i++
            }
            flush()
            return best.takeIf { it.length >= 3 }
        }

        private fun classEnd(source: String, start: Int): Int {
            var j = start + 1
            if (j < source.length && source[j] == '^') j++
            if (j < source.length && source[j] == ']') j++
            while (j < source.length && source[j] != ']') {
                if (source[j] == '\\') j++
                j++
            }
            return j + 1
        }

        @JvmStatic
        fun extensionOf(fileName: String): String =
            if (fileName.contains('.')) fileName.substringAfterLast('.').lowercase() else ""

        private fun kindOf(name: String): Kind? = when (name.lowercase()) {
            "photo", "photos", "image", "images" -> Kind.PHOTO
            "video", "videos" -> Kind.VIDEO
            "voice" -> Kind.VOICE
            "file", "files", "document", "documents", "doc" -> Kind.FILE
            "link", "links", "url", "urls" -> Kind.LINK
            "forwarded", "forward", "fwd" -> Kind.FORWARDED
            "gif", "gifs" -> Kind.GIF
            "music", "audio" -> Kind.MUSIC
            "round", "roundvideo" -> Kind.ROUND
            "sticker", "stickers" -> Kind.STICKER
            "poll", "polls" -> Kind.POLL
            else -> null
        }

        private fun dayStart(value: String, zone: TimeZone): Int? {
            val m = DAY.matchEntire(value) ?: return null
            val year = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            val day = m.groupValues[3].toInt()
            if (month !in 1..12 || day !in 1..31) return null
            val cal = GregorianCalendar(zone)
            cal.isLenient = false
            cal.clear()
            cal.set(year, month - 1, day, 0, 0, 0)
            return try {
                (cal.timeInMillis / 1000).toInt()
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
