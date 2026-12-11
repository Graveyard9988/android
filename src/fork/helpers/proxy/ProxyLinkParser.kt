package desu.inugram.helpers.proxy

import android.net.Uri
import org.telegram.utils.proxy.ProxySettings
import java.net.IDN

/**
 * Plain proxy links (socks5://, http://, https://) and PAC scripts, for the places that import lists
 * of proxies. Stock ProxySettings.fromUri stays the parser for t.me and tg:// links and is not
 * touched: it also receives every deep link, so it must never treat an ordinary web url as a proxy.
 */
object ProxyLinkParser {
    private const val MAX_PAC_ENTRIES = 200
    private val TELEGRAM_HOSTS = setOf("t.me", "telegram.me", "telegram.dog")

    // the keywords of a PAC return value: "PROXY host:port; SOCKS5 host:port; DIRECT"
    private val PAC_ENTRY = Regex("""\b(PROXY|HTTPS|HTTP|SOCKS5|SOCKS)\s+(\[[0-9a-fA-F:]+]|[A-Za-z0-9._\-]+):(\d{1,5})\b""")
    private val PAC_LINE_COMMENT = Regex("""(?m)^\s*//.*$""")
    private val PAC_BLOCK_COMMENT = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)

    /** socks5://, socks5h://, socks://, http:// or https:// with an explicit port; null for anything else. */
    @JvmStatic
    fun parse(line: String): ProxySettings? {
        val token = line.trim().split(Regex("\\s+"), 2).firstOrNull().orEmpty()
        if (token.isEmpty()) return null
        return try {
            val uri = Uri.parse(token)
            val type = when (uri.scheme?.lowercase()) {
                "socks5", "socks5h", "socks" -> ProxySettings.Type.SOCKS5
                "http" -> ProxySettings.Type.HTTP
                "https" -> ProxySettings.Type.HTTPS
                else -> return null
            }
            val host = uri.host?.removePrefix("[")?.removeSuffix("]")?.lowercase().orEmpty()
            if (host.isEmpty() || host in TELEGRAM_HOSTS) return null
            val port = uri.port
            if (port !in 1..65535) return null
            // a path or query means a web page, not a proxy
            if (!uri.path.isNullOrEmpty() && uri.path != "/") return null
            if (uri.encodedQuery != null) return null

            val userInfo = uri.encodedUserInfo.orEmpty()
            val user = Uri.decode(userInfo.substringBefore(':'))
            val password = if (userInfo.contains(':')) Uri.decode(userInfo.substringAfter(':')) else ""

            val settings = ProxySettings.builder()
                .setType(type)
                .setAddress(asciiHost(host))
                .setPort(port)
                .setUser(user)
                .setPassword(password)
                .build()
            if (settings.isValid) settings else null
        } catch (_: Throwable) {
            null
        }
    }

    /** Link of an HTTP or HTTPS proxy, the inverse of [parse]. */
    @JvmStatic
    fun toLink(settings: ProxySettings): String {
        val scheme = if (settings.type == ProxySettings.Type.HTTPS) "https" else "http"
        val host = if (settings.address.contains(':')) "[" + settings.address + "]" else settings.address
        val credentials = when {
            settings.user.isEmpty() && settings.password.isEmpty() -> ""
            settings.password.isEmpty() -> Uri.encode(settings.user) + "@"
            else -> Uri.encode(settings.user) + ":" + Uri.encode(settings.password) + "@"
        }
        return "$scheme://$credentials$host:${settings.port}"
    }

    /**
     * Servers named in a PAC script. The rules of the script are not evaluated, because that needs a
     * JavaScript engine and the answer depends on the url being opened: every proxy it can return is listed.
     */
    @JvmStatic
    fun fromPac(text: String): List<ProxySettings> {
        if (!text.contains("FindProxyForURL")) return emptyList()
        val code = text.replace(PAC_BLOCK_COMMENT, " ").replace(PAC_LINE_COMMENT, "")
        val found = linkedSetOf<ProxySettings>()
        for (match in PAC_ENTRY.findAll(code)) {
            if (found.size >= MAX_PAC_ENTRIES) break
            val type = when (match.groupValues[1]) {
                "HTTPS" -> ProxySettings.Type.HTTPS
                "SOCKS", "SOCKS5" -> ProxySettings.Type.SOCKS5
                else -> ProxySettings.Type.HTTP
            }
            val port = match.groupValues[3].toIntOrNull() ?: continue
            if (port !in 1..65535) continue
            val settings = ProxySettings.builder()
                .setType(type)
                .setAddress(asciiHost(match.groupValues[2].removePrefix("[").removeSuffix("]")))
                .setPort(port)
                .build()
            if (settings.isValid) found.add(settings)
        }
        return found.toList()
    }

    /** Every proxy in a pasted text: a PAC script, or links one per line (t.me, tg:// and plain ones). */
    @JvmStatic
    fun parseAll(text: String): List<ProxySettings> {
        val pac = fromPac(text)
        if (pac.isNotEmpty()) return pac
        val found = linkedSetOf<ProxySettings>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val settings = ProxySettings.fromUri(Uri.parse(line)) ?: parse(line) ?: continue
            if (settings.isValid) found.add(settings)
        }
        return found.toList()
    }

    /** True when some line of the text is a plain proxy link or the text is a PAC script. */
    @JvmStatic
    fun containsLinks(text: String): Boolean {
        if (text.contains("FindProxyForURL")) return fromPac(text).isNotEmpty()
        for (raw in text.lineSequence()) {
            if (parse(raw) != null) return true
        }
        return false
    }

    private fun asciiHost(host: String): String = try {
        if (host.all { it.code < 128 }) host else IDN.toASCII(host, IDN.ALLOW_UNASSIGNED)
    } catch (_: Throwable) {
        host
    }
}
