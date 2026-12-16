package desu.inugram.helpers.media

import desu.inugram.InuConfig
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.PhotoViewer
import java.io.File

// entiny: videos sent as files carry no video attribute, so stock treats them as plain documents that must finish downloading before an external app opens them. this plays them in the built-in player instead, streaming while they download.
object VideoFileHelper {
    private val EXTENSIONS = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp")

    @JvmStatic
    fun canPlay(message: MessageObject?): Boolean {
        if (message == null || !InuConfig.PLAY_VIDEO_FILES.value) return false
        if (message.id == 0) return false
        // entiny: streaming needs the server copy; a message still sending or from a secret chat plays only once its local file exists
        if ((message.isSending || DialogObject.isEncryptedDialog(message.dialogId)) && !hasLocalFile(message)) return false
        // entiny: messages stock already plays as video (or that are stickers, gifs, round videos) keep their own path
        if (message.isVideo || message.isGif || message.isRoundVideo || message.isAnyKindOfSticker) return false
        val document = message.document ?: return false
        if (document.mime_type?.startsWith("video/") != true) return false
        if (document.attributes.any {
                it is TLRPC.TL_documentAttributeAnimated || it is TLRPC.TL_documentAttributeSticker ||
                    it is TLRPC.TL_documentAttributeCustomEmoji
            }) return false
        val extension = FileLoader.getDocumentFileName(document).substringAfterLast('.', "").lowercase()
        return extension in EXTENSIONS
    }

    private fun hasLocalFile(message: MessageObject): Boolean {
        val owner = message.messageOwner ?: return false
        if (owner.attachPath?.isNotEmpty() == true && File(owner.attachPath).exists()) return true
        return runCatching { FileLoader.getInstance(message.currentAccount).getPathToMessage(owner).exists() }.getOrDefault(false)
    }

    @JvmStatic
    fun play(fragment: BaseFragment, message: MessageObject): Boolean {
        if (fragment !is ChatActivity || !canPlay(message)) return false
        val copy = asVideo(message) ?: return false
        val viewer = PhotoViewer.getInstance()
        viewer.setParentActivity(fragment, fragment.themeDelegate)
        return viewer.openPhoto(arrayListOf(copy), 0, 0L, 0L, 0L, null)
    }

    // entiny: the viewer decides by attribute, so it gets a copy of the same remote file with a streamable video attribute; ids and the file reference stay the same, so the cached file, refreshes and the download state are shared with the original message
    private fun asVideo(message: MessageObject): MessageObject? {
        val source = message.document ?: return null
        val owner = message.messageOwner ?: return null
        val sourceMedia = MessageObject.getMedia(owner) as? TLRPC.TL_messageMediaDocument ?: return null

        val document = TLRPC.TL_document().apply {
            id = source.id
            access_hash = source.access_hash
            file_reference = source.file_reference
            date = source.date
            mime_type = source.mime_type
            size = source.size
            dc_id = source.dc_id
            file_name = source.file_name
            file_name_fixed = source.file_name_fixed
            localPath = source.localPath
            thumbs = source.thumbs
            video_thumbs = source.video_thumbs
            key = source.key
            iv = source.iv
            attributes = ArrayList(source.attributes)
        }
        val attribute = TLRPC.TL_documentAttributeVideo().apply {
            supports_streaming = true
            flags = flags or 2
        }
        document.attributes.add(attribute)

        val media = TLRPC.TL_messageMediaDocument().apply {
            flags = sourceMedia.flags
            this.document = document
        }
        val copy = TLRPC.TL_message().apply {
            id = owner.id
            dialog_id = owner.dialog_id
            peer_id = owner.peer_id
            from_id = owner.from_id
            date = owner.date
            out = owner.out
            unread = false
            this.message = ""
            this.media = media
            attachPath = owner.attachPath
        }
        val result = MessageObject(message.currentAccount, copy, false, true)
        return if (result.isVideo) result else null
    }
}
