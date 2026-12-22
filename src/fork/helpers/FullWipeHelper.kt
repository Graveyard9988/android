package desu.inugram.helpers

import android.app.Application
import android.content.Context
import android.os.Build
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import java.io.File

// entiny: wipes the app's internal files except the login keys and settings; it runs at the next start, before any database, font or native engine opens a file
object FullWipeHelper {
    private const val MARKER = "inu_full_wipe"

    private fun marker(context: Context) = File(context.applicationInfo.dataDir, MARKER)

    @JvmStatic
    fun confirm(fragment: BaseFragment) {
        val activity = fragment.parentActivity ?: return
        val dialog = AlertDialog.Builder(activity)
            .setTitle(LocaleController.getString(R.string.InuFullWipe))
            .setMessage(AndroidUtilities.replaceTags(LocaleController.getString(R.string.InuFullWipeConfirm)))
            .setPositiveButton(LocaleController.getString(R.string.InuFullWipeAction)) { _, _ ->
                if (runCatching { marker(activity).createNewFile() }.getOrDefault(false)) InuUtils.restartApp(activity)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create()
        fragment.showDialog(dialog)
        (dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE) as? android.widget.TextView)
            ?.setTextColor(Theme.getColor(Theme.key_text_RedBold))
    }

    @JvmStatic
    fun runIfRequested(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && Application.getProcessName() != context.packageName) return
        val flag = marker(context)
        if (!flag.isFile || isLink(flag) || !flag.delete()) return
        val data = File(context.applicationInfo.dataDir)
        data.listFiles()?.forEach { entry ->
            when (entry.name) {
                "shared_prefs", "lib" -> {}
                "no_backup" -> if (!isLink(entry)) delete(File(entry, "entiny"))
                "files" -> if (!isLink(entry)) wipeKeepingLogin(entry)
                else -> delete(entry)
            }
        }
        context.externalCacheDirs?.forEach { dir -> if (dir != null && !isLink(dir)) dir.listFiles()?.forEach { delete(it) } }
        context.getExternalFilesDirs(null)?.forEach { dir -> if (dir != null && !isLink(dir)) dir.listFiles()?.forEach { delete(it) } }
    }

    // entiny: the native engine keeps each account's auth keys in tgnet.dat and tgnet.dat.bak, in files/ and files/accountN/
    private fun wipeKeepingLogin(dir: File) {
        dir.listFiles()?.forEach { f ->
            when {
                isLink(f) -> f.delete()
                f.isFile && f.name.startsWith("tgnet") -> {}
                f.isDirectory && f.name.startsWith("account") -> wipeKeepingLogin(f)
                else -> delete(f)
            }
        }
    }

    private fun isLink(f: File): Boolean = try {
        val parent = f.absoluteFile.parentFile
        parent == null || f.canonicalFile != File(parent.canonicalFile, f.name)
    } catch (_: Throwable) {
        true
    }

    // entiny: a symlink is removed itself and never entered
    private fun delete(f: File) {
        try {
            if (!isLink(f) && f.isDirectory) f.listFiles()?.forEach { delete(it) }
            f.delete()
        } catch (_: Throwable) {
        }
    }
}
