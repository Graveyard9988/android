package desu.inugram.helpers.security

import java.net.IDN
import java.net.URI
import java.util.Locale

internal object LinkMismatch {
    private val controls = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")

    fun host(raw: String): String? {
        val value = raw.trim().replace(controls, "")
        val uri = runCatching {
            URI(when {
                value.startsWith("//") -> "https:$value"
                value.contains("://") -> value
                else -> "https://$value"
            })
        }.getOrNull() ?: return null
        if (uri.scheme?.lowercase(Locale.ROOT) !in listOf("http", "https")) return null
        val authority = uri.rawAuthority?.substringAfterLast('@') ?: return null
        if (authority.startsWith("[")) return uri.host?.lowercase(Locale.ROOT)
        val name = authority.substringBefore(':').trimEnd('.')
        return runCatching { IDN.toASCII(name, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT) }
            .getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun suspicious(label: String, target: String): Boolean {
        val shown = label.trim()
        if (shown == target && !controls.containsMatchIn(target) && !target.contains('@')) return false
        val actual = host(target)
        if (controls.containsMatchIn(target)) return true
        if (target.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').contains('@') &&
            target.startsWith("http", true)) return true
        if (shown.startsWith("@") || shown.startsWith("#")) return false
        val expected = host(shown) ?: return false
        if ('.' !in expected && !shown.contains("://")) return false
        if (controls.containsMatchIn(shown) || actual == null) return true
        if (expected.removePrefix("www.") != actual.removePrefix("www.")) return true
        if (shown.startsWith("https://", true) && target.startsWith("http://", true)) return true
        if (actual.removePrefix("www.") in setOf("t.me", "telegram.me")) {
            fun path(s: String) = s.substringAfter("://", s).trimStart('/').substringAfter('/', "")
                .substringBefore('?').substringBefore('#').trimEnd('/')
            return path(shown) != path(target)
        }
        return false
    }
}
