package desu.inugram.helpers.dialogs

import android.util.SparseArray
import android.util.SparseLongArray
import desu.inugram.InuHooks
import desu.inugram.InuConfig
import desu.inugram.helpers.InuDatabaseHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.AlertsCreator
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.tgnet.TLRPC

// entiny: telegram server rejects pins beyond limit so extra pins are stored in inu_local_pins and merged client-side
object PinHelper {
    private val cache = SparseArray<MutableMap<Int, LinkedHashMap<Long, Int>>>()

    private fun scopeFor(folderId: Int, filter: MessagesController.DialogFilter?): Int =
        filter?.id ?: folderId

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
            val loadedMap = InuHooks.readSlotCache(account, "local pins") { InuDatabaseHelper.loadLocalPins(db) } ?: return@postRunnable
            synchronized(cache) {
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                cache.put(account, HashMap(loadedMap))
                loadedGenerations.put(account, generation)
            }
            // entiny: pins are read off the storage queue, so the list sorted at startup has none of them yet
            if (loadedMap.isNotEmpty()) AndroidUtilities.runOnUIThread {
                if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                loadMissingPinned(account, storage, loadedMap)
                refresh(account)
            }
        }
    }

    // entiny: local pins aren't pinned in the stock dialogs table, so old pinned chats fall outside the paged startup load
    private fun loadMissingPinned(account: Int, storage: MessagesStorage, pins: Map<Int, LinkedHashMap<Long, Int>>) {
        if (!InuConfig.UNLIMITED_PINNED_CHATS.value) return
        val controller = MessagesController.getInstance(account) ?: return
        val ids = pins.values.flatMap { it.keys }.toSet()
        for (id in ids) {
            if (controller.dialogs_dict.indexOfKey(id) < 0) storage.inu_loadDialogFromCache(id)
        }
    }

    private fun scopeMap(account: Int, scope: Int): LinkedHashMap<Long, Int>? {
        synchronized(cache) {
            return if (isLoaded(account, InuHooks.slotGeneration(account))) cache.get(account)?.get(scope) else null
        }
    }

    // entiny: local premium raises the client limit only, the server still counts pins as a regular account
    @JvmStatic
    fun serverLimit(account: Int, limit: Int, inFilter: Boolean, inFolder: Boolean, bulk: Boolean): Int {
        if (!InuConfig.LOCAL_PREMIUM.value || !InuConfig.UNLIMITED_PINNED_CHATS.value) return limit
        val controller = MessagesController.getInstance(account)
        return when {
            inFilter -> controller.config.dialogFiltersChatsLimitDefault.get()
            inFolder -> controller.maxFolderPinnedDialogsCountDefault
            bulk -> controller.config.dialogFiltersPinnedLimitDefault.get()
            else -> controller.config.maxPinnedDialogsCountDefault.get()
        }
    }

    @JvmStatic
    fun showLimitHint(fragment: BaseFragment): Boolean {
        AlertsCreator.showSimpleConfirmAlert(
            fragment,
            LocaleController.getString(R.string.InuPinLimitTitle),
            LocaleController.getString(R.string.InuPinLimitText),
            LocaleController.getString(R.string.InuPinLimitEnable),
            false,
        ) { InuConfig.UNLIMITED_PINNED_CHATS.value = true }
        return true
    }

    @JvmStatic
    fun isLocallyPinned(account: Int, folderId: Int, filter: MessagesController.DialogFilter?, dialogId: Long): Boolean {
        if (!InuConfig.UNLIMITED_PINNED_CHATS.value) return false
        return scopeMap(account, scopeFor(folderId, filter))?.containsKey(dialogId) == true
    }

    @JvmStatic
    fun addLocalPin(account: Int, folderId: Int, filter: MessagesController.DialogFilter?, dialogId: Long) {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.requireSlotReady(account)) return
        val scope = scopeFor(folderId, filter)
        val storage = MessagesStorage.getInstance(account) ?: return
        var nextOrder = 0
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            val accountMap = cache.get(account) ?: HashMap<Int, LinkedHashMap<Long, Int>>().also { cache.put(account, it) }
            val scopeMap = accountMap.getOrPut(scope) { LinkedHashMap() }
            if (scopeMap.containsKey(dialogId)) return
            nextOrder = (scopeMap.values.maxOrNull() ?: 0) + 1
            scopeMap[dialogId] = nextOrder
        }
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            InuDatabaseHelper.saveLocalPin(db, scope, dialogId, nextOrder)
        }
        refresh(account)
    }

    @JvmStatic
    fun removeLocalPin(account: Int, folderId: Int, filter: MessagesController.DialogFilter?, dialogId: Long) {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.requireSlotReady(account)) return
        val scope = scopeFor(folderId, filter)
        val storage = MessagesStorage.getInstance(account) ?: return
        var removed = false
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            removed = cache.get(account)?.get(scope)?.remove(dialogId) != null
        }
        if (!removed) return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            InuDatabaseHelper.removeLocalPin(db, scope, dialogId)
        }
        refresh(account)
    }

    // entiny: a local pin has no server pinnedNum, so dragging it across a server pin would zero that pin's number
    @JvmStatic
    fun canMove(account: Int, folderId: Int, filter: MessagesController.DialogFilter?, fromId: Long, toId: Long): Boolean {
        if (!InuConfig.UNLIMITED_PINNED_CHATS.value) return true
        val pins = scopeMap(account, scopeFor(folderId, filter)) ?: return true
        return pins.containsKey(fromId) == pins.containsKey(toId)
    }

    @JvmStatic
    fun swapLocalPins(account: Int, folderId: Int, filter: MessagesController.DialogFilter?, fromId: Long, toId: Long): Boolean {
        val generation = InuHooks.slotGeneration(account)
        if (!InuConfig.UNLIMITED_PINNED_CHATS.value) return false
        if (!InuHooks.requireSlotReady(account)) return true
        val scope = scopeFor(folderId, filter)
        val fromOrder: Int
        val toOrder: Int
        synchronized(cache) {
            if (!InuHooks.isCurrentSlot(account, generation)) return true
            val pins = cache.get(account)?.get(scope) ?: return false
            fromOrder = pins[fromId] ?: return false
            toOrder = pins[toId] ?: return false
            pins[fromId] = toOrder
            pins[toId] = fromOrder
        }
        val storage = MessagesStorage.getInstance(account) ?: return true
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            InuDatabaseHelper.saveLocalPin(db, scope, fromId, toOrder)
            InuDatabaseHelper.saveLocalPin(db, scope, toId, fromOrder)
        }
        return true
    }

    private fun refresh(account: Int) {
        val controller = MessagesController.getInstance(account) ?: return
        controller.sortDialogs(null)
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogsNeedReload)
    }

    @JvmStatic
    fun reorderLocalPins(controller: MessagesController, account: Int) {
        HiddenDialogsHelper.filter(controller, account)
        val unlimited = InuConfig.UNLIMITED_PINNED_CHATS.value
        val unreadPinned = InuConfig.UNREAD_CHATS_FIRST.value && InuConfig.UNREAD_CHATS_FIRST_PINNED.value
        if (!unlimited && !unreadPinned) return
        for (i in 0 until controller.dialogsByFolder.size()) {
            val folderId = controller.dialogsByFolder.keyAt(i)
            val list = controller.dialogsByFolder.valueAt(i) ?: continue
            val pins = if (unlimited) scopeMap(account, folderId) else null
            if (pins != null) reorder(pins, list) { it.pinned }
            unreadFirstInPinned(controller, list) { it.pinned || pins?.containsKey(it.id) == true }
        }
        for (filter in controller.selectedDialogFilter) {
            if (filter == null) continue
            val pins = if (unlimited) scopeMap(account, filter.id) else null
            if (pins != null) reorder(pins, filter.dialogs) { d -> filter.pinnedDialogs.indexOfKey(d.id) >= 0 }
            unreadFirstInPinned(controller, filter.dialogs) { d -> filter.pinnedDialogs.indexOfKey(d.id) >= 0 || pins?.containsKey(d.id) == true }
        }
    }

    private fun unreadFirstInPinned(controller: MessagesController, list: ArrayList<TLRPC.Dialog>, isPinned: (TLRPC.Dialog) -> Boolean) {
        if (!InuConfig.UNREAD_CHATS_FIRST.value || !InuConfig.UNREAD_CHATS_FIRST_PINNED.value) return
        var start = 0
        while (start < list.size && list[start] is TLRPC.TL_dialogFolder) start++
        var end = start
        while (end < list.size && isPinned(list[end])) end++
        if (end - start < 2) return
        val sorted = list.subList(start, end).sortedBy { if (UnreadFirstHelper.isUnread(controller, it)) 0 else 1 }
        for (i in sorted.indices) list[start + i] = sorted[i]
    }

    private fun reorder(pins: LinkedHashMap<Long, Int>?, list: ArrayList<TLRPC.Dialog>, isReallyPinned: (TLRPC.Dialog) -> Boolean) {
        if (pins.isNullOrEmpty()) return
        val matched = HashMap<Long, TLRPC.Dialog>()
        val it = list.iterator()
        while (it.hasNext()) {
            val d = it.next()
            if (!isReallyPinned(d) && pins.containsKey(d.id)) {
                matched[d.id] = d
                it.remove()
            }
        }
        if (matched.isEmpty()) return
        val ordered = pins.entries.sortedByDescending { it.value }.mapNotNull { matched[it.key] }
        var insertAt = list.indexOfLast(isReallyPinned) + 1
        if (insertAt == 0) while (insertAt < list.size && list[insertAt] is TLRPC.TL_dialogFolder) insertAt++
        list.addAll(insertAt, ordered)
    }
}
