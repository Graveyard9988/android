package desu.inugram.helpers.chat

import android.text.Spanned
import android.text.TextUtils
import desu.inugram.InuConfig
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.URLSpanReplacement

object WebPreviewHelper {
    data class Replacement(val pattern: String, val replacement: String)

    private class ReplacementCache(
        val raw: String,
        val entries: List<Replacement>,
        val compiled: List<Pair<Regex, String>>,
    )

    private val FULL_PREVIEW_SITES = setOf(
        "twitter",
        "x (formerly twitter)",
        "bluesky social",
        "witchsky",
        "blacksky",
        "deer.social",
        "anartia",
    )
    private val FULL_PREVIEW_SUBSTRINGS = arrayOf("fixupx", "fxtwitter", "vxtwitter", "girlcockx")

    val DEFAULT_REPLACEMENTS = listOf(
        Replacement("""(?:x|twitter)\.com/(.*)""", "fixupx.com/$1"),
        Replacement("""(?:www)?\.instagram\.com/(.*)""", "kkclip.com/$1"),
        Replacement("""(vm|vt|www)\.tiktok\.com/(.*)""", "$1.kktiktok.com/$2"),
        Replacement("""(?:www\.)?reddit\.com/(.*)""", "vxreddit.com/$1"),
        Replacement("""bsky\.app/(.*)""", "fxbsky.app/$1"),
        Replacement("""www\.pixiv\.net/(.*)""", "www.phixiv.net/$1"),
        Replacement("""(?:www\.|m\.|mbasic\.)?facebook\.com/(.*)""", "facebed.com/$1"),
    )

    @Volatile
    private var cache: ReplacementCache? = null

    private fun cached(): ReplacementCache {
        val raw = InuConfig.WEB_PREVIEW_REPLACEMENTS.value
        cache?.takeIf { it.raw == raw }?.let { return it }
        val entries = if (raw.isEmpty()) DEFAULT_REPLACEMENTS else try {
            val arr = JSONArray(raw)
            ArrayList<Replacement>(arr.length()).apply {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(Replacement(obj.getString("p"), obj.getString("r")))
                }
            }
        } catch (_: Exception) {
            DEFAULT_REPLACEMENTS
        }
        val compiled = ArrayList<Pair<Regex, String>>(entries.size)
        for (r in entries) {
            try {
                compiled.add(Regex("(?<=https?://|\\s|^)" + r.pattern) to r.replacement)
            } catch (_: Exception) {
            }
        }
        return ReplacementCache(raw, entries, compiled).also { cache = it }
    }

    fun load(): List<Replacement> = cached().entries

    fun save(list: List<Replacement>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(JSONObject().apply {
                put("p", r.pattern)
                put("r", r.replacement)
            })
        }
        InuConfig.WEB_PREVIEW_REPLACEMENTS.value = arr.toString()
    }

    fun isDefault(): Boolean = InuConfig.WEB_PREVIEW_REPLACEMENTS.value.isEmpty()

    fun resetToDefault() {
        InuConfig.WEB_PREVIEW_REPLACEMENTS.value = ""
    }

    @JvmStatic
    fun shouldShowAllLines(webPage: TLRPC.WebPage?): Boolean {
        val rawSiteName = webPage?.site_name ?: return false

        // entiny: admin log original message uses a fake webpage preview that needs all lines
        if (rawSiteName == LocaleController.getString(R.string.EventLogOriginalMessages)) return true

        val siteName = rawSiteName.lowercase()
        if (siteName in FULL_PREVIEW_SITES) return true
        return webPage.cached_page == null && FULL_PREVIEW_SUBSTRINGS.any { siteName.contains(it) }
    }

    @JvmStatic
    fun allUrlsPresent(urls: List<CharSequence>?, text: CharSequence): Boolean {
        if (urls.isNullOrEmpty()) return false
        val spans = (text as? Spanned)?.getSpans(0, text.length, URLSpanReplacement::class.java)
        return urls.all { url ->
            TextUtils.indexOf(text, url) != -1 || spans?.any { TextUtils.equals(it.url, url) } == true
        }
    }

    fun hasUrl(text: CharSequence): Boolean =
        runCatching { AndroidUtilities.WEB_URL.matcher(text).find() }.getOrDefault(false) ||
            (text as? Spanned)?.getSpans(0, text.length, URLSpanReplacement::class.java)?.isNotEmpty() == true

    @JvmStatic
    fun applyReplacements(url: String): String {
        if (!InuConfig.WEB_PREVIEW_REPLACEMENTS_ENABLED.value) return url
        for ((regex, replacement) in cached().compiled) {
            try {
                if (regex.containsMatchIn(url)) {
                    return regex.replaceFirst(url, replacement)
                }
            } catch (_: Exception) {
            }
        }
        return url
    }
}
