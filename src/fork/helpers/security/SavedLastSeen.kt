package desu.inugram.helpers.security

import org.telegram.tlgen.*
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.InuDatabaseHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC

object SavedLastSeen {
    private class Slot(val account: Int, val owner: Long, val generation: Long) {
        val prefix = "lastseen:$owner:"
        val times = HashMap<Long, Int>()

        fun current() = InuHooks.isCurrentSlot(account, generation) &&
            UserConfig.getInstance(account).clientUserId == owner
    }

    private val slots = arrayOfNulls<Slot>(UserConfig.MAX_ACCOUNT_COUNT)

    fun resetSlot(account: Int) {
        synchronized(slots) { slots[account] = null }
    }

    fun load(account: Int) {
        if (InuConfig.SAVE_LAST_SEEN.value) slot(account)
    }

    private fun slot(account: Int): Slot? {
        val generation = InuHooks.slotGeneration(account)
        val owner = UserConfig.getInstance(account).clientUserId
        if (owner <= 0) return null
        synchronized(slots) {
            slots[account]?.takeIf { it.generation == generation && it.owner == owner }?.let { return it }
        }
        val storage = MessagesStorage.getInstance(account) ?: return null
        synchronized(slots) {
            val state = Slot(account, owner, generation)
            if (!state.current()) return null
            slots[account]?.takeIf { it.current() }?.let { return it }
            slots[account] = state
            storage.storageQueue.postRunnable {
                if (!state.current()) return@postRunnable
                val db = storage.database
                val rows = db?.let {
                    InuHooks.readSlotCache(account, "saved last seen") { InuDatabaseHelper.readKvByPrefix(it, state.prefix) }
                }
                if (rows == null) {
                    synchronized(slots) { if (slots[account] === state) slots[account] = null }
                    return@postRunnable
                }
                val now = ConnectionsManager.getInstance(account).currentTime
                synchronized(state) {
                    for ((key, value) in rows) {
                        val id = key.removePrefix(state.prefix).toLongOrNull() ?: continue
                        val time = value.toIntOrNull() ?: continue
                        if (time in 1..now && time > (state.times[id] ?: 0)) state.times[id] = time
                    }
                }
                if (rows.isNotEmpty()) AndroidUtilities.runOnUIThread {
                    if (state.current() && InuConfig.SAVE_LAST_SEEN.value) {
                        NotificationCenter.getInstance(account).postNotificationName(
                            NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_STATUS
                        )
                    }
                }
            }
            return state
        }
    }

    fun record(account: Int, id: Long, status: TLGen_UserStatus?) {
        if (!InuConfig.SAVE_LAST_SEEN.value || status !is TLGen_UserStatus_userStatusOffline || id <= 0) return
        val time = status.expires
        if (time !in 1..ConnectionsManager.getInstance(account).currentTime) return
        val state = slot(account) ?: return
        if (id == state.owner) return
        val storage = MessagesStorage.getInstance(account) ?: return
        synchronized(state) {
            if (time <= (state.times[id] ?: 0)) return
            state.times[id] = time
        }
        storage.storageQueue.postRunnable {
            if (!state.current() || synchronized(state) { state.times[id] != time }) return@postRunnable
            val db = storage.database ?: return@postRunnable
            try {
                val key = state.prefix + id
                val previous = InuDatabaseHelper.readKv(db, key)?.toIntOrNull() ?: 0
                if (previous < time) InuDatabaseHelper.writeKv(db, key, time.toString())
            } catch (error: Exception) {
                FileLog.e(error)
            }
        }
    }

    @JvmStatic
    fun format(account: Int, user: TLGen_User): String? {
        if (!InuConfig.SAVE_LAST_SEEN.value || user.self || user.bot || user.deleted) return null
        when (val status = user.status) {
            is TLGen_UserStatus_userStatusOffline -> {
                record(account, user.id, status)
                return null
            }
            is TLGen_UserStatus_userStatusRecently, is TLGen_UserStatus_userStatusLastWeek, is TLGen_UserStatus_userStatusLastMonth -> Unit
            else -> return null
        }
        val state = slot(account) ?: return null
        val time = synchronized(state) { state.times[user.id] } ?: return null
        if (!state.current() || time > ConnectionsManager.getInstance(account).currentTime) return null
        return LocaleController.formatString(R.string.InuSavedLastSeen, LocaleController.formatDateAudio(time.toLong(), false))
    }
}
