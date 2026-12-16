package desu.inugram.helpers.media

import android.net.Uri
import android.widget.EditText
import android.widget.LinearLayout
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper.SendingMediaInfo
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.LaunchActivity
import java.io.File
import java.util.function.Consumer

object DocumentRename {
    class Names {
        private val edits = mutableMapOf<String, ArrayDeque<String>>()

        fun add(key: String, name: String) {
            edits.getOrPut(key) { ArrayDeque() }.addLast(name)
        }

        fun take(path: String?, uri: Uri?): String? =
            edits[uri?.toString() ?: path ?: ""]?.removeFirstOrNull()?.ifEmpty { null }
    }

    @JvmStatic
    fun prompt(enabled: Boolean, paths: List<String>?, uris: List<Uri>?, media: List<SendingMediaInfo>?, send: Consumer<Names>) {
        val names = Names()
        if (!enabled || !InuConfig.RENAME_DOCUMENTS.getValue()) {
            send.accept(names)
            return
        }
        Utilities.globalQueue.postRunnable {
            val files = mutableListOf<Pair<String, String>>()
            fun collect(path: String?, uri: Uri?) {
                val key = uri?.toString() ?: path ?: return
                val name = path?.let { File(it).name }
                    ?: runCatching { MediaController.getFileName(uri) }.getOrNull().orEmpty()
                files.add(key to name)
            }
            paths?.forEach { collect(it, null) }
            uris?.forEach { collect(null, it) }
            media?.filterNot { it.isLivePhoto }?.forEach { collect(it.path, it.uri) }
            AndroidUtilities.runOnUIThread {
                val activity = LaunchActivity.getLastFragment()?.parentActivity
                if (activity == null || activity.isFinishing || activity.isDestroyed || files.isEmpty()) {
                    send.accept(names)
                    return@runOnUIThread
                }
                val layout = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    val margin = AndroidUtilities.dp(24f)
                    setPadding(margin, 0, margin, 0)
                }
                val fields = files.map { (_, name) ->
                    EditText(activity).apply {
                        setSingleLine()
                        setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
                        setText(name)
                        setSelection(0, name.lastIndexOf('.').takeIf { it > 0 } ?: name.length)
                        layout.addView(this)
                    }
                }
                AlertDialog.Builder(activity)
                    .setTitle(LocaleController.getString(R.string.InuRenameDocuments))
                    .setView(layout)
                    .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                    .setPositiveButton(LocaleController.getString(R.string.Send)) { _, _ ->
                        files.forEachIndexed { index, (key, original) ->
                            val name = FileLoader.fixFileName(fields[index].text.toString().replace("\u0000", ""))
                            names.add(key, name.takeUnless { it == original || it == "." || it == ".." }.orEmpty())
                        }
                        send.accept(names)
                    }
                    .show()
            }
        }
    }
}
