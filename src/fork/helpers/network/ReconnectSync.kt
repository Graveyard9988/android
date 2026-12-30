package desu.inugram.helpers.network

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager

internal object ReconnectSync {
    private val interrupted = LongArray(UserConfig.MAX_ACCOUNT_COUNT) { -1L }
    private val pending = arrayOfNulls<Runnable>(UserConfig.MAX_ACCOUNT_COUNT)

    private val revisions = java.util.concurrent.atomic.AtomicLongArray(UserConfig.MAX_ACCOUNT_COUNT)

    fun resetAll() {
        for (account in pending.indices) reset(account)
    }

    fun reset(account: Int) {
        revisions.incrementAndGet(account)
        pending[account]?.let { AndroidUtilities.cancelRunOnUIThread(it) }
        pending[account] = null
        interrupted[account] = -1L
    }

    fun onState(account: Int) {
        val user = UserConfig.getInstance(account)
        val generation = InuHooks.slotGeneration(account)
        val network = ConnectionsManager.getInstance(account)
        val state = network.connectionState
        if (!InuConfig.RESYNC_ON_RECONNECT.value || !user.isClientActivated) {
            reset(account)
            return
        }
        if (state != ConnectionsManager.ConnectionStateConnected) {
            val recovering = interrupted[account] == generation
            reset(account)
            if (recovering || state != ConnectionsManager.ConnectionStateUpdating) interrupted[account] = generation
            return
        }
        if (interrupted[account] != generation || pending[account] != null) return
        val revision = revisions.get(account)
        val userId = user.clientUserId
        val task = Runnable {
            if (revisions.get(account) != revision) return@Runnable
            pending[account] = null
            if (network.connectionState != ConnectionsManager.ConnectionStateConnected) return@Runnable
            interrupted[account] = -1L
            Utilities.stageQueue.postRunnable {
                if (InuConfig.RESYNC_ON_RECONNECT.value && user.isClientActivated && user.clientUserId == userId &&
                    revisions.get(account) == revision && InuHooks.slotGeneration(account) == generation &&
                    network.connectionState == ConnectionsManager.ConnectionStateConnected
                ) {
                    val controller = MessagesController.getInstance(account)
                    if (!controller.gettingDifference) controller.getDifference()
                }
            }
        }
        pending[account] = task
        AndroidUtilities.runOnUIThread(task, 1500L)
    }
}
