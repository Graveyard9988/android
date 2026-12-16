package desu.inugram.helpers.security

import android.util.SparseArray
import android.widget.Toast
import desu.inugram.InuHooks
import desu.inugram.InuConfig
import desu.inugram.helpers.InuDatabaseHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.Vector
import org.telegram.tgnet.tl.TL_update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFormat = ThreadLocal<Pair<Locale, SimpleDateFormat>>()

private fun formatTime(millis: Long): String {
    val locale = Locale.getDefault()
    val cached = timeFormat.get()
    val fmt = if (cached != null && cached.first == locale) cached.second else {
        SimpleDateFormat("HH:mm:ss", locale).also { timeFormat.set(locale to it) }
    }
    return fmt.format(Date(millis))
}

object PresenceHelper {
    private const val POLL_MS = 45_000L

    private val watched = SparseArray<MutableSet<Long>>()
    private class Status(val type: String?)
    private val lastType = HashMap<Pair<Int, Long>, Status>()
    private val polling = HashMap<Int, Runnable>()

    internal fun resetSlot(account: Int) {
        synchronized(watched) { watched.remove(account) }
        synchronized(lastType) { lastType.keys.removeAll { it.first == account } }
        synchronized(polling) { polling.remove(account)?.let(AndroidUtilities::cancelRunOnUIThread) }
    }

    internal fun isLoaded(account: Int): Boolean = synchronized(watched) { watched.get(account) != null }

    @JvmStatic
    fun load(account: Int) {
        val generation = InuHooks.slotGeneration(account)
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            val loaded = InuHooks.readSlotCache(account, "presence watch list") { InuDatabaseHelper.loadWatchedUsers(db) } ?: return@postRunnable
            synchronized(watched) {
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                watched.put(account, HashSet(loaded))
            }
        }
    }

    internal fun onSlotReady(account: Int, generation: Long) {
        if (synchronized(watched) { watched.get(account)?.isNotEmpty() == true }) {
            startPolling(account, generation)
        }
    }

    // entiny: the server only pushes status updates for contacts and open chats, so everyone else has to be asked
    private fun startPolling(account: Int, generation: Long) {
        synchronized(polling) {
            if (!InuHooks.isCurrentSlot(account, generation) || polling.containsKey(account)) return
            val task = object : Runnable {
                override fun run() {
                    if (!InuHooks.isCurrentSlot(account, generation)) return
                    val users = getWatchedUsers(account)
                    if (users.isEmpty()) {
                        synchronized(polling) { if (polling[account] === this) polling.remove(account) }
                        return
                    }
                    if (!ApplicationLoader.mainInterfacePaused) {
                        val controller = MessagesController.getInstance(account)
                        for (batch in users.chunked(100)) {
                            if (!InuHooks.isCurrentSlot(account, generation)) return
                            pollStatuses(account, generation, controller, batch)
                        }
                    }
                    synchronized(polling) {
                        if (polling[account] === this) AndroidUtilities.runOnUIThread(this, POLL_MS)
                    }
                }
            }
            polling[account] = task
            AndroidUtilities.runOnUIThread(task, POLL_MS)
        }
    }

    private fun pollStatuses(account: Int, generation: Long, controller: MessagesController, ids: List<Long>) {
        val request = TLRPC.TL_users_getUsers()
        val pending = HashMap<Long, Status>()
        for (id in ids) {
            val user = controller.getUser(id) ?: continue
            request.id.add(controller.getInputUser(user))
            synchronized(lastType) {
                if (!InuHooks.isCurrentSlot(account, generation)) return
                val key = account to id
                val snapshot = Status(lastType[key]?.type)
                lastType[key] = snapshot
                pending[id] = snapshot
            }
        }
        if (request.id.isEmpty()) return
        ConnectionsManager.getInstance(account).sendRequest(request, { response, error ->
            if (error != null || response !is Vector<*> || !InuHooks.isCurrentSlot(account, generation)) return@sendRequest
            for (user in response.objects) {
                if (user !is TLRPC.User || user is TLRPC.TL_userEmpty || !isWatched(account, user.id)) continue
                val snapshot = pending[user.id] ?: continue
                val type = statusTypeOf(user.status)
                val changed = synchronized(lastType) {
                    val key = account to user.id
                    if (!InuHooks.isCurrentSlot(account, generation) || lastType[key] !== snapshot) return@synchronized false
                    lastType[key] = Status(type)
                    snapshot.type != null && snapshot.type != type
                }
                if (changed) record(account, user.id, type, generation)
            }
        })
    }

    @JvmStatic
    fun isWatched(account: Int, userId: Long): Boolean {
        synchronized(watched) {
            return InuHooks.isSlotReady(account) && watched.get(account)?.contains(userId) == true
        }
    }

    @JvmStatic
    fun getWatchedUsers(account: Int): List<Long> {
        synchronized(watched) {
            return if (InuHooks.isSlotReady(account)) watched.get(account)?.toList().orEmpty() else emptyList()
        }
    }

    @JvmStatic
    fun toggleWatch(account: Int, userId: Long): Boolean? {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.requireSlotReady(account)) return null
        val storage = MessagesStorage.getInstance(account) ?: return null
        val nowWatched: Boolean
        var emptyAfter = false
        synchronized(watched) {
            if (!InuHooks.isCurrentSlot(account, generation)) return null
            val set = watched.get(account) ?: HashSet<Long>().also { watched.put(account, it) }
            nowWatched = if (set.remove(userId)) false else { set.add(userId); true }
            emptyAfter = !nowWatched && set.isEmpty()
        }
        if (!nowWatched) synchronized(lastType) { lastType.remove(account to userId) }
        if (emptyAfter) synchronized(polling) { polling.remove(account)?.let(AndroidUtilities::cancelRunOnUIThread) }
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            if (nowWatched) InuDatabaseHelper.saveWatch(db, userId) else InuDatabaseHelper.removeWatch(db, userId)
        }
        if (nowWatched) startPolling(account, generation)
        return nowWatched
    }

    @JvmStatic
    fun onStatusUpdate(update: TL_update.TL_updateUserStatus, account: Int) {
        val generation = InuHooks.slotGeneration(account)
        if (!isWatched(account, update.user_id)) return
        val statusType = statusTypeOf(update.status)
        synchronized(lastType) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            lastType[account to update.user_id] = Status(statusType)
        }
        record(account, update.user_id, statusType, generation)
    }

    private fun record(account: Int, userId: Long, statusType: String, generation: Long) {
        val nowSeconds = (System.currentTimeMillis() / 1000L).toInt()
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            InuDatabaseHelper.appendPresenceLog(db, userId, statusType, nowSeconds)
        }
        if (!InuConfig.PRESENCE_LOGGER_NOTIFY.value) return
        val user = MessagesController.getInstance(account).getUser(userId) ?: return
        val name = UserObject.getFirstName(user)
        AndroidUtilities.runOnUIThread {
            if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
            val time = formatTime(nowSeconds * 1000L)
            val label = if (statusType == "online") R.string.InuPresenceNowOnline else R.string.InuPresenceNowOffline
            val text = LocaleController.formatString(label, name, time)
            Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_SHORT).show()
        }
    }

    @JvmStatic
    fun clearLog(account: Int, userId: Long, onDone: ((Boolean) -> Unit)? = null) =
        clearLogs(account, listOf(userId), onDone)

    @JvmStatic
    fun clearLogs(account: Int, userIds: Collection<Long>? = null, onDone: ((Boolean) -> Unit)? = null) {
        InuHooks.runSlotStorageAction(account, onDone) { _, db ->
            InuDatabaseHelper.clearPresenceLogs(db, userIds)
        }
    }

    @JvmStatic
    fun pruneIfNeeded(account: Int) {
        val generation = InuHooks.slotGeneration(account)
        if (!InuHooks.isSlotReady(account)) return
        val ttlDays = InuConfig.PRESENCE_LOGS_TTL.value
        if (ttlDays == 0) return
        val cutoff = System.currentTimeMillis() / 1000L - ttlDays * 86400L
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            InuDatabaseHelper.prunePresenceLogs(db, cutoff)
        }
    }

    @JvmStatic
    fun getLogsStatsByUser(account: Int, callback: (List<InuDatabaseHelper.DialogCacheStat>) -> Unit) {
        val generation = InuHooks.slotGeneration(account)
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            val stats = InuDatabaseHelper.getPresenceLogsStatsByUser(db)
            AndroidUtilities.runOnUIThread { if (InuHooks.isCurrentSlot(account, generation)) callback(stats) }
        }
    }

    private fun statusTypeOf(status: TLRPC.UserStatus?): String = when (status) {
        is TLRPC.TL_userStatusOnline -> "online"
        is TLRPC.TL_userStatusOffline -> "offline"
        is TLRPC.TL_userStatusRecently -> "recently"
        is TLRPC.TL_userStatusLastWeek -> "last_week"
        is TLRPC.TL_userStatusLastMonth -> "last_month"
        else -> "unknown"
    }
}
