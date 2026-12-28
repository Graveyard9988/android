package desu.inugram.helpers.restrictions

import desu.inugram.InuConfig
import org.telegram.tgnet.TLRPC

object OpenUnavailableHelper {
    @JvmStatic
    fun bypass(reasons: List<TLRPC.RestrictionReason>): Boolean =
        InuConfig.OPEN_UNAVAILABLE_CHATS.value && reasons.none { it.reason == "sensitive" }

    fun reasonText(reasons: List<TLRPC.RestrictionReason>?): String {
        if (!InuConfig.OPEN_UNAVAILABLE_CHATS.value || reasons.isNullOrEmpty()) return ""
        return reasons.joinToString("\n") { "${it.reason}:${it.platform}\n${it.text.orEmpty()}".trim() }
    }
}
