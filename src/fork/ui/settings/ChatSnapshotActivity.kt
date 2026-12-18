package desu.inugram.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.Toast
import desu.inugram.helpers.archive.ChatBackupDocuments
import desu.inugram.helpers.archive.ChatLibrary
import java.io.File
import java.util.Date
import kotlin.concurrent.thread
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

internal class ChatSnapshotActivity(
    private val owner: Long, private val folder: File, private val chat: Long? = null,
    private val label: String = Date(folder.lastModified()).toString(),
) : SettingsPageActivity() {
    private var offset = 0
    private var query = ""
    @Volatile private var version = 0
    private var rows = emptyList<ChatLibrary.Item>()
    private var pending: File? = null

    override fun getTitle() = label

    override fun createView(context: Context): View = super.createView(context).also {
        addSearch(trim = true) {
            query = it
            offset = 0
            load()
        }
        load()
    }

    private fun load() {
        val token = ++version
        val term = query
        val start = offset
        Utilities.searchQueue.postRunnable {
            if (token != version) return@postRunnable
            val result = runCatching { ChatLibrary.page(folder, chat, term, start) }
            AndroidUtilities.runOnUIThread {
                if (token != version || isFinished || userConfig.clientUserId != owner) return@runOnUIThread
                if (result.isFailure) Toast.makeText(ApplicationLoader.applicationContext, R.string.ErrorOccurred, Toast.LENGTH_SHORT).show()
                rows = result.getOrDefault(emptyList())
                listView?.adapter?.update(false)
                listView?.scrollToPosition(0)
            }
        }
    }

    private fun header(row: ChatLibrary.Item): String {
        val mark = when (row.kind) {
            1 -> getString(R.string.InuCacheDeletedCategory)
            2 -> getString(R.string.InuEditHistory)
            else -> ""
        }
        return "$mark #${row.id} · ${row.title} · ${Date(row.stamp * 1000)}"
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        if (chat == null) items.add(UItem.asButton(1, R.drawable.msg_delete, getString(R.string.Delete)).red())
        if (offset > 0) items.add(UItem.asButton(2, 0, "← ${offset - 49}–$offset"))
        for ((i, row) in rows.take(50).withIndex()) {
            if (chat == null) items.add(UItem.asButton(i + 10, R.drawable.msg2_chats_add, row.title, row.id.toString()))
            else items.add(mkTwoLineEntry(i + 10, if (row.file != null) R.drawable.msg_download else 0,
                header(row), row.textPreview()))
        }
        if (rows.size > 50) items.add(UItem.asButton(3, 0, "${offset + 51} →"))
    }

    private fun ChatLibrary.Item.textPreview() = (if (file != null) "📎 $name " else "") + body.take(256)

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val ctx = parentActivity ?: return
        if (userConfig.clientUserId != owner) return
        when (item.id) {
            1 -> showDialog(AlertDialog.Builder(ctx).setTitle(getString(R.string.Delete)).setMessage(label)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Delete)) { _, _ ->
                    thread {
                        val ok = folder.deleteRecursively()
                        AndroidUtilities.runOnUIThread {
                            if (ok && !isFinished) finishFragment()
                            else if (!ok) Toast.makeText(ctx, R.string.ErrorOccurred, Toast.LENGTH_LONG).show()
                        }
                    }
                }.create())
            2, 3 -> {
                offset = (offset + if (item.id == 2) -50 else 50).coerceAtLeast(0)
                load()
            }
            else -> {
                val row = rows.getOrNull(item.id - 10) ?: return
                if (chat == null) {
                    presentFragment(ChatSnapshotActivity(owner, folder, row.id, row.title))
                    return
                }
                val dialog = AlertDialog.Builder(ctx).setTitle(header(row)).setMessage(row.body + "\n" + row.name)
                    .setNegativeButton(getString(R.string.Cancel), null)
                val file = row.file
                if (file != null) dialog.setPositiveButton(getString(R.string.SaveToDownloads)) { _, _ ->
                    pending = file
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, row.name.replace(Regex("[^\\p{L}\\p{N}_. -]"), "_").take(120).ifBlank { "file" })
                    }
                    runCatching { startActivityForResult(intent, 4932) }.onFailure {
                        pending = null
                        Toast.makeText(ctx, R.string.ErrorOccurred, Toast.LENGTH_SHORT).show()
                    }
                }
                showDialog(dialog.create())
            }
        }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != 4932) return super.onActivityResultFragment(requestCode, resultCode, data)
        val file = pending ?: return
        pending = null
        val uri = data?.data ?: return
        if (resultCode != Activity.RESULT_OK || uri.scheme != "content" || userConfig.clientUserId != owner) return
        val ctx = ApplicationLoader.applicationContext
        thread {
            val ok = runCatching {
                file.inputStream().use { input ->
                    ChatBackupDocuments.openNew { ctx.contentResolver.openOutputStream(uri, it) }.use {
                        check(input.copyTo(it) == file.length())
                    }
                }
            }.isSuccess
            AndroidUtilities.runOnUIThread {
                Toast.makeText(ctx, if (ok) R.string.Done else R.string.ErrorOccurred, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
