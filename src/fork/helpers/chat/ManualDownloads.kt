package desu.inugram.helpers.chat

import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import java.util.Calendar

internal object ManualDownloads {
    private val queues = mutableMapOf<Int, Queue>()
    private val window = Regex("([01][0-9]|2[0-3]):([0-5][0-9])-([01][0-9]|2[0-3]):([0-5][0-9])")

    fun show(page: BaseFragment, selection: List<MessageObject>) {
        val context = page.parentActivity ?: return
        if (!InuConfig.DOWNLOAD_QUEUE.value) return
        val account = page.currentAccount
        val generation = InuHooks.slotGeneration(account)
        val queue = queues[account]?.takeIf { it.generation == generation } ?: Queue(account, generation)
        val files = selection.filter {
            it.currentAccount == account && (it.isDocument || it.isMusic) && it.document != null &&
                !it.shouldEncryptPhotoOrVideo() && it.fileName.isNotEmpty()
        }.associateBy { it.fileName }
        val color = Theme.getColor(Theme.key_dialogTextBlack, page.resourceProvider)
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(20f), 0, AndroidUtilities.dp(20f), 0)
        }
        fun check(label: Int, checked: Boolean) = CheckBox(context).apply {
            text = getString(label)
            setTextColor(color)
            isChecked = checked
            fields.addView(this)
        }
        val wifi = check(R.string.InuQueueWifi, queue.wifi)
        val pause = check(R.string.InuQueuePause, queue.paused)
        val hours = EditText(context).apply {
            hint = getString(R.string.InuQueueHours)
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint, page.resourceProvider))
            setTextColor(color)
            setSingleLine()
            setText(queue.hours)
            fields.addView(this)
        }
        val total = (queue.pending.keys + files.keys).count { it != queue.active }
        AlertDialog.Builder(context, page.resourceProvider)
            .setTitle(getString(R.string.InuQueueFiles) + " ($total)")
            .setMessage(getString(R.string.InuQueueHelp))
            .setView(fields)
            .setNegativeButton(getString(R.string.Cancel), null)
            .setNeutralButton(getString(R.string.Stop)) { _, _ -> queue.clear() }
            .setPositiveButton(getString(R.string.Apply)) { _, _ ->
                if (!InuHooks.isCurrentSlot(account, generation) || !InuConfig.DOWNLOAD_QUEUE.value) return@setPositiveButton
                val spec = hours.text.toString().trim()
                val parts = window.matchEntire(spec)?.groupValues
                if (spec.isNotEmpty() && (parts == null || spec.take(5) == spec.takeLast(5))) {
                    Toast.makeText(context, getString(R.string.InuQueueHours), Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                queue.hours = spec
                queue.start = if (parts == null) 0 else parts[1].toInt() * 60 + parts[2].toInt()
                queue.end = if (parts == null) 1440 else parts[3].toInt() * 60 + parts[4].toInt()
                queue.wifi = wifi.isChecked
                queue.paused = pause.isChecked
                files.forEach { (key, message) -> if (key != queue.active) queue.pending[key] = message }
                queues[account] = queue
                queue.run()
            }
            .show()
    }

    private class Queue(val account: Int, val generation: Long) : Runnable {
        val pending = linkedMapOf<String, MessageObject>()
        var active: String? = null
        var wifi = true
        var paused = false
        var hours = ""
        var start = 0
        var end = 1440

        fun clear() {
            AndroidUtilities.cancelRunOnUIThread(this)
            pending.clear()
            if (queues[account] === this) queues.remove(account)
        }

        override fun run() {
            AndroidUtilities.cancelRunOnUIThread(this)
            if (queues[account] !== this || !InuHooks.isCurrentSlot(account, generation) || !InuConfig.DOWNLOAD_QUEUE.value) {
                clear()
                return
            }
            val loader = FileLoader.getInstance(account)
            if (active?.let { loader.isLoadingFile(it) } == true) {
                AndroidUtilities.runOnUIThread(this, 3000L)
                return
            }
            active = null
            if (pending.isEmpty()) return
            val now = Calendar.getInstance()
            val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            val open = if (start < end) minute in start until end else minute >= start || minute < end
            if (paused || !open || (wifi && !ApplicationLoader.isConnectedToWiFi())) {
                AndroidUtilities.runOnUIThread(this, 30000L)
                return
            }
            val key = pending.keys.first()
            val message = pending.remove(key) ?: return
            val document = message.document
            if (document != null && message.fileName == key && !message.shouldEncryptPhotoOrVideo() &&
                !message.mediaExists && !message.attachPathExists) {
                active = key
                if (!loader.isLoadingFile(key)) loader.loadFile(document, message, FileLoader.PRIORITY_NORMAL, 0)
            }
            AndroidUtilities.runOnUIThread(this, if (active == null) 16L else 3000L)
        }
    }
}
