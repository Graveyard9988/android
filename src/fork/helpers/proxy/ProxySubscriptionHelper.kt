package desu.inugram.helpers.proxy

import android.net.Uri
import android.util.Base64
import desu.inugram.helpers.Http
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.Utilities
import org.telegram.utils.proxy.ProxySettings
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

// entiny: one subscription row. proxyLinks remembers which proxies this subscription owns,
// so a replace refresh drops exactly those and leaves hand-added proxies alone.
class ProxySubscription(
    val id: String,
    val url: String,
    var enabled: Boolean = true,
    var lastRefresh: Long = 0L,
    var lastError: String? = null,
    var lastCount: Int = 0,
    val proxyLinks: MutableSet<String> = linkedSetOf(),
) {
    fun toJson(): JSONObject {
        val obj = JSONObject()
        obj.put("id", id)
        obj.put("url", url)
        obj.put("enabled", enabled)
        obj.put("lastRefresh", lastRefresh)
        obj.put("lastError", lastError ?: JSONObject.NULL)
        obj.put("lastCount", lastCount)
        obj.put("links", JSONArray(proxyLinks.toList()))
        return obj
    }

    companion object {
        fun fromJson(obj: JSONObject): ProxySubscription {
            val links = linkedSetOf<String>()
            val arr = obj.optJSONArray("links")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val link = arr.optString(i)
                    if (link.isNotEmpty()) links.add(link)
                }
            }
            val error = obj.optString("lastError")
            return ProxySubscription(
                id = obj.optString("id"),
                url = obj.optString("url"),
                enabled = obj.optBoolean("enabled", true),
                lastRefresh = obj.optLong("lastRefresh", 0L),
                lastError = if (error.isEmpty() || error == "null") null else error,
                lastCount = obj.optInt("lastCount", 0),
                proxyLinks = links,
            )
        }
    }
}

// entiny: subscription urls hold mtproto proxy links. fetched over http(s), decoded (plain or
// base64), parsed with the stock ProxySettings.fromUri and folded into SharedConfig.proxyList.
// network runs on globalQueue; list changes and bulletins bounce back to the ui thread.
object ProxySubscriptionHelper {
    private const val CONNECT_TIMEOUT = 15000
    private const val READ_TIMEOUT = 20000
    private const val MAX_BODY = 512 * 1024
    private const val MIN_INTERVAL = 15 * 60 * 1000L
    private const val FIRST_DELAY = 8000L
    private const val STALE_DELAY = 3000L
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36"
    private val TME_PROXY = Regex("^https?://(?:t\\.me|telegram\\.me|telegram\\.dog)/proxy\\?", RegexOption.IGNORE_CASE)

    @Volatile
    private var cache: MutableList<ProxySubscription>? = null
    private val refreshing = AtomicBoolean(false)
    private val autoTick = Runnable { tick() }

    @JvmStatic
    fun init() {
        if (!ProxySubscriptionConfig.ENABLED.value) return
        schedule(FIRST_DELAY)
    }

    @Synchronized
    fun all(): List<ProxySubscription> = load().toList()

    @Synchronized
    fun add(rawUrl: String): ProxySubscription? {
        val url = rawUrl.trim().substringBefore('#')
        val address = SubscriptionUrl.parse(url) ?: return null
        val list = load()
        if (list.any { SubscriptionUrl.parse(it.url)?.identity == address.identity }) return null
        val sub = ProxySubscription(UUID.randomUUID().toString(), url)
        list.add(sub)
        persist()
        return sub
    }

    @Synchronized
    fun remove(id: String, dropProxies: Boolean) {
        val list = load()
        val sub = list.firstOrNull { it.id == id } ?: return
        if (dropProxies) removeOwned(sub)
        list.remove(sub)
        persist()
    }

    private class Fetched(val sub: ProxySubscription, val parsed: Set<ProxySettings>?, val error: String?)

    // id == null refreshes every enabled subscription; onDone(added, error) runs on the ui thread
    fun refresh(id: String?, onDone: ((Int, String?) -> Unit)?) {
        if (!refreshing.compareAndSet(false, true)) {
            if (onDone != null) AndroidUtilities.runOnUIThread { onDone(0, "busy") }
            return
        }
        val targets = try {
            synchronized(this) {
                load().filter { (id == null && it.enabled) || it.id == id }
            }
        } catch (e: Throwable) {
            // entiny: the flag must not stay set, or every later refresh would answer "busy"
            refreshing.set(false)
            throw e
        }
        Utilities.globalQueue.postRunnable {
            val results = targets.map { sub ->
                try {
                    Fetched(sub, parse(decode(fetch(sub.url))), null)
                } catch (e: Throwable) {
                    val msg = if (e is InvalidSecret) "invalid-secret" else e.javaClass.simpleName
                    FileLog.e("proxy subscription failed: " + msg)
                    Fetched(sub, null, msg)
                }
            }
            // entiny: the proxy ui reads SharedConfig.proxyList on the ui thread, so every change to it happens there
            AndroidUtilities.runOnUIThread {
                var added = 0
                var changed = false
                var firstError: String? = null
                try {
                    synchronized(this) {
                        for (r in results) {
                            if (load().none { it === r.sub }) continue
                            if (r.parsed != null) {
                                val before = SharedConfig.proxyList.size
                                val fresh = applyResult(r.sub, r.parsed)
                                added += fresh
                                // entiny: replace mode can delete proxies without adding any, the list ui must hear about that too
                                if (fresh > 0 || SharedConfig.proxyList.size != before + fresh) changed = true
                            } else {
                                r.sub.lastError = r.error
                                if (firstError == null) firstError = r.error
                            }
                        }
                        persist()
                    }
                    if (changed) {
                        NotificationCenter.getGlobalInstance()
                            .postNotificationName(NotificationCenter.proxySettingsChanged)
                    }
                } finally {
                    refreshing.set(false)
                }
                onDone?.invoke(added, firstError)
            }
        }
    }

    private class InvalidSecret : Exception()

    private fun parse(text: String): Set<ProxySettings> {
        var invalid = false
        val parsed = linkedSetOf<ProxySettings>()
        for (raw in text.lineSequence()) {
            val line = TME_PROXY.replaceFirst(raw.trim(), "tg://proxy?")
            if (line.isEmpty()) continue
            // entiny: socks5://, http:// and https:// links are not t.me links, ProxyLinkParser reads those
            val settings = ProxySettings.fromUri(Uri.parse(line)) ?: ProxyLinkParser.parse(line) ?: continue
            if (ProxyListToolsHelper.invalidSecret(settings)) {
                invalid = true
                continue
            }
            if (settings.isValid) parsed.add(settings)
        }
        if (invalid && (parsed.isEmpty() || !ProxySubscriptionConfig.MERGE.value)) throw InvalidSecret()
        if (parsed.isEmpty()) throw IllegalStateException("no proxy links")
        return parsed
    }

    // ui thread. returns how many NEW proxies this subscription contributed to SharedConfig.proxyList
    private fun applyResult(sub: ProxySubscription, parsed: Set<ProxySettings>): Int {
        SharedConfig.loadProxyList()
        val merge = ProxySubscriptionConfig.MERGE.value
        val links = parsed.mapTo(linkedSetOf()) { it.link }
        val owned = HashSet(sub.proxyLinks)
        // entiny: replace drops only owned proxies missing from the new list, so the proxy in use is never deleted and re-added
        if (!merge) {
            // entiny: a refresh must never disconnect the selected proxy.
            SharedConfig.currentProxy?.settings?.link?.let { links.add(it) }
            removeOwned(sub, links)
        }
        val known = SharedConfig.proxyList.mapTo(HashSet()) { it.settings }
        val fresh = mutableListOf<SharedConfig.ProxyInfo>()
        for (settings in parsed) {
            if (!known.add(settings)) continue
            fresh.add(SharedConfig.ProxyInfo(settings))
        }
        if (fresh.isNotEmpty()) {
            SharedConfig.proxyList.addAll(0, fresh)
            SharedConfig.saveProxyList()
        }
        // entiny: own only what this subscription brought in. a proxy that was already in the list, added
        // by hand or by another subscription, stays unowned so replace and delete never touch it
        sub.proxyLinks.clear()
        sub.proxyLinks.addAll(owned.filter { merge || it in links })
        fresh.mapTo(sub.proxyLinks) { it.settings.link }
        sub.lastRefresh = System.currentTimeMillis()
        sub.lastError = null
        sub.lastCount = parsed.size
        return fresh.size
    }

    // delete proxies owned by this subscription, not shared with another one and not in keep
    private fun removeOwned(sub: ProxySubscription, keep: Set<String> = emptySet()) {
        if (sub.proxyLinks.isEmpty()) return
        val others = HashSet<String>()
        for (s in load()) if (s.id != sub.id) others.addAll(s.proxyLinks)
        SharedConfig.loadProxyList()
        for (info in SharedConfig.proxyList.toList()) {
            val link = info.settings.link
            if (link in sub.proxyLinks && link !in others && link !in keep) SharedConfig.deleteProxy(info)
        }
        sub.proxyLinks.clear()
    }

    private fun fetch(url: String): String {
        val address = requireNotNull(SubscriptionUrl.parse(url))
        val headers = address.headers(USER_AGENT)
        val resp = Http.request(
            url = address.endpoint,
            method = "GET",
            headers = headers,
            followRedirects = "Authorization" !in headers,
            connectTimeout = CONNECT_TIMEOUT,
            readTimeout = READ_TIMEOUT,
            maxChars = MAX_BODY,
        )
        if (resp.code !in 200..299) throw IllegalStateException("http " + resp.code)
        if (resp.body.length > MAX_BODY) throw IllegalStateException("response too large")
        return resp.body
    }

    // body is either links one per line, or a base64 blob of the same: standard alphabet first, then url-safe
    private fun decode(body: String): String {
        // entiny: some servers start the body with a byte order mark, which would break the first link
        val trimmed = body.removePrefix("\uFEFF").trim()
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) jsonToLinks(trimmed)?.let { return it }
        // entiny: a PAC script becomes one link per proxy it names, its rules are not evaluated
        ProxyLinkParser.fromPac(trimmed).takeIf { it.isNotEmpty() }?.let { list -> return list.joinToString("\n") { it.link } }
        if (looksLikeLinks(trimmed)) return trimmed
        val compact = trimmed.filterNot { it.isWhitespace() }
        val flags = if ('-' in compact || '_' in compact) Base64.URL_SAFE else Base64.DEFAULT
        val decoded = try {
            String(Base64.decode(compact, flags), Charsets.UTF_8)
        } catch (ignored: IllegalArgumentException) {
            return trimmed
        }
        if (looksLikeLinks(decoded)) return decoded
        return trimmed
    }

    // entiny: json lists (array, or object with a "proxies" array) become tg://proxy lines so ProxySettings.fromUri stays the only parser
    private fun jsonToLinks(text: String): String? {
        val items = try {
            when (val root = JSONTokener(text).nextValue()) {
                is JSONArray -> root
                is JSONObject -> root.optJSONArray("proxies")
                else -> null
            }
        } catch (ignored: Throwable) {
            null
        } ?: return null
        val lines = ArrayList<String>(items.length())
        for (i in 0 until items.length()) {
            val item = items.opt(i)
            if (item is String) {
                if (looksLikeLinks(item)) lines.add(item)
                continue
            }
            if (item !is JSONObject) continue
            val server = jsonString(item, "server", "host", "address", "ip")
            val secret = jsonString(item, "secret")
            val port = item.optInt("port", 0)
            if (server.isEmpty() || port !in 1..65535) continue
            if (secret.isNotEmpty()) {
                lines.add("tg://proxy?server=" + Uri.encode(server) + "&port=" + port + "&secret=" + Uri.encode(secret))
                continue
            }
            // entiny: entries without a secret are socks5, http or https proxies, named by "type"
            val type = when (jsonString(item, "type", "protocol", "scheme").lowercase()) {
                "http" -> ProxySettings.Type.HTTP
                "https" -> ProxySettings.Type.HTTPS
                "socks", "socks5", "socks5h" -> ProxySettings.Type.SOCKS5
                else -> continue
            }
            val settings = ProxySettings.builder()
                .setType(type)
                .setAddress(server)
                .setPort(port)
                .setUser(credential(item, "user", "username"))
                .setPassword(credential(item, "pass", "password"))
                .build()
            lines.add(if (type == ProxySettings.Type.SOCKS5) settings.link else ProxyLinkParser.toLink(settings))
        }
        return if (lines.isEmpty()) null else lines.joinToString("\n")
    }

    private fun credential(item: JSONObject, key: String, alias: String): String =
        if (!item.isNull(key)) item.optString(key) else if (!item.isNull(alias)) item.optString(alias) else ""

    private fun jsonString(item: JSONObject, vararg keys: String): String {
        for (key in keys) {
            if (!item.isNull(key)) item.optString(key).trim().takeIf { it.isNotEmpty() }?.let { return it }
        }
        return ""
    }

    private fun looksLikeLinks(text: String) =
        text.contains("tg://proxy") || text.contains("/proxy?") ||
            text.contains("tg://socks") || text.contains("/socks?") ||
            ProxyLinkParser.containsLinks(text)

    fun onAutoSettingsChanged() {
        AndroidUtilities.cancelRunOnUIThread(autoTick)
        if (ProxySubscriptionConfig.ENABLED.value && ProxySubscriptionConfig.AUTO.value) {
            schedule(nextDelay())
        }
    }

    // entiny: a stale or never refreshed subscription is due now, so switching auto on does not wait a whole interval
    @Synchronized
    private fun nextDelay(): Long {
        val interval = intervalMs()
        val now = System.currentTimeMillis()
        var wait = interval
        for (sub in load()) {
            if (!sub.enabled) continue
            val left = if (sub.lastRefresh == 0L) 0L else sub.lastRefresh + interval - now
            wait = minOf(wait, left)
        }
        return if (wait <= 0L) STALE_DELAY else wait
    }

    private fun schedule(delay: Long) {
        if (!ProxySubscriptionConfig.ENABLED.value) return
        AndroidUtilities.cancelRunOnUIThread(autoTick)
        AndroidUtilities.runOnUIThread(autoTick, delay.coerceAtLeast(1000L))
    }

    private fun tick() {
        if (!ProxySubscriptionConfig.ENABLED.value) return
        if (ProxySubscriptionConfig.AUTO.value) {
            refresh(null, null)
            schedule(intervalMs())
        }
    }

    private fun intervalMs(): Long {
        val h = ProxySubscriptionConfig.INTERVAL_H.value.coerceAtLeast(1)
        return (h * 3600L * 1000L).coerceAtLeast(MIN_INTERVAL)
    }

    @Synchronized
    private fun load(): MutableList<ProxySubscription> {
        val existing = cache
        if (existing != null) return existing
        val list = mutableListOf<ProxySubscription>()
        val raw = ProxySubscriptionConfig.STORE.value
        if (raw.isNotEmpty()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) list.add(ProxySubscription.fromJson(arr.getJSONObject(i)))
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }
        cache = list
        return list
    }

    @Synchronized
    private fun persist() {
        val arr = JSONArray()
        cache?.forEach { arr.put(it.toJson()) }
        ProxySubscriptionConfig.STORE.value = arr.toString()
    }
}
