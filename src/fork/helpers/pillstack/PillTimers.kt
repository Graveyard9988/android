package desu.inugram.helpers.pillstack

import android.content.Context
import desu.inugram.InuConfig
import desu.inugram.helpers.security.GhostHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import java.util.Locale

internal object PillTimers {
    private val expire = Runnable { restoreGhost() }

    fun cancelGhostDeadline() {
        AndroidUtilities.cancelRunOnUIThread(expire)
        InuConfig.PILL_STACK_GHOST_UNTIL.value = 0L
    }

    fun restoreGhost() {
        AndroidUtilities.cancelRunOnUIThread(expire)
        val deadline = InuConfig.PILL_STACK_GHOST_UNTIL.value
        if (deadline == 0L) return
        val left = deadline - System.currentTimeMillis()
        if (!GhostHelper.isGhostActive()) cancelGhostDeadline()
        else if (left <= 0) GhostHelper.setGhostMode(false)
        else AndroidUtilities.runOnUIThread(expire, left)
    }

    fun text(deadline: Long): String? {
        val seconds = (deadline - System.currentTimeMillis() + 999L) / 1000
        if (seconds <= 0) return null
        return if (seconds >= 3600) String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            else String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
    }

    fun choose(context: Context, ghost: Boolean) {
        val durations = listOf(1, 5, 10, 15, 30, 60, 120)
        val labels = durations.map { LocaleController.formatTTLString(it * 60) }.toMutableList()
        val active = if (ghost) GhostHelper.isGhostActive() else text(InuConfig.PILL_STACK_TIMER.value) != null
        if (active) labels.add(LocaleController.getString(R.string.Stop))
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(if (ghost) R.string.InuPillTimedGhost else R.string.InuPillTimer))
            .setItems(labels.toTypedArray()) { _, index ->
                if (!InuConfig.PILL_STACK_ENABLED.value) return@setItems
                val minutes = durations.getOrNull(index)
                val until = if (minutes == null) 0L else System.currentTimeMillis() + minutes * 60_000L
                if (ghost) {
                    GhostHelper.setGhostMode(until > 0)
                    InuConfig.PILL_STACK_GHOST_UNTIL.value = until
                    restoreGhost()
                } else InuConfig.PILL_STACK_TIMER.value = until
            }.show()
    }
}
