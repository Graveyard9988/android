package desu.inugram.helpers.update

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessageObject
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

object BuildVariantSwitch {
    fun start(fragment: BaseFragment) {
        val context = fragment.parentActivity ?: return
        val account = UserConfig.selectedAccount
        val loader = FileLoader.getInstance(account)
        val notifications = NotificationCenter.getInstance(account)
        val dialog = AlertDialog(context, AlertDialog.ALERT_TYPE_LOADING).apply {
            setMessage(getString(R.string.InuSwitchPreparing))
            setCancelable(true)
        }
        var downloading: UpdateHelper.VariantApk? = null
        fun install(apk: UpdateHelper.VariantApk) {
            val activity = fragment.parentActivity ?: return
            val file = loader.getPathToAttach(apk.document, true) ?: return
            if (ApkInstaller.hasBrokenPackageInstaller()) {
                AndroidUtilities.openForView(apk.document, false, activity)
            } else {
                ApkInstaller.installFromFile(activity, file)
            }
        }
        val listener = NotificationCenter.NotificationCenterDelegate { id, _, args ->
            val apk = downloading ?: return@NotificationCenterDelegate
            if (args.firstOrNull() != FileLoader.getAttachFileName(apk.document)) return@NotificationCenterDelegate
            if (id == NotificationCenter.fileLoadProgressChanged) {
                val loaded = args.getOrNull(1) as? Long ?: return@NotificationCenterDelegate
                val total = args.getOrNull(2) as? Long ?: return@NotificationCenterDelegate
                if (total > 0) dialog.setProgress((loaded * 100 / total).toInt())
                return@NotificationCenterDelegate
            }
            downloading = null
            dialog.dismiss()
            if (id == NotificationCenter.fileLoaded) {
                install(apk)
            } else {
                BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.InuSwitchDownloadFailed)).show()
            }
        }
        val shown = fragment.showDialog(dialog) {
            notifications.removeObserver(listener, NotificationCenter.fileLoadProgressChanged)
            notifications.removeObserver(listener, NotificationCenter.fileLoaded)
            notifications.removeObserver(listener, NotificationCenter.fileLoadFailed)
            downloading?.let { loader.cancelLoadFile(it.document) }
            downloading = null
        }
        if (shown == null) return
        dialog.setCanceledOnTouchOutside(false)
        UpdateHelper.findOtherVariant(account) { apk ->
            if (!dialog.isShowing) return@findOtherVariant
            if (apk == null) {
                dialog.dismiss()
                BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.InuSwitchUnavailable)).show()
            } else if (loader.getPathToAttach(apk.document, true)?.exists() == true) {
                dialog.dismiss()
                install(apk)
            } else {
                downloading = apk
                dialog.setMessage(getString(R.string.InuSwitchDownloading))
                notifications.addObserver(listener, NotificationCenter.fileLoadProgressChanged)
                notifications.addObserver(listener, NotificationCenter.fileLoaded)
                notifications.addObserver(listener, NotificationCenter.fileLoadFailed)
                loader.loadFile(apk.document, MessageObject(account, apk.message, false, false), FileLoader.PRIORITY_NORMAL, 1)
            }
        }
    }
}
