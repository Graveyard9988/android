package desu.inugram.helpers.media

import android.net.Uri
import android.text.InputFilter
import android.widget.LinearLayout
import desu.inugram.InuConfig
import java.io.File
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper.SendingMediaInfo
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.EditTextBoldCursor
import org.telegram.ui.LaunchActivity

object DocumentRenameHelper {
    fun interface Send {
        fun run(names: Map<String, String>)
    }

    @JvmStatic
    fun prepare(paths: List<String>?, uris: List<Uri>?, media: List<SendingMediaInfo>?, eligible: Boolean, send: Send) {
        if (!eligible || !InuConfig.RENAME_DOCUMENTS.value) return send.run(emptyMap())
        val sources = linkedMapOf<String, Uri?>()
        paths?.forEach { sources[it] = null }
        uris?.forEach { sources[it.toString()] = it }
        media?.forEach { item ->
            if (!item.isVideo && !item.isLivePhoto) {
                val path = item.path
                if (path != null) sources[path] = null
                else item.uri?.let { sources[it.toString()] = it }
            }
        }
        if (sources.isEmpty()) return send.run(emptyMap())
        AndroidUtilities.runOnUIThread {
            val fragment = LaunchActivity.getLastFragment() ?: return@runOnUIThread send.run(emptyMap())
            val context = fragment.parentActivity ?: return@runOnUIThread send.run(emptyMap())
            val theme = fragment.resourceProvider
            Utilities.globalQueue.postRunnable {
                val names = sources.mapValues { (path, uri) ->
                    if (uri == null) File(path).name else runCatching { MediaController.getFileName(uri) }.getOrNull().orEmpty()
                }
                AndroidUtilities.runOnUIThread show@{
                    if (fragment !== LaunchActivity.getLastFragment() || fragment.parentActivity !== context ||
                        context.isFinishing || context.isDestroyed
                    ) return@show send.run(emptyMap())
                    val container = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        val pad = AndroidUtilities.dp(24f)
                        setPadding(pad, 0, pad, 0)
                    }
                    val fields = names.mapValues { (_, name) ->
                        EditTextBoldCursor(context).apply {
                            setSingleLine(true)
                            setTextColor(Theme.getColor(Theme.key_dialogTextBlack, theme))
                            setCursorColor(Theme.getColor(Theme.key_dialogInputFieldActivated, theme))
                            hint = name
                            setText(name)
                            setSelection(0, name.lastIndexOf('.').takeIf { it > 0 } ?: name.length)
                            filters = arrayOf(InputFilter.LengthFilter(255))
                            container.addView(this)
                        }
                    }
                    val dialog = AlertDialog.Builder(context, theme)
                        .setTitle(LocaleController.getString(R.string.InuRenameDocuments))
                        .setView(container)
                        .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                        .setPositiveButton(LocaleController.getString(R.string.Send)) { _, _ ->
                            val overrides = fields.mapValues { (_, field) -> FileLoader.fixFileName(field.text.toString()) }
                                .filter { (key, value) -> value.isNotBlank() && value != "." && value != ".." && value != names[key] }
                            send.run(overrides)
                        }.create()
                    if (fragment.showDialog(dialog) == null) send.run(emptyMap())
                }
            }
        }
    }
}
