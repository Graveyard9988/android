package desu.inugram.helpers.update

import desu.inugram.helpers.Http
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.Utilities

object ReleaseNotes {
    private const val SITE_API = "https://entinygram.exp.dog/api/entinygram/changelog"
    private const val LIMIT = 15
    private const val TIMEOUT_MS = 6000
    private const val UPDATE_TIMEOUT_MS = 3500
    private const val TTL_MS = 10L * 60 * 1000

    data class Release(val date: String, val lines: List<String>, val lang: String)

    private val DATE_RE = Regex("""^(\d{4})-(\d{2})-(\d{2})""")
    private val VER_RE = Regex("""(?:entinyGram\s+)?(\d+(?:\.\d+)+)""", RegexOption.IGNORE_CASE)
    private val HEADING_RE = Regex("""^(?:#{1,4}\s+.+|\*\*[^*]+\*\*:?|full changelog.*)$""", RegexOption.IGNORE_CASE)
    private val BULLET_RE = Regex("""^\s*[-*•–]\s+(.*\S)\s*$""")
    private val LINK_RE = Regex("""\[([^\]]+)]\([^)]*\)""")
    private val INLINE_MD_RE = Regex("""\*\*([^*]+)\*\*|\*([^*]+)\*|`([^`]+)`""")

    @Volatile
    private var cache: List<Release>? = null

    @Volatile
    private var cacheLang = ""

    @Volatile
    private var cacheAt = 0L

    fun load(callback: (List<Release>?) -> Unit) {
        val lang = currentLang()
        val cached = cache
        if (cached != null && cacheLang == lang && System.currentTimeMillis() - cacheAt < TTL_MS) {
            callback(cached)
            return
        }
        Utilities.globalQueue.postRunnable {
            val releases = runCatching { fetch(lang) }.getOrNull()
            AndroidUtilities.runOnUIThread {
                if (releases != null) {
                    cache = releases
                    cacheLang = lang
                    cacheAt = System.currentTimeMillis()
                }
                callback(releases)
            }
        }
    }

    // entiny: called on globalQueue by UpdateHelper when a release post has no embedded notes
    fun fetchForUpdate(appVerName: String, verCode: Int): String? {
        val entries = fetchJson(UPDATE_TIMEOUT_MS) ?: return null
        val dayNum = verCode / 100
        val isoDate = if (dayNum in 20000101..29991231) {
            val s = dayNum.toString()
            "${s.substring(0, 4)}-${s.substring(4, 6)}-${s.substring(6, 8)}"
        } else {
            ""
        }
        var dateMatch: JSONObject? = null
        var verMatch: JSONObject? = null
        for (i in 0 until entries.length()) {
            val obj = entries.optJSONObject(i) ?: continue
            val ver = obj.optString("version")
            val pub = obj.optString("published_at")
            val sameDate = isoDate.isNotEmpty() && pub.startsWith(isoDate)
            val sameVer = appVerName.isNotEmpty() && ver.startsWith(appVerName)
            if (sameDate && sameVer) {
                return formatForDialog(extractLines(obj, currentLang()).second)
            }
            if (sameDate && dateMatch == null) dateMatch = obj
            if (sameVer && verMatch == null) verMatch = obj
        }
        val chosen = dateMatch ?: verMatch ?: return null
        return formatForDialog(extractLines(chosen, currentLang()).second)
    }

    fun currentLang(): String =
        if (LocaleController.getInstance().currentLocale?.language == "uk") "uk" else "en"

    private fun fetchJson(timeoutMs: Int): JSONArray? {
        val response = Http.request(
            SITE_API,
            headers = mapOf("Accept" to "application/json"),
            connectTimeout = timeoutMs,
            readTimeout = timeoutMs,
        )
        if (response.code != 200) return null
        return JSONArray(response.body)
    }

    private fun fetch(lang: String): List<Release>? {
        val entries = fetchJson(TIMEOUT_MS) ?: return null
        val releases = ArrayList<Release>(minOf(entries.length(), LIMIT))
        for (i in 0 until entries.length()) {
            if (releases.size >= LIMIT) break
            val obj = entries.optJSONObject(i) ?: continue
            val (linesLang, lines) = extractLines(obj, lang)
            if (lines.isEmpty()) continue
            val label = formatHeader(obj.optString("version"), obj.optString("published_at"))
            if (label.isEmpty()) continue
            releases.add(Release(date = label, lines = lines, lang = linesLang))
        }
        return releases
    }

    private fun formatHeader(version: String, publishedAt: String): String {
        val ver = VER_RE.find(version)?.groupValues?.get(1).orEmpty()
        val date = DATE_RE.find(publishedAt)?.let { m ->
            "${m.groupValues[3]}.${m.groupValues[2]}.${m.groupValues[1]}"
        }.orEmpty()
        return when {
            ver.isNotEmpty() && date.isNotEmpty() -> "$ver · $date"
            ver.isNotEmpty() -> ver
            else -> date
        }
    }

    private fun extractLines(obj: JSONObject, lang: String): Pair<String, List<String>> {
        val other = if (lang == "uk") "en" else "uk"
        val md = obj.optJSONObject("md")
        val own = md?.optString(lang).orEmpty()
        val parsed = parseMarkdown(own.ifBlank { md?.optString(other).orEmpty() })
        if (parsed.isNotEmpty()) return (if (own.isBlank()) other else lang) to parsed
        obj.optJSONObject(lang)?.let { return lang to parseCard(it) }
        return other to obj.optJSONObject(other)?.let(::parseCard).orEmpty()
    }

    private fun parseMarkdown(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val lines = ArrayList<String>()
        for (line in raw.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || HEADING_RE.matches(trimmed)) continue
            val bullet = BULLET_RE.find(trimmed)?.groupValues?.get(1) ?: continue
            val cleaned = cleanInline(bullet)
            if (cleaned.isNotEmpty()) lines.add(cleaned)
        }
        return lines
    }

    private fun parseCard(card: JSONObject): List<String> {
        val lines = ArrayList<String>()
        val highlights = card.optJSONArray("highlights")
        if (highlights != null) {
            for (i in 0 until highlights.length()) {
                val h = highlights.optJSONObject(i) ?: continue
                val title = h.optString("title").trim()
                val text = h.optString("text").trim()
                if (title.isNotEmpty() && text.isNotEmpty()) lines.add("$title — $text")
            }
        }
        val fixes = card.optJSONArray("fixes")
        if (fixes != null) {
            for (i in 0 until fixes.length()) {
                val f = fixes.optString(i).trim()
                if (f.isNotEmpty()) lines.add(f)
            }
        }
        return lines
    }

    private fun cleanInline(text: String): String =
        text.replace(LINK_RE, "\$1")
            .replace(INLINE_MD_RE) { m -> m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } } }
            .trim()

    private fun formatForDialog(lines: List<String>): String? =
        if (lines.isEmpty()) null else lines.joinToString("\n") { "– $it" }
}
