package desu.inugram.helpers.proxy

import kotlin.io.encoding.Base64

internal object MtSecret {
    private val hex = Regex("[0-9a-fA-F]+")
    private val label = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")
    private val decoder = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

    fun type(raw: String): String? {
        if (raw.length !in 22..540) return null
        val bytes = if (hex.matches(raw)) {
            if (raw.length % 2 != 0) return null
            ByteArray(raw.length / 2) { raw.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        } else {
            try {
                decoder.decode(raw)
            } catch (_: IllegalArgumentException) {
                return null
            }
        }
        if (bytes.size == 16) return "MTProto"
        if (bytes.size == 17 && bytes[0] == 0xdd.toByte()) return "MTProto DD"
        if (bytes.size !in 18..270 || bytes[0] != 0xee.toByte()) return null
        val domain = String(bytes, 17, bytes.size - 17, Charsets.US_ASCII)
        if (!domain.split('.').all(label::matches)) return null
        return "MTProto FakeTLS"
    }
}
