package desu.inugram.helpers.update

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import desu.inugram.helpers.NotificationsHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.messenger.XiaomiUtilities
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AlertsCreator
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RLottieImageView
import org.telegram.ui.LaunchActivity
import java.io.File

object ApkInstaller {
    private const val ACTION = "desu.inugram.helpers.update.ApkInstaller.STATUS"

    fun dismissInstalledNotification() {
        NotificationManagerCompat.from(ApplicationLoader.applicationContext)
            .cancel(UpdateReceiver.NOTIFICATION_ID)
    }

    @SuppressLint("StaticFieldLeak")
    @Volatile
    private var dialog: AlertDialog? = null

    fun installUpdate(activity: Activity, document: TLRPC.Document) {
        val apk = FileLoader.getInstance(UserConfig.selectedAccount).getPathToAttach(document, true) ?: return
        if (!apk.isFile || apk.length() == 0L || (document.size > 0 && apk.length() != document.size)) {
            AlertsCreator.createSimpleAlert(activity, LocaleController.getString(R.string.ErrorOccurred)).show()
            return
        }
        if (hasBrokenPackageInstaller()) {
            AndroidUtilities.openForView(document, false, activity)
            return
        }
        installFromFile(activity, apk)
    }

    fun installFromFile(activity: Activity, apk: File) {
        if (!apk.exists()) return
        if (dialog?.isShowing == true) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            AlertsCreator.createApkRestrictedDialog(activity, null).show()
            return
        }

        val progressBar = buildProgressBar(activity)
        val progressDialog = buildProgressDialog(activity, progressBar)
        dialog = progressDialog
        progressDialog.show()

        Utilities.globalQueue.postRunnable {
            val result = runCatching {
                commitSession(activity, apk, progressBar) {
                    if (dialog === progressDialog) dialog = null
                    progressDialog.dismiss()
                }
            }
            result.onFailure { err ->
                FileLog.e(err)
                AndroidUtilities.runOnUIThread {
                    if (dialog !== progressDialog) return@runOnUIThread
                    dialog = null
                    progressDialog.dismiss()
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        AlertsCreator.createSimpleAlert(
                            activity,
                            LocaleController.getString(R.string.ErrorOccurred) + "\n" + (err.localizedMessage ?: ""),
                        ).show()
                    }
                }
            }
        }
    }

    private fun commitSession(activity: Activity, apk: File, progressBar: ProgressBar, onDone: Runnable) {
        val size = apk.length()
        require(apk.isFile && size > 0)
        val context = activity.applicationContext
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(size)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        val receiver = InstallReceiver(context, sessionId, progressBar, onDone)
        var committed = false
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0, size).use { out ->
                    apk.inputStream().use { input -> check(input.copyTo(out) == size) }
                    session.fsync(out)
                }
                val action = "$ACTION.$sessionId"
                val intent = Intent(action).setPackage(context.packageName)
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getBroadcast(context, sessionId, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
                receiver.register(action)
                session.commit(pending.intentSender)
                committed = true
            }
        } finally {
            if (!committed) {
                receiver.dispose()
                runCatching { installer.abandonSession(sessionId) }
            }
        }
    }

    // entiny: fallback to Intent.ACTION_VIEW on MIUI because PackageInstaller.commit() broadcast never fires
    fun hasBrokenPackageInstaller(): Boolean = XiaomiUtilities.isMIUI()

    private fun buildProgressBar(context: Context): ProgressBar {
        val accent = ColorStateList.valueOf(Theme.getColor(Theme.key_dialogLineProgress))
        return ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1000
            progressTintList = accent
            indeterminateTintList = accent
            progressBackgroundTintList =
                ColorStateList.valueOf(Theme.getColor(Theme.key_dialogLineProgressBackground))
        }
    }

    private fun buildProgressDialog(context: Context, progressBar: ProgressBar): AlertDialog {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat(),
                Gravity.TOP or Gravity.LEFT, 4f, 4f, 4f, 4f,
            )
        }
        val image = RLottieImageView(context).apply {
            setAutoRepeat(true)
            setAnimation(R.raw.db_migration_placeholder, 160, 160)
            playAnimation()
        }
        container.addView(
            image,
            LayoutHelper.createLinear(160, 160, Gravity.CENTER_HORIZONTAL or Gravity.TOP, 17, 24, 17, 0),
        )
        val title = TextView(context).apply {
            typeface = AndroidUtilities.bold()
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            text = LocaleController.getString(R.string.InuUpdateInstalling)
        }
        container.addView(
            title,
            LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.TOP, 17, 20, 17, 0,
            ),
        )
        val subtitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            setTextColor(Theme.getColor(Theme.key_dialogTextGray))
            text = LocaleController.getString(
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Build.VERSION.SDK_INT >= 37 || Settings.canDrawOverlays(context)) {
                    R.string.InuUpdateInstallingHint
                } else {
                    R.string.InuUpdateInstallingNotificationHint
                }
            )
        }
        container.addView(
            subtitle,
            LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.TOP, 17, 4, 17, 14,
            ),
        )
        container.addView(
            progressBar,
            LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.TOP, 21, 0, 21, 24,
            ),
        )
        val builder = AlertDialog.Builder(context)
        builder.setView(container)
        return builder.create().apply {
            setCanceledOnTouchOutside(false)
            setCancelable(false)
        }
    }

    private class InstallReceiver(
        private val context: Context,
        private val sessionId: Int,
        private val progressBar: ProgressBar,
        private val onDone: Runnable,
    ) : BroadcastReceiver() {
        private val pendingUpdate = SharedConfig.pendingAppUpdate
        private val installer = context.packageManager.packageInstaller
        private val handler = Handler(Looper.getMainLooper())
        private val timeout = Runnable {
            dispose()
            onDone.run()
            showInstallError(PackageInstaller.STATUS_FAILURE)
        }
        private val progress = object : PackageInstaller.SessionCallback() {
            override fun onCreated(id: Int) = Unit
            override fun onBadgingChanged(id: Int) = Unit
            override fun onActiveChanged(id: Int, active: Boolean) = Unit
            override fun onFinished(id: Int, success: Boolean) = Unit

            override fun onProgressChanged(id: Int, value: Float) {
                if (id != sessionId) return
                progressBar.isIndeterminate = false
                progressBar.progress = (value.coerceIn(0f, 1f) * progressBar.max).toInt()
            }
        }

        fun register(action: String) {
            ContextCompat.registerReceiver(context, this, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            runCatching { installer.registerSessionCallback(progress, handler) }
            handler.postDelayed(timeout, 5 * 60_000L)
        }

        fun dispose() {
            handler.removeCallbacks(timeout)
            runCatching { installer.unregisterSessionCallback(progress) }
            runCatching { context.unregisterReceiver(this) }
        }

        override fun onReceive(c: Context, i: Intent) {
            if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, sessionId) != sessionId) return
            val status = i.getIntExtra(
                PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE_INVALID,
            )
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                @Suppress("DEPRECATION")
                val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                val launcher = LaunchActivity.instance ?: context
                if (confirm != null && runCatching {
                        launcher.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.isSuccess
                ) {
                    handler.removeCallbacks(timeout)
                    handler.postDelayed(timeout, 30 * 60_000L)
                    return
                }
                runCatching { installer.abandonSession(sessionId) }
            }
            dispose()
            onDone.run()
            when (status) {
                PackageInstaller.STATUS_SUCCESS -> {
                    if (SharedConfig.pendingAppUpdate === pendingUpdate) UpdateHelper.clearPending()
                }
                PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
                else -> showInstallError(status)
            }
        }

        private fun showInstallError(status: Int) {
            val launch = LaunchActivity.instance ?: return
            AndroidUtilities.runOnUIThread {
                launch.showBulletin { factory ->
                    factory.createErrorBulletin(
                        LocaleController.formatString(R.string.InuUpdateFailedToInstall, status),
                    )
                }
            }
        }
    }

    class UpdateReceiver : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            // android 17+ relaunches a running app by itself after update
            if (Build.VERSION.SDK_INT >= 37) return
            val pkg = context.packageName
            if (pkg != context.packageManager.getInstallerPackageName(pkg)) return

            val launch = Intent(context, LaunchActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(context)) {
                context.startActivity(launch)
                return
            }

            val nm = NotificationManagerCompat.from(context)
            nm.createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName(LocaleController.getString(R.string.InuUpdateNotificationChannel))
                    .setLightsEnabled(false)
                    .setVibrationEnabled(false)
                    .setSound(null, null)
                    .build(),
            )
            val pi = PendingIntent.getActivity(
                context, 0, launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            if (ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                nm.notify(
                    NOTIFICATION_ID,
                    NotificationCompat.Builder(context, CHANNEL_ID)
                        .setSmallIcon(NotificationsHelper.smallIconRes())
                        .setShowWhen(false)
                        .setContentText(LocaleController.getString(R.string.InuUpdateInstalledNotification))
                        .setCategory(NotificationCompat.CATEGORY_STATUS)
                        .setContentIntent(pi)
                        .setAutoCancel(true)
                        .build(),
                )
            }
        }

        companion object {
            private const val CHANNEL_ID = "inu_updated"
            const val NOTIFICATION_ID = 1337
        }
    }
}
