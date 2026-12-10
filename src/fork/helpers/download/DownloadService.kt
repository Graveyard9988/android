package desu.inugram.helpers.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.LaunchActivity

// entiny: only keeps the process in the foreground while queue items are pending. It holds no wake or wifi lock on purpose,
// the earlier "block sleep while downloading" feature was removed for causing download problems.
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        enterForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE_ALL) {
            DownloadManager.pauseEverywhere()
        }
        enterForeground()
        if (DownloadManager.totalPending() == 0) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun enterForeground() {
        try {
            val notification = buildNotification(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Throwable) {
            // entiny: the system can refuse a foreground start, the queue still runs while the app is alive
            Log.e(TAG, "startForeground failed", e)
            stopSelf()
        }
    }

    companion object {
        private const val TAG = "DownloadService"
        private const val CHANNEL_ID = "inu_downloads"
        private const val NOTIFICATION_ID = 0x1e81
        private const val ACTION_PAUSE_ALL = "desu.inugram.DOWNLOADS_PAUSE_ALL"
        private const val THROTTLE_MS = 700L

        @Volatile
        private var instance: DownloadService? = null
        private var lastNotifyAt = 0L

        @JvmStatic
        fun sync() {
            val context = ApplicationLoader.applicationContext ?: return
            val wanted = InuConfig.DOWNLOAD_MANAGER.value && InuConfig.DOWNLOAD_BACKGROUND.value && DownloadManager.totalPending() > 0
            val running = instance
            if (!wanted) {
                running?.stopSelf()
                return
            }
            if (running == null) {
                try {
                    ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
                } catch (e: Throwable) {
                    Log.e(TAG, "service start refused", e)
                }
                return
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastNotifyAt < THROTTLE_MS) return
            lastNotifyAt = now
            try {
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, buildNotification(context))
            } catch (e: Throwable) {
                Log.e(TAG, "notify failed", e)
            }
        }

        private fun buildNotification(context: Context): android.app.Notification {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, LocaleController.getString(R.string.InuDownloadsChannel), NotificationManager.IMPORTANCE_LOW)
                )
            }
            val (count, current) = DownloadManager.activeSummary()
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val open = PendingIntent.getActivity(context, 0, Intent(context, LaunchActivity::class.java), flags)
            val pause = PendingIntent.getService(
                context, 1, Intent(context, DownloadService::class.java).setAction(ACTION_PAUSE_ALL), flags,
            )
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(LocaleController.formatString(R.string.InuDownloadsNotificationTitle, count))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(0, LocaleController.getString(R.string.InuDownloadsPauseAll), pause)
            if (current != null) {
                builder.setContentText(current.name)
                if (current.size > 0) {
                    builder.setProgress(100, (DownloadQueueLogic.progress(current.downloaded, current.size) * 100).toInt(), false)
                } else {
                    builder.setProgress(0, 0, true)
                }
            }
            return builder.build()
        }
    }
}
