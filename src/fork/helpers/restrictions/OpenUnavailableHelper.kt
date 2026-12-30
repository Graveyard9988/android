package desu.inugram.helpers.restrictions

import desu.inugram.InuConfig
import org.telegram.tlgen.*

object OpenUnavailableHelper {
    @JvmStatic
    fun bypass(reasons: List<TLGen_RestrictionReason>): Boolean =
        InuConfig.OPEN_UNAVAILABLE_CHATS.value && reasons.none { it.reason == "sensitive" }

    fun reasonText(reasons: List<TLGen_RestrictionReason>?): String {
        if (!InuConfig.OPEN_UNAVAILABLE_CHATS.value || reasons.isNullOrEmpty()) return ""
        return reasons.joinToString("\n") { "${it.reason}:${it.platform}\n${it.text.orEmpty()}".trim() }
    }
}
