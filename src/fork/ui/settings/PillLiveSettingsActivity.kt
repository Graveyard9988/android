package desu.inugram.ui.settings

import desu.inugram.InuConfig
import desu.inugram.helpers.pillstack.PillLive
import desu.inugram.helpers.pillstack.PillTimers
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R

internal class PillLiveSettingsActivity : PillForm() {
    override fun getTitle() = getString(R.string.InuPillLive)

    override fun form() {
        val flags = InuConfig.PILL_STACK_LIVE.value
        for ((mask, name) in listOf(
            PillLive.NETWORK to R.string.InuPillNetwork,
            // #if PLUGINS
            PillLive.PLUGINS to R.string.InuPillPluginProgress,
            // #endif
            PillLive.DOWNLOADS to R.string.InuDownloadsPage,
            PillLive.TIMER to R.string.InuPillTimer,
            PillLive.GHOST to R.string.InuGhostMode,
        )) {
            check(name, flags and mask != 0) {
                InuConfig.PILL_STACK_LIVE.value = InuConfig.PILL_STACK_LIVE.value xor mask
                redraw()
            }
        }
        info(getString(R.string.InuPillLiveInfo))
        if (flags and PillLive.TIMER != 0) button(getString(R.string.InuPillTimer), icon = R.drawable.entiny_clock) {
            parentActivity?.let { PillTimers.choose(it, false) }
        }
        if (flags and PillLive.GHOST != 0) button(getString(R.string.InuPillTimedGhost), icon = R.drawable.inu_ghost) {
            parentActivity?.let { PillTimers.choose(it, true) }
        }
    }
}
