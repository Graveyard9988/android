package desu.inugram.helpers.pillstack

import desu.inugram.InuConfig
import desu.inugram.helpers.pillstack.custom.FacePill
import desu.inugram.helpers.pillstack.custom.PillFace
import desu.inugram.helpers.pillstack.custom.PillIcon
import desu.inugram.helpers.security.GhostHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DownloadController
import org.telegram.messenger.FileLoader
import org.telegram.messenger.ImageLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.DialogsActivity
import org.telegram.ui.ProxyListActivity

internal object PillTransfers {
    private data class Transfer(val account: Int?, val progress: Int)
    private val active = LinkedHashMap<Any, Transfer>()
    val listeners = mutableSetOf<() -> Unit>()

    fun update(key: Any, progress: Int?, account: Int? = null) {
        if (progress != null && (!InuConfig.PILL_STACK_ENABLED.value || InuConfig.PILL_STACK_LIVE.value and PillLive.PLUGINS == 0)) return
        AndroidUtilities.runOnUIThread {
            if (progress == null) {
                if (active.remove(key) == null) return@runOnUIThread
            } else active[key] = Transfer(account, progress.coerceIn(0, 100))
            listeners.toList().forEach { it() }
        }
    }

    fun progress(account: Int) = active.values.lastOrNull { it.account == null || it.account == account }?.progress
}

internal class PillLive(private val dialogs: DialogsActivity) : NotificationCenter.NotificationCenterDelegate {
    private val account = dialogs.currentAccount
    private var slot: PillStackView? = null
    private var enabled = 0
    private var live: LivePill? = null
    private val tick = Runnable { refresh() }
    private val changed: () -> Unit = { refresh() }

    fun attach(to: PillStackView?) {
        val mask = if (to == null) 0 else InuConfig.PILL_STACK_LIVE.value
        if (slot === to && mask == enabled) return
        val center = NotificationCenter.getInstance(account)
        if (enabled and NETWORK != 0) center.removeObserver(this, NotificationCenter.didUpdateConnectionState)
        if (enabled and DOWNLOADS != 0) {
            center.removeObserver(this, NotificationCenter.onDownloadingFilesChanged)
            center.removeObserver(this, NotificationCenter.fileLoadProgressChanged)
        }
        if (enabled and PLUGINS != 0) PillTransfers.listeners.remove(changed)
        AndroidUtilities.cancelRunOnUIThread(tick)
        slot?.setLivePill(null)
        slot = to
        enabled = mask
        live = null
        if (mask == 0) return
        if (mask and NETWORK != 0) center.addObserver(this, NotificationCenter.didUpdateConnectionState)
        if (mask and DOWNLOADS != 0) {
            center.addObserver(this, NotificationCenter.onDownloadingFilesChanged)
            center.addObserver(this, NotificationCenter.fileLoadProgressChanged)
        }
        if (mask and PLUGINS != 0) PillTransfers.listeners.add(changed)
        refresh()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (this.account != account) return
        if (id == NotificationCenter.fileLoadProgressChanged) {
            if (live?.event == DOWNLOADS || live?.event == PLUGINS || live?.event == NETWORK ||
                DownloadController.getInstance(account).downloadingFiles.isEmpty()) return
        }
        refresh()
    }

    fun refresh() {
        val target = slot ?: return
        AndroidUtilities.cancelRunOnUIThread(tick)
        val event = if (UserConfig.selectedAccount == account && InuConfig.PILL_STACK_ENABLED.value) currentEvent() else null
        if (event == null) {
            target.setLivePill(null)
            live = null
            return
        }
        val pill = live ?: LivePill(target).also { live = it }
        pill.event = event.first
        pill.showFace(event.second)
        target.setLivePill(pill)
        if (event.first == DOWNLOADS || event.first == TIMER || event.first == GHOST && InuConfig.PILL_STACK_GHOST_UNTIL.value > 0) {
            AndroidUtilities.runOnUIThread(tick, 1000)
        }
    }

    private fun currentEvent(): Pair<Int, PillFace>? {
        if (enabled and NETWORK != 0) {
            val state = ConnectionsManager.getInstance(account).connectionState
            if (state != ConnectionsManager.ConnectionStateConnected && state != ConnectionsManager.ConnectionStateUpdating) {
                val text = if (state == ConnectionsManager.ConnectionStateWaitingForNetwork) R.string.WaitingForNetwork else R.string.Connecting
                return NETWORK to PillFace(LocaleController.getString(text), PillIcon("res", "pillstack_status"), "ORANGE")
            }
        }
        if (enabled and PLUGINS != 0) PillTransfers.progress(account)?.let {
            val text = if (it > 0) "$it%" else LocaleController.getString(R.string.InuPlugins)
            return PLUGINS to PillFace(text, PillIcon("res", "pillstack_code"), "PURPLE")
        }
        if (enabled and DOWNLOADS != 0) downloads(account)?.let {
            return DOWNLOADS to PillFace(it, PillIcon("res", "msg_download"), "BLUE")
        }
        if (enabled and TIMER != 0) PillTimers.text(InuConfig.PILL_STACK_TIMER.value)?.let {
            return TIMER to PillFace(it, PillIcon("res", "filled_poll_deadline_24"), "ORANGE")
        }
        if (enabled and GHOST != 0 && GhostHelper.isGhostActive()) {
            val time = PillTimers.text(InuConfig.PILL_STACK_GHOST_UNTIL.value)
            return GHOST to PillFace(time ?: LocaleController.getString(R.string.InuGhostMode), PillIcon("res", "inu_ghost"), "PURPLE")
        }
        return null
    }

    private inner class LivePill(target: PillStackView) : FacePill(target.context, dialogs.resourceProvider, -2) {
        var event = 0
        override fun getRefreshInterval() = 0L
        override fun onUpdateData(force: Boolean) = refresh()
        override fun onPillClicked() {
            if (account != UserConfig.selectedAccount) return
            when (event) {
                NETWORK -> dialogs.presentFragment(ProxyListActivity())
                DOWNLOADS -> openDownloads(dialogs)
                GHOST, TIMER -> PillTimers.choose(context, event == GHOST)
                // #if PLUGINS
                PLUGINS -> dialogs.presentFragment(desu.inugram.ui.settings.PluginsActivity())
                // #endif
            }
        }

        override fun onPillLongClicked() = showPillMenu { addSettingsEntry() }
    }

    companion object {
        const val DOWNLOADS = 1
        const val GHOST = 2
        const val NETWORK = 4
        const val PLUGINS = 8
        const val TIMER = 16

        fun downloads(account: Int): String? {
            val loader = FileLoader.getInstance(account)
            var count = 0
            var bytes = 0L
            var total = 0L
            for (file in DownloadController.getInstance(account).downloadingFiles) {
                val name = file.fileName ?: continue
                if (!loader.isLoadingFile(name)) continue
                count++
                val progress = ImageLoader.getInstance().getFileProgressSizes(name)
                bytes += progress?.getOrNull(0) ?: 0L
                total += progress?.getOrNull(1)?.takeIf { it > 0 } ?: file.document?.size ?: 0L
            }
            if (count == 0) return null
            if (total <= 0) return count.toString()
            return "$count · ${(bytes.toDouble() * 100 / total).toInt().coerceIn(0, 100)}%"
        }

        fun openDownloads(dialogs: DialogsActivity) {
            dialogs.actionBar?.actionBarMenuOnItemClick?.onItemClick(3)
        }
    }
}
