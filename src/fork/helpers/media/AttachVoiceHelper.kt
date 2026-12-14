package desu.inugram.helpers.media

import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity
import java.io.File

object AttachVoiceHelper {
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr", "wma", "3gp", "mka", "weba")
    private var bypass = false

    @JvmStatic
    fun isAudio(path: String?): Boolean =
        path != null && path.startsWith("/") && AUDIO_EXT.contains(path.substringAfterLast('.', "").lowercase()) && File(path).exists()

    @JvmStatic
    fun interceptMusic(chat: ChatActivity, audios: ArrayList<MessageObject>?, scheduleDate: Int, send: Runnable): Boolean {
        if (bypass || audios?.size != 1 || scheduleDate != 0) return false
        val path = VoiceNoteHelper.sourcePath(audios[0]) ?: return false
        return prompt(chat, path, send)
    }

    // entiny: the chooser runs before the stock send; picking "as file" replays the stock call with the chooser bypassed
    @JvmStatic
    fun prompt(chat: ChatActivity, path: String, sendAsFile: Runnable): Boolean {
        if (!InuConfig.SEND_AS_VOICE.value || chat.editingMessageObject != null || !isAudio(path)) return false
        val context = chat.parentActivity ?: return false
        val dialogId = chat.dialogId
        val account = chat.currentAccount
        val canOnce = VoiceNoteHelper.canSendOnce(account, dialogId)
        val labels = ArrayList<CharSequence>()
        val codes = ArrayList<Int>()
        fun add(code: Int, text: Int) { codes.add(code); labels.add(LocaleController.getString(text)) }
        add(0, R.string.InuAttachVoiceFile)
        add(1, R.string.InuAttachVoiceNote)
        if (canOnce) add(2, R.string.InuAttachVoiceOnce)
        add(3, R.string.InuAttachVoiceEdit)
        AlertDialog.Builder(context, chat.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuAttachVoiceTitle))
            .setItems(labels.toTypedArray()) { _, which ->
                val reply = chat.replyingMessageObject
                when (codes[which]) {
                    0 -> {
                        bypass = true
                        try { sendAsFile.run() } finally { bypass = false }
                    }
                    1, 2 -> VoiceNoteHelper.run(chat, path, 0, 0, 1f) { result ->
                        VoiceNoteHelper.send(account, dialogId, result, reply, once = codes[which] == 2)
                        if (reply != null) chat.hideFieldPanel(true)
                    }
                    else -> VoiceNoteHelper.prompt(chat, path, dialogId, reply)
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
        // entiny: same as the dress card — the attach sheet would otherwise sit over the chat and swallow the send
        chat.chatAttachAlert?.let { if (it.isShowing) it.dismiss() }
        return true
    }

    @JvmStatic
    fun isBypassed(): Boolean = bypass
}
