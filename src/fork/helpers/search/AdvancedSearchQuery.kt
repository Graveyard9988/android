package desu.inugram.helpers.search

import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.tgnet.TLRPC
import java.time.LocalDate
import java.time.ZoneId
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Parses an advanced search query: regex, operators, exact phrases and exclusions.
 *
 * Operators: from:@user | from:<numeric id>, type:photo|video|voice|round|file|gif|music|poll|link|sticker|forwarded,
 *            ext:pdf, after:YYYY-MM-DD, before:YYYY-MM-DD.
 * Plain text: bare words (AND), "quoted phrase" (exact), -word (exclude).
 * In regex mode every non-operator token joins the pattern instead.
 */
class AdvancedSearchQuery private constructor(
    val include: List<String>,
    val phrases: List<String>,
    val exclude: List<String>,
    val fromUsername: String?,
    val fromId: Long?,
    val types: Set<SearchFilterHelper.FilterItem>,
    val extensions: Set<String>,
    val afterSec: Int?,
    val beforeSec: Int?,
    val regex: Pattern?,
    val caseSensitive: Boolean,
    val regexError: Boolean,
) {
    /** True when anything here needs client-side work the server cannot do. */
    val isActive: Boolean
        get() = regex != null || regexError || phrases.isNotEmpty() || exclude.isNotEmpty() ||
            caseSensitive || extensions.isNotEmpty() || afterSec != null || beforeSec != null ||
            fromUsername != null || fromId != null || types.isNotEmpty()

    /** What goes into TL_messages_search.q. Empty in regex mode: the server cannot run a regex. */
    val serverQuery: String
        get() = if (regex != null || regexError) "" else (include + phrases).joinToString(" ")

    fun matchesText(haystack: CharSequence): Boolean {
        if (regexError) return false
        if (regex != null) {
            return try {
                regex.matcher(TimedSequence(haystack, System.nanoTime() + REGEX_BUDGET_NS)).find()
            } catch (_: RegexTimeout) {
                false
            }
        }
        val ic = !caseSensitive
        val text = haystack.toString()
        if (include.any { !text.contains(it, ic) }) return false
        if (phrases.any { !text.contains(it, ic) }) return false
        if (exclude.any { text.contains(it, ic) }) return false
        return true
    }

    fun matchesDate(dateSec: Int): Boolean =
        (afterSec == null || dateSec >= afterSec) && (beforeSec == null || dateSec < beforeSec)

    fun matchesExtension(fileName: String?): Boolean {
        if (extensions.isEmpty()) return true
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext in extensions
    }

    /** Resolved against users already cached by MessagesController — no extra network call. */
    fun matchesSender(account: Int, message: TLRPC.Message): Boolean {
        if (fromId == null && fromUsername == null) return true
        val senderId = MessageObject.getFromChatId(message)
        if (fromId != null) return senderId == fromId
        if (senderId <= 0) return false
        val user = MessagesController.getInstance(account).getUser(senderId) ?: return false
        val wanted = fromUsername!!
        if (user.username?.equals(wanted, ignoreCase = true) == true) return true
        return user.usernames?.any { it.username.equals(wanted, ignoreCase = true) } == true
    }

    /** Message body + hidden hyperlink targets + document file name. */
    fun haystackFor(message: TLRPC.Message, fileName: String?): String {
        val sb = StringBuilder()
        message.message?.let { sb.append(it) }
        message.entities?.forEach { entity ->
            if (entity is TLRPC.TL_messageEntityTextUrl && !entity.url.isNullOrEmpty()) {
                sb.append(' ').append(entity.url)
            }
        }
        if (!fileName.isNullOrEmpty()) sb.append(' ').append(fileName)
        return sb.toString()
    }

    private class RegexTimeout : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    /** Aborts regex evaluation once the per-message budget is spent, to survive ReDoS patterns. */
    private class TimedSequence(private val s: CharSequence, private val deadlineNs: Long) : CharSequence {
        private var calls = 0
        override val length: Int get() = s.length
        override fun get(index: Int): Char {
            if ((++calls and 0x3FF) == 0 && System.nanoTime() > deadlineNs) throw RegexTimeout()
            return s[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            TimedSequence(s.subSequence(startIndex, endIndex), deadlineNs)
        override fun toString(): String = s.toString()
    }

    companion object {
        private const val REGEX_BUDGET_NS = 50_000_000L
        private val OPERATOR_KEYS = setOf("from", "type", "ext", "after", "before")

        @JvmStatic
        fun looksAdvanced(raw: String?): Boolean {
            if (raw.isNullOrEmpty()) return false
            if (raw.contains('"')) return true
            if (raw.split(' ').any { it.length > 1 && it.startsWith('-') }) return true
            return OPERATOR_KEYS.any { raw.contains("$it:", ignoreCase = true) }
        }

        @JvmStatic
        fun parse(raw: String?, regexMode: Boolean, caseSensitive: Boolean): AdvancedSearchQuery? {
            if (raw.isNullOrEmpty() && !regexMode) return null
            if (!regexMode && !caseSensitive && !looksAdvanced(raw)) return null

            var fromUsername: String? = null
            var fromId: Long? = null
            val types = mutableSetOf<SearchFilterHelper.FilterItem>()
            val exts = mutableSetOf<String>()
            var after: Int? = null
            var before: Int? = null
            val include = mutableListOf<String>()
            val phrases = mutableListOf<String>()
            val exclude = mutableListOf<String>()
            val regexTokens = mutableListOf<String>()

            val source = raw.orEmpty()
            // spans of the operator tokens, cut out of the regex source so the pattern keeps its own spacing
            val operatorSpans = mutableListOf<IntRange>()
            for ((span, token) in tokenize(source)) {
                val colon = token.indexOf(':')
                val key = if (colon > 0) token.substring(0, colon).lowercase() else null
                // entiny: from:"name" works too
                val value = if (colon > 0) token.substring(colon + 1).trim('"') else ""
                // an operator with a value we cannot read (type:nonsense, after:tomorrow) stays plain text, so it is never silently dropped
                val isOperator = key != null && key in OPERATOR_KEYS && value.isNotEmpty() && when (key) {
                    "from" -> {
                        val v = value.removePrefix("@")
                        val asId = v.toLongOrNull()
                        when {
                            v.isEmpty() -> false
                            asId != null -> { fromId = asId; true }
                            else -> { fromUsername = v; true }
                        }
                    }
                    "type" -> typeOf(value)?.let { types.add(it) } != null
                    "ext" -> {
                        val e = value.removePrefix(".").lowercase()
                        if (e.isEmpty()) false else { exts.add(e); true }
                    }
                    "after" -> parseDay(value)?.let { after = it } != null
                    "before" -> parseDay(value)?.let { before = it } != null
                    else -> false
                }
                when {
                    isOperator -> operatorSpans.add(span)
                    regexMode -> regexTokens.add(token)
                    token.length > 1 && token.startsWith('"') && token.endsWith('"') ->
                        phrases.add(token.substring(1, token.length - 1))
                    token.length > 1 && token.startsWith('-') -> exclude.add(token.substring(1))
                    else -> include.add(token)
                }
            }

            var pattern: Pattern? = null
            var error = false
            if (regexMode) {
                val src = withoutSpans(source, operatorSpans).trim()
                if (src.isNotEmpty()) {
                    try {
                        var flags = Pattern.MULTILINE
                        if (!caseSensitive) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                        pattern = Pattern.compile(src, flags)
                    } catch (_: PatternSyntaxException) {
                        error = true
                    }
                }
            }

            val result = AdvancedSearchQuery(
                include, phrases, exclude, fromUsername, fromId, types, exts,
                after, before, pattern, caseSensitive, error,
            )
            return if (result.isActive) result else null
        }

        private fun typeOf(value: String): SearchFilterHelper.FilterItem? = when (value.lowercase()) {
            "photo", "photos", "image", "images" -> SearchFilterHelper.FilterItem.PHOTOS
            "video", "videos" -> SearchFilterHelper.FilterItem.VIDEOS
            "voice" -> SearchFilterHelper.FilterItem.VOICE
            "round", "videomessage" -> SearchFilterHelper.FilterItem.ROUND
            "file", "files", "doc", "document", "documents" -> SearchFilterHelper.FilterItem.FILES
            "gif", "gifs" -> SearchFilterHelper.FilterItem.GIFS
            "music", "audio" -> SearchFilterHelper.FilterItem.MUSIC
            "poll", "polls" -> SearchFilterHelper.FilterItem.POLL
            "link", "links", "url", "urls" -> SearchFilterHelper.FilterItem.LINKS
            "sticker", "stickers" -> SearchFilterHelper.FilterItem.STICKERS
            "forward", "forwarded", "fwd" -> SearchFilterHelper.FilterItem.FORWARDED
            else -> null
        }

        /** Splits on whitespace, keeping "quoted phrases" (quotes kept) as a single token, with where each one sits in the input. */
        private fun tokenize(s: String): List<Pair<IntRange, String>> {
            val out = mutableListOf<Pair<IntRange, String>>()
            val sb = StringBuilder()
            var inQuote = false
            var start = 0
            fun flush(end: Int) {
                if (sb.isNotEmpty()) {
                    out.add((start until end) to sb.toString())
                    sb.setLength(0)
                }
            }
            for ((i, c) in s.withIndex()) {
                when {
                    c == '"' -> { if (sb.isEmpty()) start = i; sb.append(c); inQuote = !inQuote }
                    c.isWhitespace() && !inQuote -> flush(i)
                    else -> { if (sb.isEmpty()) start = i; sb.append(c) }
                }
            }
            flush(s.length)
            return out
        }

        private fun withoutSpans(s: String, spans: List<IntRange>): String {
            if (spans.isEmpty()) return s
            val sb = StringBuilder(s)
            for (span in spans.sortedByDescending { it.first }) sb.delete(span.first, span.last + 1)
            return sb.toString()
        }

        /** `after:` is inclusive from 00:00 local; `before:` is exclusive from 00:00. */
        private fun parseDay(value: String): Int? = try {
            LocalDate.parse(value).atStartOfDay(ZoneId.systemDefault()).toEpochSecond().coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        } catch (_: Exception) {
            null
        }
    }
}
