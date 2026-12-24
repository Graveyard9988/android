package desu.inugram.helpers.chat

import android.util.SparseArray
import desu.inugram.InuHooks
import desu.inugram.InuConfig
import desu.inugram.helpers.InuDatabaseHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.Components.BulletinFactory
import org.telegram.messenger.MessagesStorage

object ReadTimeHelper {
    private class Boundary(val maxId: Int, val readAt: Int)

    private val cache = SparseArray<HashMap<Long, MutableList<Boundary>>>()
    private val loadedDialogs = SparseArray<HashSet<Long>>()
    private val loadingDialogs = SparseArray<HashSet<Long>>()

    internal fun resetSlot(account: Int) {
        ReadNotifications.reset(account)
        synchronized(cache) {
            cache.remove(account)
            loadedDialogs.remove(account)
            loadingDialogs.remove(account)
        }
    }

    private fun notifyRead(account: Int, userId: Long, maxId: Int, date: Int, generation: Long) {
        if (account != UserConfig.selectedAccount || ApplicationLoader.mainInterfacePaused) return
        if (userId == UserConfig.getInstance(account).clientUserId || maxId <= 0) return
        if (kotlin.math.abs(ConnectionsManager.getInstance(account).currentTime - date) >= 30) return
        val controller = MessagesController.getInstance(account)
        // entiny: the outbox hook runs just before Telegram advances this read boundary.
        val previous = controller.dialogs_read_outbox_max[userId]
            ?: MessagesStorage.getInstance(account).getDialogReadMax(true, userId)
        if (maxId <= previous) return
        AndroidUtilities.runOnUIThread {
            if (!InuHooks.isCurrentSlot(account, generation) || !InuConfig.NOTIFY_ON_READ.value) return@runOnUIThread
            if (account != UserConfig.selectedAccount || ApplicationLoader.mainInterfacePaused) return@runOnUIThread
            if (SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter || AndroidUtilities.needShowPasscode()) return@runOnUIThread
            if (controller.isDialogMuted(userId, 0) || controller.allDialogs.none { it.id == userId }) return@runOnUIThread
            val user = controller.getUser(userId) ?: return@runOnUIThread
            if (user.bot || UserObject.isDeleted(user)) return@runOnUIThread
            val text = LocaleController.formatString(R.string.InuReadReceiptAlert, UserObject.getUserName(user))
            BulletinFactory.global().createSimpleBulletin(R.raw.info, text).show()
        }
    }

    @JvmStatic
    fun onReadOutbox(account: Int, userId: Long, maxId: Int, date: Int) {
        if (userId <= 0L || date <= 0) return
        val useBulletin = InuConfig.NOTIFY_ON_READ.value && account == UserConfig.selectedAccount &&
            !ApplicationLoader.mainInterfacePaused && InuHooks.isSlotReady(account)
        if (!useBulletin) {
            ReadNotifications.onRead(account, userId, maxId, date)
        }
        if (!InuConfig.SAVE_READ_TIME.value && !InuConfig.NOTIFY_ON_READ.value) return
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.isSlotReady(account)) return
        if (useBulletin) notifyRead(account, userId, maxId, date, generation)
        if (!InuConfig.SAVE_READ_TIME.value) return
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
