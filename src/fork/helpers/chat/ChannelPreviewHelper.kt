package desu.inugram.helpers.chat

import android.content.Context
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tlgen.*
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AlertsCreator
import org.telegram.ui.Components.JoinGroupAlert
import org.telegram.ui.LaunchActivity

// entiny: a preview is a real membership, remembered here until the user keeps it or closes the chat
object ChannelPreviewHelper {
    private const val LEFTOVER_DELAY_MS = 5000L

    private val prefs by lazy { ApplicationLoader.applicationContext.getSharedPreferences("inu_channel_preview", Context.MODE_PRIVATE) }
    private val joining = HashSet<Pair<Long, String>>()

    private fun key(account: Int, chatId: Long) = "${UserConfig.getInstance(account).clientUserId}:$chatId"

    @JvmStatic
    fun offer(account: Int, invite: TLGen_ChatInvite, hash: String, fragment: BaseFragment): Boolean {
        if (!InuConfig.PREVIEW_PRIVATE_CHANNELS.value || account != UserConfig.selectedAccount) return false
        if (invite !is TLGen_ChatInvite_chatInvite || invite.chat != null || !invite.channel || invite.megagroup) return false
        if (invite.request_needed || invite.subscription_pricing != null) return false
        val userId = UserConfig.getInstance(account).clientUserId
        val pending = userId to hash
        if (!joining.add(pending)) return true

        val request = TLMethod_messages_importChatInvite().apply { this.hash = hash }
        ConnectionsManager.getInstance(account).sendRequest(request, { response, error ->
            val updates = (response as? TLGen_messages_ChatInviteJoinResult_chatInviteJoinResultOk)?.updates
            if (updates != null && UserConfig.getInstance(account).clientUserId == userId) {
                MessagesController.getInstance(account).processUpdates(updates, false)
            }
            AndroidUtilities.runOnUIThread {
                joining.remove(pending)
                if (UserConfig.getInstance(account).clientUserId != userId) return@runOnUIThread
                val chat = updates?.chats?.firstOrNull()
                val target = (LaunchActivity.getSafeLastFragment() ?: fragment)
                    .takeIf { it.currentAccount == account && !it.isFinished && UserConfig.selectedAccount == account }
                if (updates != null && chat != null) {
                    open(account, target, updates, chat)
                } else if (target != null && error != null) {
                    AlertsCreator.processError(account, error, target, request)
                } else if (target != null) {
                    val context = target.parentActivity ?: return@runOnUIThread
                    target.showDialog(JoinGroupAlert(context, invite, hash, target, null))
                }
            }
        }, ConnectionsManager.RequestFlagFailOnServerErrors)
        return true
    }

    private fun open(account: Int, target: BaseFragment?, updates: TLGen_Updates, chat: TLGen_Chat) {
        chat.left = false
        chat.kicked = false
        val controller = MessagesController.getInstance(account)
        controller.putUsers(updates.users, false)
        controller.putChats(updates.chats, false)
        prefs.edit().putLong(key(account, chat.id), chat.access_hash).apply()
        if (target == null || !target.presentFragment(ChatActivity.of(-chat.id))) {
            leave(account, chat.id, chat.access_hash)
        }
    }

    @JvmStatic
    fun isPreview(activity: ChatActivity): Boolean {
        if (activity.chatMode != 0 || activity.isThreadChat || activity.isReport || activity.isInPreviewMode) return false
        val dialogId = activity.dialogId
        return dialogId < 0 && prefs.contains(key(activity.currentAccount, -dialogId))
    }

    @JvmStatic
    fun keep(activity: ChatActivity): Boolean {
        if (!isPreview(activity)) return false
        prefs.edit().remove(key(activity.currentAccount, -activity.dialogId)).apply()
        activity.updateBottomOverlay(true)
        return true
    }

    @JvmStatic
    fun onDestroyed(activity: ChatActivity) {
        if (!isPreview(activity)) return
        val dialogId = activity.dialogId
        val stillOpen = activity.parentLayout?.fragmentStack?.any {
            it !== activity && it is ChatActivity && it.currentAccount == activity.currentAccount && it.dialogId == dialogId && isPreview(it)
        } == true
        if (stillOpen) return
        val chatId = -dialogId
        leave(activity.currentAccount, chatId, prefs.getLong(key(activity.currentAccount, chatId), 0))
    }

    @JvmStatic
    fun leaveLeftovers() {
        val leftover = prefs.all.keys.toSet()
        if (leftover.isEmpty()) return
        AndroidUtilities.runOnUIThread({
            for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                if (!UserConfig.getInstance(account).isClientActivated) continue
                val prefix = "${UserConfig.getInstance(account).clientUserId}:"
                for (entry in leftover) {
                    if (!entry.startsWith(prefix) || !prefs.contains(entry)) continue
                    val chatId = entry.substring(prefix.length).toLongOrNull() ?: continue
                    leave(account, chatId, prefs.getLong(entry, 0))
                }
            }
        }, LEFTOVER_DELAY_MS)
    }

    // entiny: the record stays until the server confirms, so a failed leave is retried on the next start
    private fun leave(account: Int, chatId: Long, accessHash: Long) {
        val userId = UserConfig.getInstance(account).clientUserId
        val record = key(account, chatId)
        val request = TLMethod_channels_leaveChannel().apply {
            channel = TLGen_InputChannel_inputChannel().apply {
                channel_id = chatId
                access_hash = accessHash
            }
        }
        ConnectionsManager.getInstance(account).sendRequest(request) { response, error ->
            if (response is TLGen_Updates && UserConfig.getInstance(account).clientUserId == userId) {
                MessagesController.getInstance(account).processUpdates(response, false)
            }
            if (response == null && error?.text != "USER_NOT_PARTICIPANT" && error?.text != "CHANNEL_PRIVATE") return@sendRequest
            AndroidUtilities.runOnUIThread {
                prefs.edit().remove(record).apply()
                if (UserConfig.getInstance(account).clientUserId == userId) {
                    MessagesController.getInstance(account).deleteDialog(-chatId, 0)
                }
            }
        }
    }
}
