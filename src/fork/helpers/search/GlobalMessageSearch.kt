package desu.inugram.helpers.search

import desu.inugram.InuConfig
import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLRPC

class GlobalMessageSearch private constructor(
    private val seed: String,
    private val criteria: AdvancedSearchQuery?,
    private val pattern: AdvancedSearchQuery?,
    private val regexRequested: Boolean,
) {
    companion object {
        @JvmStatic
        fun parse(text: String): GlobalMessageSearch? {
            if (!InuConfig.ADVANCED_GLOBAL_SEARCH.value) return null
            val input = text.trim()
            val sensitive = input.startsWith("case:")
            val raw = input.removePrefix("case:").trim()
            val split = regexStart(raw)
            val term = if (split < 0) raw else raw.substring(0, split).trimEnd()
            val criteria = AdvancedSearchQuery.parse(term, false, sensitive)
            val pattern = if (split < 0) null else AdvancedSearchQuery.parse(raw.substring(split + 6).trim(), true, sensitive)
            if (criteria == null && pattern == null && split < 0) return null
            return GlobalMessageSearch(criteria?.serverQuery ?: term, criteria, pattern, split >= 0)
        }

        private fun regexStart(text: String): Int {
            var quoted = false
            for (i in text.indices) {
                if (text[i] == '"' && (i == 0 || text[i - 1] != '\\')) quoted = !quoted
                if (!quoted && (i == 0 || text[i - 1].isWhitespace()) && text.startsWith("regex:", i)) return i
            }
            return -1
        }
    }

    fun valid(): Boolean {
        if (regexRequested && pattern?.regex == null) return false
        if (!regexRequested || seed.isNotEmpty()) return true
        val types = criteria?.types ?: return false
        return SearchFilterHelper.serverFilterForTypes(types) !is org.telegram.tlgen.TLGen_MessagesFilter_inputMessagesFilterEmpty
    }

    fun configure(req: org.telegram.tlgen.TLMethod_messages_searchGlobal) {
        req.q = seed
        val rules = criteria ?: return
        req.filter = SearchFilterHelper.serverFilterForTypes(rules.types)
        req.min_date = rules.afterSec?.takeIf { it > 0 }?.minus(1) ?: 0
        req.max_date = rules.beforeSec?.coerceAtLeast(0) ?: 0
    }

    fun matchesContent(obj: MessageObject): Boolean =
        SearchMessageMatcher.matches(obj, criteria?.types.orEmpty(), criteria) &&
            (pattern == null || SearchMessageMatcher.matches(obj, pattern.types, pattern))

    fun visible(account: Int, message: TLRPC.Message): Boolean {
        return (criteria == null || criteria.matchesSender(account, message) && criteria.matchesDate(message.date)) &&
            (pattern == null || pattern.matchesSender(account, message) && pattern.matchesDate(message.date))
    }
}
