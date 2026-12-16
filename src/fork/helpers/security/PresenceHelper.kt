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
import org.telegram.tgnet.TLRPC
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
    private val lastType = HashMap<Pair<Int, Long>, String>()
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
                        for (id in users) {
                            if (!InuHooks.isCurrentSlot(account, generation)) return
                            val user = controller.getUser(id) ?: continue
                            controller.loadFullUser(user, 0, true) { _ -> noteStatus(account, id, generation) }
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

    private fun noteStatus(account: Int, userId: Long, generation: Long) {
        if (!InuHooks.isCurrentSlot(account, generation)) return
        val type = statusTypeOf(MessagesController.getInstance(account).getUser(userId)?.status)
        val previous = synchronized(lastType) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            lastType.put(account to userId, type)
        }
        if (previous != null && previous != type) record(account, userId, type, generation)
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
            lastType[account to update.user_id] = statusType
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
