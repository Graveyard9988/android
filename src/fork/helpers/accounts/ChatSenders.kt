package desu.inugram.helpers.accounts

import android.os.Bundle
import android.text.TextUtils
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.chat.ForumTopicsVisibility
import desu.inugram.helpers.dialogs.AccountOrderHelper
import desu.inugram.helpers.security.ParanoiaHelper
import desu.inugram.helpers.security.PasscodeHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.Forum.ForumUtilities
import org.telegram.ui.Components.SenderSelectPopup
import java.lang.ref.WeakReference
import java.util.WeakHashMap

object ChatSenders {
    private class AccountRow(val account: Int, val userId: Long)
    // Generated peers are final. Only synthetic menu entries carry local account metadata.
    private val accounts = WeakHashMap<TLGen_SendAsPeer, AccountRow>()

    private class Visit(source: ChatActivity, val userId: Long, val firstId: Int, var reply: MessageObject?) {
        val origin = WeakReference(source)
        val originUserId = source.userConfig.clientUserId
    }

    private val pending = WeakHashMap<ChatActivity, Any>()
    private val visits = WeakHashMap<ChatActivity, Visit>()

    private fun visible(account: Int, dialog: Long, topic: Long): Boolean =
        UserConfig.getInstance(account).isClientActivated && !PasscodeHelper.isAccountHidden(account) &&
            !ParanoiaHelper.isHidden(account, dialog) &&
            (topic == 0L || topic.toInt() !in ForumTopicsVisibility.hidden(account, -dialog))

    private fun eligible(owner: ChatActivity, slot: Int): TLGen_User? {
        val dialog = owner.dialogId
        if (slot == owner.currentAccount || !visible(slot, dialog, owner.topicId)) return null
        val user = UserConfig.getInstance(slot).currentUser ?: return null
        if (user.bot || user.deleted || ConnectionsManager.getInstance(slot).isTestBackend != owner.connectionsManager.isTestBackend) return null
        val controller = MessagesController.getInstance(slot)
        val chat = controller.getChat(-dialog) ?: return null
        val defaultSender = controller.getChatFull(chat.id)?.default_send_as
        if (defaultSender != null && defaultSender.user_id != user.id ||
            defaultSender == null && chat.admin_rights?.anonymous == true) return null
        if (chat.min || ChatObject.isNotInChat(chat) || ChatObject.isChannelAndNotMegaGroup(chat) ||
            ChatObject.isMonoForum(chat) || !ChatObject.canWriteToChat(chat) || !ChatObject.canSendMessages(chat) ||
            !(ChatObject.canSendPlain(chat) || ChatObject.canSendAnyMedia(chat))) return null
        if (owner.topicId != 0L) {
            val topic = controller.topicsController.findTopic(chat.id, owner.topicId) ?: return null
            if (topic.topicStartMessage == null || (topic.closed && !ChatObject.canManageTopics(chat))) return null
        }
        return user
    }

    // A popup can pause the fragment while its chat is still visible and on top.
    private fun active(owner: ChatActivity): Boolean =
        owner.isLastFragment && !owner.isFinished && owner.fragmentView?.isShown == true &&
            !ApplicationLoader.mainInterfacePaused && !SharedConfig.appLocked && !SharedConfig.isWaitingForPasscodeEnter

    private fun enabled(owner: ChatActivity): Boolean {
        if (!InuConfig.MULTI_ACCOUNT_SEND_AS.value || owner.chatMode != ChatActivity.MODE_DEFAULT ||
            owner.dialogId >= 0 || owner.isThreadChat && !owner.isTopic) return false
        val chat = owner.currentChat ?: return false
        return !ChatObject.isChannelAndNotMegaGroup(chat) && !ChatObject.isMonoForum(chat) &&
            visible(owner.currentAccount, owner.dialogId, owner.topicId)
    }

    @JvmStatic
    fun choices(owner: ChatActivity, original: TLGen_channels_SendAsPeers?): TLGen_channels_SendAsPeers? {
        if (!enabled(owner)) return original
        val slots = (0 until UserConfig.MAX_ACCOUNT_COUNT).filterTo(ArrayList()) { eligible(owner, it) != null }
        if (slots.isEmpty()) return original
        AccountOrderHelper.sort(slots)
        val menu = TLGen_channels_SendAsPeers()
        if (original != null) menu.peers.addAll(original.peers)
        if (menu.peers.isEmpty()) {
            menu.peers.add(TLGen_SendAsPeer().apply {
                peer = TLGen_Peer_peerUser().apply { user_id = owner.userConfig.clientUserId }
            })
        }
        var position = 1
        for (slot in slots) {
            val targetId = UserConfig.getInstance(slot).clientUserId
            val entry = TLGen_SendAsPeer().apply {
                peer = TLGen_Peer_peerUser().apply { user_id = targetId }
            }
            accounts[entry] = AccountRow(slot, targetId)
            menu.peers.add(position++, entry)
        }
        return menu
    }

    @JvmStatic
    fun bind(owner: ChatActivity?, entry: TLGen_SendAsPeer, row: SenderSelectPopup.SenderView): Boolean {
        // RecyclerView can reuse an unavailable account row for a native sender.
        row.visibility = View.VISIBLE
        val item = accounts[entry] ?: return false
        val user = owner?.takeIf(::enabled)?.let { eligible(it, item.account) }?.takeIf { it.id == item.userId }
        if (user == null) {
            row.visibility = View.INVISIBLE
            row.title.text = ""
            row.subtitle.text = ""
            row.avatar.setAvatar(null)
            return true
        }
        row.title.ellipsize = TextUtils.TruncateAt.END
        row.title.text = UserObject.getUserName(user)
        row.subtitle.text = LocaleController.getString(R.string.InuOtherSender)
        row.avatar.inu_setAccount(item.account)
        row.avatar.setAvatar(user)
        row.avatar.setSelected(false, false)
        return true
    }

    private fun unavailable(owner: ChatActivity) {
        BulletinFactory.of(owner).createErrorBulletin(LocaleController.getString(R.string.InuSenderUnavailable)).show()
    }

    @JvmStatic
    fun select(owner: ChatActivity?, entry: TLGen_SendAsPeer, popup: SenderSelectPopup): Boolean {
        // A later choice, including a native channel, supersedes an outstanding reply lookup.
        if (owner != null) pending.remove(owner)
        val item = accounts[entry] ?: return false
        popup.setPauseNotifications(false)
        popup.dismiss()
        if (owner == null || !owner.isLastFragment || !enabled(owner)) return true
        val sourceId = owner.userConfig.clientUserId
        val dialog = owner.dialogId
        val topic = owner.topicId
        val reply = owner.replyMessage
        val account = item.account
        fun valid() = active(owner) && owner.userConfig.clientUserId == sourceId &&
            enabled(owner) && owner.dialogId == dialog && owner.topicId == topic &&
            owner.replyMessage === reply && (reply == null || owner.replyingQuote == null) &&
            eligible(owner, account)?.id == item.userId
        fun open(targetReply: MessageObject?) {
            if (!valid()) return
            val args = Bundle().apply {
                putLong("chat_id", -dialog)
                if (owner.arguments.getBoolean("inu_split_pane")) putBoolean("inu_split_pane", true)
            }
            val controller = MessagesController.getInstance(account)
            if (!controller.checkCanOpenChat(args, owner)) return
            val target = ChatActivity(args)
            target.setCurrentAccount(account)
            if (topic != 0L) {
                ForumUtilities.applyTopic(target, MessagesStorage.TopicKey.of(dialog, topic))
                if (target.topicId != topic) return unavailable(owner)
            }
            visits[target] = Visit(owner, item.userId, UserConfig.getInstance(account).lastSendMessageId, targetReply)
            if (!owner.presentFragment(target)) visits.remove(target)
        }
        if (reply != null && owner.replyingQuote != null) {
            unavailable(owner)
            return true
        }
        if (!valid()) return true
        if (reply == null) {
            open(null)
        } else if (reply.id <= 0 || reply.dialogId != dialog || !ChatObject.isChannel(owner.currentChat)) {
            unavailable(owner)
        } else {
            val request = TLMethod_channels_getMessages().apply {
                channel = MessagesController.getInstance(account).getInputChannel(-dialog)
                id.add(MessagesController.getInputMessage(reply.id))
            }
            val token = Any()
            pending[owner] = token
            ConnectionsManager.getInstance(account).sendRequest(request) { result, _ ->
                AndroidUtilities.runOnUIThread {
                    if (pending[owner] !== token) return@runOnUIThread
                    pending.remove(owner)
                    if (!valid()) return@runOnUIThread
                    val message = (result as? TLGen_messages_Messages)?.messages?.firstOrNull()
                    if (message == null || message is TLRPC.TL_messageEmpty || message.id != reply.id ||
                        MessageObject.getDialogId(message) != dialog) {
                        unavailable(owner)
                    } else {
                        open(MessageObject(account, message, false, false))
                    }
                }
            }
        }
        return true
    }

    @JvmStatic
    fun opened(owner: ChatActivity) {
        val visit = visits[owner] ?: return
        val reply = visit.reply ?: return
        visit.reply = null
        if (enabled(owner) && owner.userConfig.clientUserId == visit.userId && owner.replyMessage == null) {
            owner.showFieldPanelForReply(reply)
        }
    }

    @JvmStatic
    fun title(owner: ChatActivity?, title: CharSequence?): CharSequence? {
        if (owner == null || !visits.containsKey(owner) || !enabled(owner)) return title
        val user = owner.userConfig.currentUser ?: return title
        return TextUtils.concat(UserObject.getUserName(user), " · ", title ?: "")
    }

    @JvmStatic
    fun acknowledged(owner: ChatActivity, oldId: Int, message: MessageObject?) {
        val visit = visits[owner] ?: return
        if (!InuConfig.RESTORE_SENDER.value || !enabled(owner) || oldId > visit.firstId ||
            message == null || message.currentAccount != owner.currentAccount || !message.isOut ||
            message.dialogId != owner.dialogId || message.topicId != owner.topicId ||
            owner.userConfig.clientUserId != visit.userId || !active(owner)) return
        AndroidUtilities.runOnUIThread {
            if (visits[owner] !== visit || !active(owner) || !InuConfig.RESTORE_SENDER.value ||
                !enabled(owner) || owner.userConfig.clientUserId != visit.userId) return@runOnUIThread
            val composer = owner.chatActivityEnterView ?: return@runOnUIThread
            if (!composer.fieldText.isNullOrEmpty() || composer.isEditingMessage || composer.isRecordingAudioVideo ||
                composer.hasAudioToSend() || owner.replyMessage != null || pending.containsKey(owner)) return@runOnUIThread
            val stack = owner.parentLayout?.fragmentStack ?: return@runOnUIThread
            val previous = stack.getOrNull(stack.lastIndex - 1) as? ChatActivity ?: return@runOnUIThread
            if (previous === visit.origin.get() && previous.userConfig.clientUserId == visit.originUserId &&
                previous.dialogId == owner.dialogId && previous.topicId == owner.topicId && enabled(previous)) {
                visits.remove(owner)
                owner.finishFragment()
            }
        }
    }

    @JvmStatic
    fun sender(account: Int, chat: TLGen_Chat?, full: TLGen_ChatFull?): Long {
        if (InuConfig.MULTI_ACCOUNT_SEND_AS.value && chat != null && !ChatObject.isChannelAndNotMegaGroup(chat) &&
            full?.default_send_as == null && chat.admin_rights?.anonymous != true) {
            return UserConfig.getInstance(account).clientUserId
        }
        return ChatObject.getSendAsPeerId(chat, full, true)
    }
}
