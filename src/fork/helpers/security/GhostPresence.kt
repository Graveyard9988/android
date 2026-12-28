package desu.inugram.helpers.security

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.tl.TL_account

internal object GhostPresence {

    private const val HIDDEN_OFFLINE_DELAY_MS = 50L
    private const val DELAYED_OFFLINE_DELAY_MS = 2500L
    private const val BACKGROUND_OFFLINE_DELAY_MS = 1000L

    private val pendingOffline = HashMap<Int, Runnable>()
    private val pendingBackgroundOffline = HashMap<Int, Runnable>()

    fun resetSlot(account: Int) {
        synchronized(pendingOffline) {
            pendingOffline.remove(account)?.let(Utilities.stageQueue::cancelRunnable)
            pendingBackgroundOffline.remove(account)?.let(Utilities.stageQueue::cancelRunnable)
        }
    }

    fun hidesPresence(): Boolean =
        InuConfig.GHOST_MODE_ENABLED.value &&
            InuConfig.GHOST_PRESENCE_MODE.value != InuConfig.GhostPresenceModeItem.NORMAL

    fun isAlwaysHidden(): Boolean =
        InuConfig.GHOST_MODE_ENABLED.value &&
            InuConfig.GHOST_PRESENCE_MODE.value == InuConfig.GhostPresenceModeItem.HIDDEN

    fun isDelayedMode(): Boolean =
        InuConfig.GHOST_MODE_ENABLED.value &&
            InuConfig.GHOST_PRESENCE_MODE.value == InuConfig.GhostPresenceModeItem.DELAYED

    // entiny: do not touch MessagesController.ignoreSetOnline because ChatActivity uses it to gate local read marking
    fun syncPresence(account: Int) {
        if (!hidesPresence()) return
        sendStatus(account, offline = true)
    }

    fun syncPresenceAll() {
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (UserConfig.getInstance(a).isClientActivated) syncPresence(a)
        }
    }

    fun sendStatus(account: Int, offline: Boolean) {
        val req = TL_account.updateStatus()
        req.offline = offline
        try {
            ConnectionsManager.getInstance(account).sendRequest(req) { _, _ -> }
        } catch (_: Exception) {
        }
    }

    // entiny: the status timer sends offline only once per pause, but a later send can put us back online
    private fun shouldStayOnline(account: Int): Boolean =
        !MessagesController.getInstance(account).ignoreSetOnline &&
            ConnectionsManager.getInstance(account).pauseTime == 0L &&
            ApplicationLoader.isScreenOn && !ApplicationLoader.mainInterfacePausedStageQueue

    // entiny: an already pending offline is never pushed back, so a burst of actions cannot keep the account online
    fun scheduleOffline(account: Int, generation: Long, backgroundOnly: Boolean = false) {
        val pending = if (backgroundOnly) pendingBackgroundOffline else pendingOffline
        val delayMs = when {
            backgroundOnly -> BACKGROUND_OFFLINE_DELAY_MS
            isAlwaysHidden() -> HIDDEN_OFFLINE_DELAY_MS
            else -> DELAYED_OFFLINE_DELAY_MS
        }
        synchronized(pendingOffline) {
            if (!InuHooks.isCurrentSlot(account, generation) || pending.containsKey(account)) return
            val task = Runnable {
                synchronized(pendingOffline) {
                    if (!InuHooks.isCurrentSlot(account, generation)) return@Runnable
                    pending.remove(account)
                    if (backgroundOnly && pendingOffline.containsKey(account) && hidesPresence()) return@Runnable
                }
                if (!UserConfig.getInstance(account).isClientActivated) return@Runnable
                val offline = if (backgroundOnly) !shouldStayOnline(account) else hidesPresence()
                if (offline && InuHooks.isCurrentSlot(account, generation)) sendStatus(account, offline = true)
            }
            pending[account] = task
            Utilities.stageQueue.postRunnable(task, delayMs)
        }
    }
}
