package desu.inugram.helpers.chat

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesController
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tlgen.*

internal object MessageSearchPager {

    fun searchPage(
        account: Int,
        dialogId: Long,
        offsetId: Int,
        limit: Int,
        logTag: String,
        configure: (TLMethod_messages_search) -> Unit,
        onEnd: () -> Unit,
        onPage: (TLGen_messages_Messages) -> Unit,
    ) {
        val controller = MessagesController.getInstance(account)
        val peer = controller.getInputPeer(dialogId)
        if (peer == null) {
            onEnd()
            return
        }
        val req = TLMethod_messages_search()
        req.peer = peer
        req.q = ""
        req.filter = TLGen_MessagesFilter_inputMessagesFilterEmpty()
        req.offset_id = offsetId
        req.limit = limit
        configure(req)
        ConnectionsManager.getInstance(account).sendRequest(req) { response, error ->
            AndroidUtilities.runOnUIThread {
                if (error != null || response !is TLGen_messages_Messages) {
                    FileLog.e("$logTag: search failed for $dialogId: ${error?.text}")
                    onEnd()
                    return@runOnUIThread
                }
                controller.putUsers(response.users, false)
                controller.putChats(response.chats, false)
                onPage(response)
            }
        }
    }
}
