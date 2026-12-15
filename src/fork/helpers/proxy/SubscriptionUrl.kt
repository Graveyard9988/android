package desu.inugram.helpers.proxy

import java.net.URI
import kotlin.io.encoding.Base64

internal class SubscriptionUrl private constructor(private val uri: URI) {
    private val origin = uri.scheme.lowercase() + "://" + uri.rawAuthority.substringAfterLast('@')
    val endpoint = origin + uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: "")
    val identity = uri.scheme.lowercase() + "://" + (uri.rawUserInfo?.let { "$it@" } ?: "") +
        uri.host.lowercase() + (if (uri.port >= 0) ":${uri.port}" else "") +
        uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: "")

    fun headers(agent: String): Map<String, String> {
        val result = mutableMapOf("User-Agent" to agent)
        uri.userInfo?.let {
            val pair = if (':' in it) it else "$it:"
            result["Authorization"] = "Basic " + Base64.encode(pair.toByteArray())
        }
        return result
    }

    companion object {
        fun parse(input: String): SubscriptionUrl? = runCatching {
            val uri = URI(input.trim().substringBefore('#'))
            require(uri.scheme?.lowercase() in listOf("http", "https"))
            require(!uri.host.isNullOrEmpty() && !uri.rawAuthority.endsWith(':'))
            require(uri.port == -1 || uri.port in 1..65535)
            require(uri.rawUserInfo?.isNotEmpty() != false)
            SubscriptionUrl(uri)
        }.getOrNull()

        fun label(input: String, id: String): String {
            val origin = parse(input)?.origin ?: "…"
            return "$origin · ${id.take(6)}"
        }
    }
}
