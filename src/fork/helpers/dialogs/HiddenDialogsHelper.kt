package desu.inugram.helpers.dialogs

import android.util.SparseArray
import android.util.SparseLongArray
import desu.inugram.InuHooks
import desu.inugram.helpers.InuDatabaseHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.tgnet.TLRPC

// entiny: dialogs the server refuses to delete (deleted accounts) stay hidden locally so they do not return on restart
object HiddenDialogsHelper {
    private val cache = SparseArray<MutableSet<Long>>()

    private val loadedGenerations = SparseLongArray()

    internal fun resetSlot(account: Int) {
        synchronized(cache) {
            cache.remove(account)
            loadedGenerations.delete(account)
        }
    }

    private fun isLoaded(account: Int, generation: Long): Boolean =
        loadedGenerations.get(account, -1L) == generation

    internal fun isLoaded(account: Int): Boolean = synchronized(cache) {
        isLoaded(account, InuHooks.slotGeneration(account))
    }

    @JvmStatic
    fun load(account: Int) {
        val generation = InuHooks.slotGeneration(account)
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            synchronized(cache) {
                if (!InuHooks.isCurrentSlot(account, generation) || isLoaded(account, generation)) return@postRunnable
            }
            val db = storage.database ?: return@postRunnable
            val loaded = InuHooks.readSlotCache(account, "hidden chats") { InuDatabaseHelper.loadHiddenDialogs(db) } ?: return@postRunnable
            synchronized(cache) {
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                cache.put(account, HashSet(loaded))
                loadedGenerations.put(account, generation)
            }
            if (loaded.isNotEmpty()) AndroidUtilities.runOnUIThread {
                if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                MessagesController.getInstance(account)?.sortDialogs(null)
            }
        }
    }

    @JvmStatic
    fun hide(account: Int, dialogId: Long) {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.requireSlotReady(account)) return
        val storage = MessagesStorage.getInstance(account) ?: return
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            val set = cache.get(account) ?: HashSet<Long>().also { cache.put(account, it) }
            if (!set.add(dialogId)) return
        }
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            storage.database?.let { InuDatabaseHelper.saveHiddenDialog(it, dialogId) }
        }
        AndroidUtilities.runOnUIThread {
            if (InuHooks.isCurrentSlot(account, generation)) MessagesController.getInstance(account)?.sortDialogs(null)
        }
    }

    @JvmStatic
    fun unhide(account: Int, dialogId: Long) {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.isSlotReady(account)) return
        val storage = MessagesStorage.getInstance(account) ?: return
        var removed = false
        var loaded = true
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            val set = cache.get(account)
            if (set == null) loaded = false else removed = set.remove(dialogId)
        }
        if (loaded && !removed) return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            storage.database?.let { InuDatabaseHelper.removeHiddenDialog(it, dialogId) }
        }
        if (removed) AndroidUtilities.runOnUIThread {
            if (InuHooks.isCurrentSlot(account, generation)) MessagesController.getInstance(account)?.sortDialogs(null)
        }
    }

    @JvmStatic
    fun filter(controller: MessagesController, account: Int) {
        val hidden = synchronized(cache) {
            if (!isLoaded(account, InuHooks.slotGeneration(account))) return
            cache.get(account)?.takeIf { it.isNotEmpty() }?.toSet()
        } ?: return
        val pred = { d: TLRPC.Dialog -> hidden.contains(d.id) }
        controller.allDialogs.removeAll(pred)
        for (i in 0 until controller.dialogsByFolder.size()) {
            controller.dialogsByFolder.valueAt(i)?.removeAll(pred)
        }
        for (filter in controller.selectedDialogFilter) {
            filter?.dialogs?.removeAll(pred)
        }
    }
}
