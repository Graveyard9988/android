package desu.inugram.ui.settings

import android.app.Activity
import android.content.Intent
import desu.inugram.helpers.SharePicker
import desu.inugram.helpers.StickerDownloadHelper
import desu.inugram.helpers.cloud.SettingsArchive
import desu.inugram.helpers.cloud.SettingsBackupHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController.formatString
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MediaController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object BackupFiles {
    private const val REQUEST = 31002

    fun export(fragment: BaseFragment) {
        val activity = fragment.parentActivity ?: return
        // #if PLUGINS
        fragment.showDialog(AlertDialog.Builder(activity, fragment.resourceProvider)
            .setTitle(getString(R.string.InuBackupExport))
            .setMessage(getString(R.string.InuBackupPluginWarning))
            .setPositiveButton(getString(R.string.InuBackupWithPlugins)) { _, _ -> write(fragment, true) }
            .setNeutralButton(getString(R.string.InuBackupSettingsOnly)) { _, _ -> write(fragment, false) }
            .setNegativeButton(getString(R.string.Cancel), null)
            .create())
        // #else
        write(fragment, false)
        // #endif
    }

    private fun write(fragment: BaseFragment, plugins: Boolean) {
        val suffix = if (plugins) SettingsArchive.SUFFIX else SettingsBackupHelper.FILENAME_SUFFIX
        val mime = if (plugins) "application/octet-stream" else "application/json"
        Utilities.globalQueue.postRunnable {
            val date = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
            val file = File(AndroidUtilities.getCacheDir(), "$date$suffix")
            var skipped = false
            val error = runCatching {
                if (plugins) {
                    // #if PLUGINS
                    skipped = !desu.inugram.helpers.plugins.PluginBackup.export(file)
                    // #endif
                } else file.writeText(SettingsBackupHelper.export())
            }.exceptionOrNull()
            if (error != null) file.delete()
            AndroidUtilities.runOnUIThread {
                val activity = fragment.parentActivity ?: return@runOnUIThread
                if (fragment.isFinished) return@runOnUIThread
                if (error != null) {
                    BulletinFactory.of(fragment).createErrorBulletin(
                        formatString(R.string.InuBackupExportError, error.message ?: error.javaClass.simpleName)
                    ).show()
                    return@runOnUIThread
                }
                val title = if (skipped) getString(R.string.InuBackupPythonSkipped) else file.name
                fragment.showDialog(AlertDialog.Builder(activity, fragment.resourceProvider)
                    .setTitle(title)
                    .setItems(arrayOf(getString(R.string.ShareFile), getString(R.string.SaveToDownloads))) { _, which ->
                        if (which == 0) SharePicker.showShareSheet(fragment, file, mime)
                        else if (StickerDownloadHelper.ensureStoragePermission(activity)) {
                            MediaController.saveFile(file.absolutePath, activity, 2, file.name, mime) {
                                BulletinFactory.global().createDownloadBulletin(BulletinFactory.FileType.UNKNOWN, 1, fragment.resourceProvider).show()
                            }
                        }
                    }.create())
            }
        }
    }

    fun pick(fragment: BaseFragment) = pickDocument(fragment, REQUEST)

    fun pickDocument(fragment: BaseFragment, request: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            fragment.startActivityForResult(intent, request)
        } catch (e: Exception) {
            BulletinFactory.of(fragment).createErrorBulletin(e.message.orEmpty()).show()
        }
    }

    fun onResult(fragment: BaseFragment, request: Int, result: Int, data: Intent?) {
        if (request != REQUEST || result != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val resolver = fragment.parentActivity?.contentResolver ?: return
        SettingsBackupHelper.startImport(fragment) { resolver.openInputStream(uri) }
    }
}
