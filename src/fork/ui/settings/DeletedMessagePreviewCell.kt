package desu.inugram.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import desu.inugram.helpers.archive.DeletedMessagesHelper
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Cells.ChatMessageCell

@SuppressLint("ViewConstructor")
class DeletedMessagePreviewCell(context: Context?, fragment: BaseFragment) :
    MessagesPreviewCell(context, fragment, buildMessages()) {

    private val sampleCell = getChildAt(0) as ChatMessageCell

    init {
        sampleCell.isChat = true
        refresh()
    }

    fun refresh() {
        invalidate()
        if (sampleCell.isAvatarVisible) sampleCell.setAvatar(sampleCell.messageObject)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        drawMessageAvatars(canvas)
    }

    companion object {
        private const val MOCK_USER_ID = 888888L

        private fun buildMessages(): Array<MessageObject> {
            val account = UserConfig.selectedAccount
            val controller = MessagesController.getInstance(account)
            controller.putUser(TLGen_User_user().apply {
                id = MOCK_USER_ID
                first_name = getString(R.string.InuDeletedMarkPreviewSender)
                status = TLGen_UserStatus_userStatusRecently()
            }, true)

            val now = (System.currentTimeMillis() / 1000).toInt()
            val deletedTlMessage = TLRPC.TL_message().apply {
                message = getString(R.string.InuDeletedMarkPreviewText)
                date = now
                dialog_id = -1001234567890L
                flags = 259
                id = 1
                from_id = TLGen_Peer_peerUser().apply { user_id = MOCK_USER_ID }
                peer_id = TLGen_Peer_peerChannel().apply { channel_id = 1234567890L }
                media = TLRPC.TL_messageMediaEmpty()
                out = false
            }

            val msgObj = MessageObject(account, deletedTlMessage, true, false).apply {
                deleted = true
                forceAvatar = true
            }
            DeletedMessagesHelper.markAsPreview(msgObj)
            return arrayOf(msgObj)
        }
    }
}
