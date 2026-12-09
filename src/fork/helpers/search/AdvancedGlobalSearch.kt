package desu.inugram.helpers.search

import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLRPC

class AdvancedGlobalSearch private constructor(
    private val account: Int,
    private val parsed: AdvancedSearchQuery,
    @JvmField val serverQuery: String,
    private val filter: TLRPC.MessagesFilter,
) {
    fun apply(req: TLRPC.TL_messages_searchGlobal) {
        req.q = serverQuery
        req.filter = filter
        req.min_date = parsed.after
        req.max_date = if (parsed.before != 0) parsed.before - 1 else 0
        req.limit = PAGE_SIZE
    }

    fun accepts(message: TLRPC.Message, obj: MessageObject): Boolean =
        parsed.matches(AdvancedSearchSupport.candidate(account, message, obj))

    companion object {
        const val PAGE_SIZE = 100
        const val MAX_EMPTY_PAGES = 25

        @JvmStatic
        fun plan(account: Int, query: String?): AdvancedGlobalSearch? {
            val parsed = AdvancedSearchSupport.parse(query) ?: return null
            if (parsed.regexInvalid) return null
            val text = parsed.regexLiteral ?: parsed.serverQuery
            if (text.isBlank()) return null
            val filter = AdvancedSearchSupport.serverFilter(parsed.types) ?: TLRPC.TL_inputMessagesFilterEmpty()
            return AdvancedGlobalSearch(account, parsed, text, filter)
        }
    }
}
