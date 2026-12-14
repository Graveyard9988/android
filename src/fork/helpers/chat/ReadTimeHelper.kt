package desu.inugram.helpers.chat

import android.util.SparseArray
import desu.inugram.InuHooks
import desu.inugram.InuConfig
import desu.inugram.helpers.InuDatabaseHelper
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesStorage

object ReadTimeHelper {
    private class Boundary(val maxId: Int, val readAt: Int)

    private val cache = SparseArray<HashMap<Long, MutableList<Boundary>>>()
    private val loadedDialogs = SparseArray<HashSet<Long>>()
    private val loadingDialogs = SparseArray<HashSet<Long>>()

    internal fun resetSlot(account: Int) {
        synchronized(cache) {
            cache.remove(account)
            loadedDialogs.remove(account)
            loadingDialogs.remove(account)
        }
    }

    @JvmStatic
    fun onReadOutbox(account: Int, userId: Long, maxId: Int, date: Int) {
        if (!InuConfig.SAVE_READ_TIME.value || userId <= 0L || date <= 0) return
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.isSlotReady(account)) return
        val storage = MessagesStorage.getInstance(account) ?: return
        ensureDialogLoaded(account, userId, generation)
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            val dialogs = cache.get(account) ?: HashMap<Long, MutableList<Boundary>>().also { cache.put(account, it) }
            val list = dialogs.getOrPut(userId) { ArrayList() }
            if (list.lastOrNull()?.let { it.maxId >= maxId } == true) return
            list.add(Boundary(maxId, date))
        }
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            InuDatabaseHelper.saveReadTime(db, userId, maxId, date)
        }
    }

    private fun eligible(msg: MessageObject) = InuConfig.SAVE_READ_TIME.value && msg.dialogId > 0L &&
        msg.isOutOwner() && msg.id > 0 && !msg.scheduled && InuHooks.isSlotReady(msg.currentAccount)

    fun isLoading(msg: MessageObject): Boolean = eligible(msg) && synchronized(cache) {
        loadingDialogs.get(msg.currentAccount)?.contains(msg.dialogId) == true
    }

    fun readAt(msg: MessageObject): Int? {
        if (!eligible(msg)) return null
        val dialogId = msg.dialogId
        val account = msg.currentAccount
        val generation = InuHooks.slotGeneration(account)
        ensureDialogLoaded(account, dialogId, generation)
        return synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return@synchronized null
            val list = cache.get(msg.currentAccount)?.get(dialogId) ?: return@synchronized null
            var lo = 0
            var hi = list.size - 1
            var found: Int? = null
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (list[mid].maxId >= msg.id) {
                    found = list[mid].readAt
                    hi = mid - 1
                } else {
                    lo = mid + 1
                }
            }
            found?.takeIf { it >= msg.messageOwner.date }
        }
    }

    private fun ensureDialogLoaded(account: Int, dialogId: Long, generation: Long) {
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            if (loadedDialogs.get(account)?.contains(dialogId) == true) return
            val loading = loadingDialogs.get(account) ?: HashSet<Long>().also { loadingDialogs.put(account, it) }
            if (!loading.add(dialogId)) return
        }
        val storage = MessagesStorage.getInstance(account)
        if (storage == null) {
            synchronized(cache) {
                if (InuHooks.isCurrentSlot(account, generation)) loadingDialogs.get(account)?.remove(dialogId)
            }
            return
        }
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val rows = storage.database?.let { InuDatabaseHelper.loadReadTimesForDialog(it, dialogId) } ?: emptyList()
            synchronized(cache) {
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                val dialogs = cache.get(account) ?: HashMap<Long, MutableList<Boundary>>().also { cache.put(account, it) }
                val list = dialogs.getOrPut(dialogId) { ArrayList() }
                val existing = list.mapTo(HashSet()) { it.maxId }
                for ((maxId, readAt) in rows) {
                    if (maxId !in existing) list.add(Boundary(maxId, readAt))
                }
                list.sortBy { it.maxId }
                (loadedDialogs.get(account) ?: HashSet<Long>().also { loadedDialogs.put(account, it) }).add(dialogId)
                loadingDialogs.get(account)?.remove(dialogId)
            }
        }
    }
}
