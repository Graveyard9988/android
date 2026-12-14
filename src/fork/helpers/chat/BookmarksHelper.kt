package desu.inugram.helpers.chat

import android.util.SparseArray
import desu.inugram.InuHooks
import desu.inugram.helpers.InuDatabaseHelper
import org.telegram.messenger.MessagesStorage

// entiny: inspired by NagramX bookmarks
object BookmarksHelper {
    const val MAX_PER_CHAT = 500

    enum class Result { ADDED, REMOVED, LIMIT, NOT_READY }

    private val cache = SparseArray<MutableMap<Long, LinkedHashSet<Int>>>()

    internal fun resetSlot(account: Int) {
        synchronized(cache) { cache.remove(account) }
    }

    internal fun isLoaded(account: Int): Boolean = synchronized(cache) { cache.get(account) != null }

    @JvmStatic
    fun load(account: Int) {
        val generation = InuHooks.slotGeneration(account)
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            val map = HashMap<Long, LinkedHashSet<Int>>()
            val rows = InuHooks.readSlotCache(account, "bookmarks") { InuDatabaseHelper.loadBookmarks(db) } ?: return@postRunnable
            for ((dialogId, msgId) in rows) {
                map.getOrPut(dialogId) { LinkedHashSet() }.add(msgId)
            }
            synchronized(cache) {
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                cache.put(account, map)
            }
        }
    }

    @JvmStatic
    fun isBookmarked(account: Int, dialogId: Long, msgId: Int): Boolean = synchronized(cache) {
        InuHooks.isSlotReady(account) && cache.get(account)?.get(dialogId)?.contains(msgId) == true
    }

    @JvmStatic
    fun ids(account: Int, dialogId: Long): IntArray = synchronized(cache) {
        if (!InuHooks.isSlotReady(account)) IntArray(0) else cache.get(account)?.get(dialogId)?.toIntArray() ?: IntArray(0)
    }

    @JvmStatic
    fun counts(account: Int): Map<Long, Int> = synchronized(cache) {
        if (!InuHooks.isSlotReady(account)) emptyMap() else cache.get(account)?.filterValues { it.isNotEmpty() }?.mapValues { it.value.size } ?: emptyMap()
    }

    @JvmStatic
    fun toggle(account: Int, dialogId: Long, msgIds: Collection<Int>): Result {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.isSlotReady(account)) return Result.NOT_READY
        val storage = MessagesStorage.getInstance(account) ?: return Result.REMOVED
        val ids = msgIds.filter { it != 0 }.distinct()
        if (ids.isEmpty()) return Result.REMOVED
        val adding: Boolean
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return Result.NOT_READY
            val map = cache.get(account) ?: HashMap<Long, LinkedHashSet<Int>>().also { cache.put(account, it) }
            val set = map.getOrPut(dialogId) { LinkedHashSet() }
            adding = !set.containsAll(ids)
            if (adding) {
                if (set.size + ids.count { it !in set } > MAX_PER_CHAT) return Result.LIMIT
                set.addAll(ids)
            } else {
                set.removeAll(ids.toSet())
            }
            storage.storageQueue.postRunnable {
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                val db = storage.database ?: return@postRunnable
                if (adding) InuDatabaseHelper.addBookmarks(db, dialogId, ids) else InuDatabaseHelper.removeBookmarks(db, dialogId, ids)
            }
        }
        return if (adding) Result.ADDED else Result.REMOVED
    }

    @JvmStatic
    fun remove(account: Int, dialogId: Long, msgId: Int) {
        removeExisting(account, dialogId, msgId)
    }

    internal fun removeForChat(account: Int, dialogId: Long): Boolean =
        removeExisting(account, dialogId, null)

    private fun removeExisting(account: Int, dialogId: Long, msgId: Int?): Boolean {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.requireSlotReady(account)) return false
        val storage = MessagesStorage.getInstance(account) ?: return true
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return false
            val set = cache.get(account)?.get(dialogId) ?: return true
            val ids = when {
                msgId == null -> set.filter { it != 0 }
                msgId != 0 && msgId in set -> listOf(msgId)
                else -> return true
            }
            if (ids.isEmpty()) return true
            for (id in ids) set.remove(id)
            storage.storageQueue.postRunnable {
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                val db = storage.database ?: return@postRunnable
                InuDatabaseHelper.removeBookmarks(db, dialogId, ids)
            }
        }
        return true
    }

    @JvmStatic
    fun clearAll(account: Int) {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.requireSlotReady(account)) return
        val storage = MessagesStorage.getInstance(account) ?: return
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            cache.get(account)?.clear()
            storage.storageQueue.postRunnable {
                if (InuHooks.isCurrentSlot(account, generation)) storage.database?.let { InuDatabaseHelper.clearBookmarks(it) }
            }
        }
    }
}
