package desu.inugram.helpers.dialogs

import android.util.SparseArray
import desu.inugram.InuHooks
import desu.inugram.InuConfig
import desu.inugram.helpers.InuDatabaseHelper
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter

// entiny: telegram server rejects folder chat limit overflow so extra chats are merged purely client-side
object FolderMembershipHelper {
    private val cache = SparseArray<MutableMap<Int, MutableSet<Long>>>()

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
            val loaded = InuHooks.readSlotCache(account, "local folder membership") { InuDatabaseHelper.loadLocalFolderChats(db) } ?: return@postRunnable
            synchronized(cache) {
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                cache.put(account, HashMap(loaded.mapValues { HashSet(it.value) }))
            }
        }
    }

    // entiny: local premium raises the client limit only, the server still counts folder chats as a regular account
    @JvmStatic
    fun serverLimit(account: Int): Int {
        val controller = MessagesController.getInstance(account)
        val premium = org.telegram.messenger.UserConfig.getInstance(account).isPremium && !(InuConfig.LOCAL_PREMIUM.value && InuConfig.UNLIMITED_FOLDER_CHATS.value)
        return if (premium) controller.config.dialogFiltersChatsLimitPremium.get() else controller.config.dialogFiltersChatsLimitDefault.get()
    }

    @JvmStatic
    fun isLocallyIncluded(account: Int, filterId: Int, dialogId: Long): Boolean {
        if (!InuConfig.UNLIMITED_FOLDER_CHATS.value || !InuHooks.isSlotReady(account)) return false
        synchronized(cache) {
            return cache.get(account)?.get(filterId)?.contains(dialogId) == true
        }
    }

    @JvmStatic
    fun getLocal(account: Int, filterId: Int): Set<Long> {
        if (!InuHooks.isSlotReady(account)) return emptySet()
        synchronized(cache) {
            return cache.get(account)?.get(filterId)?.toSet().orEmpty()
        }
    }

    @JvmStatic
    fun addLocal(account: Int, filterId: Int, dialogId: Long) {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.requireSlotReady(account)) return
        val storage = MessagesStorage.getInstance(account) ?: return
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            val accountMap = cache.get(account) ?: HashMap<Int, MutableSet<Long>>().also { cache.put(account, it) }
            accountMap.getOrPut(filterId) { HashSet() }.add(dialogId)
        }
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            InuDatabaseHelper.saveLocalFolderChat(db, filterId, dialogId)
        }
        refresh(account)
    }

    @JvmStatic
    fun removeLocal(account: Int, filterId: Int, dialogId: Long) {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.requireSlotReady(account)) return
        val storage = MessagesStorage.getInstance(account) ?: return
        var removed = false
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            removed = cache.get(account)?.get(filterId)?.remove(dialogId) == true
        }
        if (!removed) return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            InuDatabaseHelper.removeLocalFolderChat(db, filterId, dialogId)
        }
        refresh(account)
    }

    private fun refresh(account: Int) {
        val controller = MessagesController.getInstance(account) ?: return
        controller.sortDialogs(null)
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogFiltersUpdated)
    }
}
