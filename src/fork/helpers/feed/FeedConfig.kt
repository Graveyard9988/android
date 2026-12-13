package desu.inugram.helpers.feed

import androidx.core.content.edit
import desu.inugram.InuConfig
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig

class FeedConfig private constructor(private val account: Int) {

    val categories = FeedCategories(account)

    @Volatile
    private var excludedCache: Set<Long>? = null

    private fun excludedKey() = "feed_excluded_channels:$account"

    val includeArchived: Boolean
        get() = InuConfig.FEED_INCLUDE_ARCHIVED.value

    val generation: Int
        get() = FeedChannelSet.generation(account)

    val excludedSnapshot: Set<Long>
        get() {
            excludedCache?.let { return it }
            synchronized(this) {
                excludedCache?.let { return it }
                val stored = InuConfig.prefs.getStringSet(excludedKey(), null)
                val set = stored?.mapNotNullTo(HashSet(), String::toLongOrNull) ?: emptySet()
                excludedCache = set
                return set
            }
        }

    fun isExcluded(dialogId: Long): Boolean = excludedSnapshot.contains(dialogId)

    @Volatile
    var folderFilterId: Int = 0
        private set

    fun setFolder(filterId: Int) {
        categories.select("")
        if (folderFilterId == filterId) return
        folderFilterId = filterId
        FeedChannelSet.invalidate(account)
    }

    fun selectCategory(id: String) {
        categories.select(id)
        folderFilterId = 0
    }

    val selectionKey: String
        get() = categories.selected?.let { "category_${it.id}" } ?: "folder_$folderFilterId"

    fun isHidden(account: Int, dialogId: Long): Boolean =
        categories.selected?.let { dialogId !in it.channels } ?: (isExcluded(dialogId) || !inFolder(account, dialogId))

    private fun inFolder(account: Int, dialogId: Long): Boolean {
        val filterId = folderFilterId
        if (filterId == 0) return true
        val filter = MessagesController.getInstance(account).dialogFilters?.firstOrNull { it.id == filterId } ?: return true
        if (filter.isDefault) return true
        return filter.includesDialog(AccountInstance.getInstance(account), dialogId)
    }

    class Snapshot(
        val generation: Int,
        val includeArchived: Boolean,
        private val excluded: Set<Long>,
        private val folderDialogs: Set<Long>?,
    ) {
        fun isHidden(dialogId: Long): Boolean = dialogId in excluded || folderDialogs?.contains(dialogId) == false
    }

    fun snapshot(account: Int, includeAllArchived: Boolean = false): Snapshot {
        val category = categories.selected
        if (category != null) {
            return Snapshot(generation, true, emptySet(), category.channels)
        }
        val controller = MessagesController.getInstance(account)
        val filter = controller.dialogFilters?.firstOrNull { it.id == folderFilterId && !it.isDefault }
        val folderDialogs = filter?.let {
            val included = HashSet<Long>()
            val dialogs = controller.dialogs_dict
            for (index in 0 until dialogs.size()) {
                val dialogId = dialogs.keyAt(index)
                if (it.includesDialog(AccountInstance.getInstance(account), dialogId)) included.add(dialogId)
            }
            included
        }
        return Snapshot(generation, includeAllArchived || includeArchived, excludedSnapshot, folderDialogs)
    }

    fun setExcluded(dialogId: Long, excluded: Boolean) {
        val updated = HashSet(excludedSnapshot)
        val changed = if (excluded) updated.add(dialogId) else updated.remove(dialogId)
        if (changed) apply(updated)
    }

    fun removeExcluded(ids: Set<Long>) {
        val updated = HashSet(excludedSnapshot)
        var changed = false
        for (id in ids) changed = changed or updated.remove(id)
        if (changed) apply(updated)
    }

    fun excludeAll(ids: Collection<Long>) {
        val updated = HashSet(excludedSnapshot)
        var changed = false
        for (id in ids) changed = changed or updated.add(id)
        if (changed) apply(updated)
    }

    fun clearExcluded() {
        if (excludedSnapshot.isNotEmpty()) apply(emptySet())
    }

    private fun apply(updated: Set<Long>) {
        synchronized(this) {
            excludedCache = HashSet(updated)
        }
        InuConfig.prefs.edit { putStringSet(excludedKey(), updated.map(Long::toString).toHashSet()) }
        FeedChannelSet.invalidate(account)
    }

    fun resetSlot() {
        synchronized(this) {
            excludedCache = null
        }
        folderFilterId = 0
        categories.resetCache()
        FeedChannelSet.invalidate(account)
    }

    companion object {
        private val instances = Array(UserConfig.MAX_ACCOUNT_COUNT) { FeedConfig(it) }

        @JvmStatic
        fun getInstance(account: Int): FeedConfig = instances[account]

        internal fun resetSlot(account: Int) {
            if (account in instances.indices) instances[account].resetSlot()
        }
    }
}
