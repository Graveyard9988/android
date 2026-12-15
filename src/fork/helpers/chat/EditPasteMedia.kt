package desu.inugram.helpers.chat

import org.telegram.messenger.MessageObject

object EditPasteMedia {
    @JvmStatic
    fun canAttach(message: MessageObject) = message.canEditMedia() &&
        !(message.hasValidGroupId() && (message.isMusic || message.isDocument))

    @JvmStatic
    fun hidden(message: MessageObject) = message.messageOwner?.media?.spoiler == true

    @JvmStatic
    fun extension(message: MessageObject, mime: String) = when {
        mime.equals("image/png", true) -> "png"
        mime.equals("image/gif", true) && !message.hasValidGroupId() && !hidden(message) -> "gif"
        else -> "jpg"
    }
}
