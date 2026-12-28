package desu.inugram.helpers.search

import desu.inugram.InuConfig
import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLRPC

class GlobalMessageSearch private constructor(
    private val criteria: AdvancedSearchQuery?,
    private val pattern: AdvancedSearchQuery?,
) {
    companion object {
        @JvmStatic
        fun parse(text: String): GlobalMessageSearch? {
            if (!InuConfig.ADVANCED_GLOBAL_SEARCH.value) return null
            val sensitive = text.startsWith("case:")
            val raw = text.removePrefix("case:").trim()
            val split = raw.indexOf(" regex:")
            val term = if (split < 0) raw else raw.substring(0, split)
            val criteria = AdvancedSearchQuery.parse(term, false, sensitive)
            val pattern = if (split < 0) null else AdvancedSearchQuery.parse(raw.substring(split + 7), true, sensitive)
            if (criteria == null && pattern == null) return null
            return GlobalMessageSearch(criteria, pattern)
        }
    }

    fun configure(req: TLRPC.TL_messages_searchGlobal) {
        req.q = criteria?.serverQuery ?: req.q.removePrefix("case:").substringBefore(" regex:").trim()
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
