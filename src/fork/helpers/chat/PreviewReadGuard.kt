package desu.inugram.helpers.chat

import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessageObject
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity

object PreviewReadGuard {
    @JvmStatic
    fun protects(message: MessageObject): Boolean {
        if (!message.isVoice && !message.isRoundVideo) return false
        if (message.isVoiceOnce || message.isRoundOnce || message.isSecretMedia() ||
            message.messageOwner.ttl != 0 || (message.messageOwner.media?.ttl_seconds ?: 0) != 0 ||
            DialogObject.isEncryptedDialog(message.dialogId)
        ) return false
        val chat = LaunchActivity.getLastFragment() as? ChatActivity ?: return false
        return chat.isInPreviewMode && !chat.isFinished && chat.currentAccount == message.currentAccount &&
            chat.dialogId == message.dialogId
    }
}
