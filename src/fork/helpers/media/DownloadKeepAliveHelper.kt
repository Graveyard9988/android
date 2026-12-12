package desu.inugram.helpers.media

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.MessageObject
import org.telegram.messenger.UserConfig
import java.util.ArrayList

// entiny: keeps file downloads alive once their chat cell leaves the screen, and optionally holds a
// wake lock while anything downloads. both are bounded, so a stuck download cannot drain the battery
// and scrolling through a chat full of files cannot leave dozens of downloads running.
object DownloadKeepAliveHelper {

    private const val POLL_INTERVAL_MS = 15_000L
    private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1000L
    private const val MAX_HOLD_MS = 60 * 60 * 1000L
    private const val MAX_KEPT_DOWNLOADS = 3

    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var pollingStarted = false

    // when the current unbroken stretch of downloading began, 0 while idle
    private var busySince = 0L
    private val loadingFiles = ArrayList<MessageObject>()
    private val kept = HashSet<String>()

    private val pollRunnable = object : Runnable {
        override fun run() {
            syncWakeLock()
            if (!InuConfig.BLOCK_SLEEP_WHILE_DOWNLOADING.value) {
                pollingStarted = false
                return
            }
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    /**
     * Called by a chat cell that left the screen. True means its download keeps running: only documents
     * that already started, never ones the user cancelled, and only a few at a time.
     */
    @JvmStatic
    fun keepOnDetach(account: Int, message: MessageObject?): Boolean {
        if (!InuConfig.KEEP_DOWNLOADS_IN_BACKGROUND.value || message == null) return false
        if (message.loadingCancelled || message.mediaExists) return false
        val document = message.document ?: return false
        // these load through the image receiver and are small, stock handles them
        if (MessageObject.isStickerDocument(document) || MessageObject.isAnimatedStickerDocument(document, true) ||
            MessageObject.isGifDocument(document) || MessageObject.isRoundVideoDocument(document)
        ) return false
        val name = FileLoader.getAttachFileName(document)
        val loader = FileLoader.getInstance(account)
        if (name.isNullOrEmpty() || !loader.isLoadingFile(name)) return false
        kept.removeAll { !loader.isLoadingFile(it) }
        if (name !in kept && kept.size >= MAX_KEPT_DOWNLOADS) return false
        kept.add(name)
        return true
    }

    @JvmStatic
    fun startPolling() {
        if (pollingStarted) return
        if (!InuConfig.BLOCK_SLEEP_WHILE_DOWNLOADING.value) return
        pollingStarted = true
        handler.post(pollRunnable)
    }

    private fun syncWakeLock() {
        if (!InuConfig.BLOCK_SLEEP_WHILE_DOWNLOADING.value || !hasActiveDownloads()) {
            busySince = 0L
            releaseWakeLock()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (busySince == 0L) busySince = now
        // a download that never ends must not keep the phone awake for good; the lock comes back after an idle poll
        if (now - busySince > MAX_HOLD_MS) {
            releaseWakeLock()
            return
        }
        acquireWakeLock()
    }

    private fun hasActiveDownloads(): Boolean {
        try {
            for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                if (!UserConfig.getInstance(account).isClientActivated) continue
                loadingFiles.clear()
                FileLoader.getInstance(account).getCurrentLoadingFiles(loadingFiles)
                if (loadingFiles.isNotEmpty()) return true
            }
        } catch (_: Throwable) {
        } finally {
            loadingFiles.clear()
        }
        return false
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = ApplicationLoader.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            // the timeout expires on its own; the poll loop renews the lock while downloads are active
            val wl = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "entinyGram:keepDownloadsAwake")
            wl.setReferenceCounted(false)
            wl.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = wl
        } catch (_: Throwable) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        }
        wakeLock = null
    }
}
