package desu.inugram.callrec

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import java.io.File

object CallSavedNotice : BroadcastReceiver() {
    private const val CHANNEL_ID = "inu_call_recording"
    private const val ACTION_SAVED_MESSAGES = "desu.inugram.CALL_REC_SEND_SAVED"
    private const val EXTRA_PATH = "path"
    private const val EXTRA_ID = "id"
    private const val EXTRA_ACCOUNT = "account"
    private var nextId = 0x1e90
    private var registered = false

    fun post(file: File, title: String, durationMs: Long, account: Int) {
        val context = ApplicationLoader.applicationContext
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, LocaleController.getString(R.string.InuCallRecordings), NotificationManager.IMPORTANCE_LOW)
                )
            }
            register(context)
            val id = nextId++
            val mime = CallRecordingStorage.mimeOf(file)
            val uri = FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", file)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val grant = Intent.FLAG_GRANT_READ_URI_PERMISSION
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(grant or Intent.FLAG_ACTIVITY_NEW_TASK)
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(grant)
            // entiny: without ClipData the chosen app may not receive the read grant for the file
            send.clipData = ClipData.newRawUri("", uri)
            val chooser = Intent.createChooser(send, file.name).addFlags(grant or Intent.FLAG_ACTIVITY_NEW_TASK)
            val saved = Intent(ACTION_SAVED_MESSAGES).setPackage(context.packageName).putExtra(EXTRA_PATH, file.absolutePath).putExtra(EXTRA_ID, id).putExtra(EXTRA_ACCOUNT, account)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(LocaleController.getString(R.string.InuCallRecSaved))
                .setContentText(title + " · " + AndroidUtilities.formatShortDuration((durationMs / 1000).toInt()))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(PendingIntent.getActivity(context, id * 4, view, flags))
                .addAction(0, LocaleController.getString(R.string.InuCallRecShare), PendingIntent.getActivity(context, id * 4 + 1, chooser, flags))
                .addAction(0, LocaleController.getString(R.string.InuCallRecSendToSaved), PendingIntent.getBroadcast(context, id * 4 + 2, saved, flags))
                .build()
            manager.notify(id, notification)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    // entiny: the Saved Messages action is a runtime receiver, so it only works while the app process is alive
    private fun register(context: Context) {
        if (registered) return
        ContextCompat.registerReceiver(context, this, IntentFilter(ACTION_SAVED_MESSAGES), ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
    }

    override fun onReceive(context: Context, intent: Intent) {
        val file = File(intent.getStringExtra(EXTRA_PATH) ?: return)
        val inFolder = try {
            file.canonicalFile.parentFile == CallRecordingStorage.directory.canonicalFile
        } catch (e: Exception) {
            false
        }
        if (!inFolder || !file.isFile) return
        CallRecordingActions.sendToSavedMessages(file, CallRecordingStorage.mimeOf(file), intent.getIntExtra(EXTRA_ACCOUNT, UserConfig.selectedAccount))
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(intent.getIntExtra(EXTRA_ID, 0))
    }
}
