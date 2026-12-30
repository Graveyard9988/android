package desu.inugram.helpers.chat.export

import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tlgen.*

internal object ExportPeers {
    internal fun peerId(peer: TLGen_Peer): Long = when (peer) {
        is TLGen_Peer_peerUser -> peer.user_id
        is TLGen_Peer_peerChat -> peer.chat_id
        is TLGen_Peer_peerChannel -> peer.channel_id
        else -> 0
    }

    internal fun displayName(controller: MessagesController, peer: TLGen_Peer): String {
        return when (peer) {
            is TLGen_Peer_peerUser -> {
                val user = controller.getUser(peer.user_id)
                if (user != null && !UserObject.isDeleted(user)) UserObject.getUserName(user)
                else LocaleController.getString(R.string.HiddenName)
            }
            is TLGen_Peer_peerChat, is TLGen_Peer_peerChannel -> {
                val id = peerId(peer)
                controller.getChat(id)?.title ?: "ID $id"
            }
            else -> "ID ${peerId(peer)}"
        }
    }

    internal fun dialogTitle(controller: MessagesController, dialogId: Long): String {
        if (dialogId > 0) {
            val user = controller.getUser(dialogId)
            if (user != null) return UserObject.getUserName(user)
        } else {
            controller.getChat(-dialogId)?.title?.let { return it }
        }
        return dialogId.toString()
    }
}
