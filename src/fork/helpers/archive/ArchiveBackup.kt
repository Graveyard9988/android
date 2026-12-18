package desu.inugram.helpers.archive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import desu.inugram.InuHooks
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig

internal object ArchiveBackup {
    private const val MAX_BYTES = 2L * 1024 * 1024 * 1024
    private const val CHANNEL = "inu_archive_backup"
    private val jobs = mutableMapOf<Int, Job>()
    private val listeners = mutableMapOf<Int, (String?, Boolean) -> Unit>()

    fun observe(account: Int, listener: (String?, Boolean) -> Unit) {
        listeners[account] = listener
        listener(jobs[account]?.label, false)
    }

    fun detach(account: Int, listener: (String?, Boolean) -> Unit) {
        if (listeners[account] === listener) listeners.remove(account)
    }

    fun cancel(account: Int) = jobs[account]?.cancel()

    fun start(account: Int, owner: Long, generation: Long, uri: Uri, restore: Boolean, password: CharArray) {
        if (password.isNotEmpty() && !ArchiveCipher.supported) {
            password.fill('\u0000')
            android.widget.Toast.makeText(ApplicationLoader.applicationContext,
                R.string.InuArchiveBackupInfo, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val job = Job(account, owner, generation, uri, restore)
        if (account in jobs || uri.scheme != "content" || !InuHooks.requireSlotReady(account) || !job.valid()) {
            password.fill('\u0000')
            return
        }
        jobs[account] = job
        job.start(password)
    }

    private class Job(
        val account: Int, val owner: Long, val generation: Long, val uri: Uri, val restore: Boolean,
    ) : BroadcastReceiver() {
        private val context = ApplicationLoader.applicationContext
        private val title = getString(if (restore) R.string.InuArchiveRestore else R.string.InuArchiveBackup)
        private val id = 0x4b00 + account
        private val cancelAction = "${context.packageName}.ARCHIVE_CANCEL.$account.${SystemClock.elapsedRealtime()}"
        private var last = 0L
        private var secondPhase = false

        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == cancelAction) cancel()
        }

        @Volatile private var canceled = false
        @Volatile private var committed = false
        var label = title

        fun valid() = owner > 0 && InuHooks.isCurrentSlot(account, generation) &&
            UserConfig.getInstance(account).clientUserId == owner

        @Synchronized fun cancel() {
            if (!committed) canceled = true
        }

        @Synchronized private fun seal() {
            checkActive()
            committed = true
        }

        private fun checkActive() {
            if (canceled || !valid()) throw CancellationException()
        }

        private fun publish(percent: Int, result: String? = null) {
            val running = result == null
            val text = result ?: if (percent < 0) "…" else "$percent%"
            label = "$title · $text"
            if (running && !committed) label += " · " + getString(R.string.Cancel)
            listeners[account]?.invoke(if (running) label else null, !running && restore && committed)
            runCatching {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= 26) {
                    manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.InuArchiveBackup), NotificationManager.IMPORTANCE_LOW))
                }
                val builder = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.notification).setContentTitle(title).setContentText(text)
                    .setOnlyAlertOnce(true).setOngoing(running).setAutoCancel(!running)
                if (running) builder.setProgress(100, percent.coerceAtLeast(0), percent < 0)
                if (running && !committed) {
                    val intent = Intent(cancelAction).setPackage(context.packageName)
                    val cancel = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_IMMUTABLE)
                    builder.addAction(0, getString(R.string.Cancel), cancel)
                }
                manager.notify(id, builder.build())
            }
            if (!running && result != null) {
                android.widget.Toast.makeText(context, label, android.widget.Toast.LENGTH_LONG).show()
            }
        }

        private fun progress(done: Int, total: Int) {
            checkActive()
            val now = SystemClock.elapsedRealtime()
            if (now - last < 350) return
            last = now
            val stage = (done * 50L / total.coerceAtLeast(1)).toInt().coerceIn(0, 50)
            val percent = if (secondPhase) (50 + stage).coerceAtMost(99) else stage
            AndroidUtilities.runOnUIThread {
                if (jobs[account] === this && valid()) publish(percent)
            }
        }

        private fun copy(input: InputStream, output: OutputStream, size: Long) {
            val buffer = ByteArray(65536)
            var copied = 0L
            while (true) {
                checkActive()
                val n = input.read(buffer)
                if (n < 0) break
                copied += n
                if (restore) require(copied <= MAX_BYTES)
                output.write(buffer, 0, n)
                if (size > 0) progress((copied * 100 / size).coerceAtMost(100).toInt(), 100)
            }
        }

        fun start(password: CharArray) {
            runCatching {
                ContextCompat.registerReceiver(context, this, IntentFilter(cancelAction), ContextCompat.RECEIVER_NOT_EXPORTED)
            }
            publish(-1)
            thread(name = "ArchiveBackup") {
                var temp: File? = null
                try {
                    val file = File.createTempFile("archive-", ".tmp", context.cacheDir)
                    temp = file
                    if (restore) {
                        checkActive()
                        val resolver = context.contentResolver
                        val size = runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1
                        checkNotNull(resolver.openInputStream(uri)).use { input ->
                            file.outputStream().use { copy(input, it, size) }
                        }
                    }
                    checkActive()
                    val cipher = if (restore) file.inputStream().use { ArchiveCipher.prepare(password, it) }
                        else ArchiveCipher.prepare(password, null)
                    AndroidUtilities.runOnUIThread { database(file, cipher) }
                } catch (_: Exception) {
                    temp?.delete()
                    AndroidUtilities.runOnUIThread { finish(false) }
                } finally {
                    password.fill('\u0000')
                }
            }
        }

        private fun database(file: File, cipher: ArchiveCipher?) {
            if (restore) {
                secondPhase = true
                publish(50)
            }
            InuHooks.runSlotStorageAction(account, { ok ->
                cipher?.clear()
                if (!ok || restore) {
                    file.delete()
                    if (ok && valid()) ArchiveCache.afterRestore(account)
                    finish(ok)
                } else {
                    secondPhase = true
                    publish(50)
                    thread(name = "ArchiveBackup") {
                        val success = runCatching {
                            checkActive()
                            require(file.length() <= MAX_BYTES)
                            file.inputStream().use { input ->
                                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                                    copy(input, it, file.length())
                                    seal()
                                }
                            }
                        }.isSuccess
                        file.delete()
                        AndroidUtilities.runOnUIThread { finish(success) }
                    }
                }
            }, generation) { _, db ->
                checkActive()
                if (restore) ArchiveBackupStore.restore(db, file, owner, cipher, ::progress, ::seal)
                else ArchiveBackupStore.export(db, file, owner, cipher, ::progress)
            }
        }

        private fun finish(success: Boolean) {
            runCatching { context.unregisterReceiver(this) }
            jobs.remove(account)
            if (!valid()) {
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id)
                listeners[account]?.invoke(null, false)
                return
            }
            publish(100, getString(when {
                success -> R.string.Done
                canceled -> R.string.InuArchiveCanceled
                restore -> R.string.InuArchiveRestoreFailed
                else -> R.string.ErrorOccurred
            }))
        }
    }
}
