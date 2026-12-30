package desu.inugram.helpers.chat

import desu.inugram.InuHooks
import desu.inugram.helpers.LocaleHelper
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import java.lang.ref.WeakReference
import org.telegram.tlgen.*

object SelfMessageWipeHelper {

    private const val PAGE_SIZE = 100

    private enum class Scope { CHAT, BROADCAST }

    internal fun canDelete(account: Int, dialogId: Long): Boolean =
        initialScope(account, dialogId, UserConfig.getInstance(account).clientUserId) != null

    private fun initialScope(account: Int, dialogId: Long, selfId: Long): Scope? {
        if (selfId == 0L || dialogId == 0L || dialogId == selfId || DialogObject.isEncryptedDialog(dialogId)) return null
        return scopeForDialog(dialogId, chatForDialog(account, dialogId))
    }

    private fun chatForDialog(account: Int, dialogId: Long): TLGen_Chat? =
        if (dialogId < 0L) MessagesController.getInstance(account).getChat(-dialogId) else null

    private fun scopeForDialog(dialogId: Long, chat: TLGen_Chat?): Scope? = when {
        dialogId > 0L -> Scope.CHAT
        chat == null -> null
        !ChatObject.isChannelAndNotMegaGroup(chat) -> Scope.CHAT
        ChatObject.isNotInChat(chat) -> null
        chat.creator || chat.admin_rights?.let { it.post_messages || it.delete_messages } == true -> Scope.BROADCAST
        else -> null
    }

    @JvmStatic
    fun confirmAndDelete(fragment: BaseFragment, currentAccount: Int, dialogId: Long) {
        val selfId = UserConfig.getInstance(currentAccount).clientUserId
        val scope = initialScope(currentAccount, dialogId, selfId) ?: return
        val context = fragment.parentActivity ?: return
        val target = Target(currentAccount, dialogId, selfId, InuHooks.slotGeneration(currentAccount), scope)
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuDeleteMyMessagesTitle))
            .setMessage(LocaleController.getString(
                if (target.broadcast) R.string.InuDeleteMyChannelPostsConfirm else R.string.InuDeleteMyMessagesConfirm,
            ))
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ ->
                if (!target.isCurrent() || !target.accepts(chatForDialog(currentAccount, dialogId))) return@setPositiveButton
                BulletinFactory.of(fragment)
                    .createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.InuDeleteMyMessagesStarted))
                    .show()
                searchNextPage(WeakReference(fragment), target, 0, 0)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private class Target(
        val account: Int, val dialogId: Long, val selfId: Long, val generation: Long, val scope: Scope,
    ) {
        val broadcast: Boolean get() = scope == Scope.BROADCAST

        fun isCurrent(): Boolean = InuHooks.isCurrentSlot(account, generation) &&
            UserConfig.getInstance(account).clientUserId == selfId

        fun accepts(chat: TLGen_Chat?): Boolean = scopeForDialog(dialogId, chat) == scope
    }

    private fun searchNextPage(
        fragmentRef: WeakReference<BaseFragment>, target: Target, offsetId: Int, count: Int,
    ) {
        MessageSearchPager.searchPage(
            target.account, target.dialogId, offsetId, PAGE_SIZE, "SelfMessageWipeHelper",
            configure = { it.from_id = TLGen_InputPeer_inputPeerSelf() },
            onEnd = { if (target.isCurrent() && !target.broadcast) finish(fragmentRef, count) },
        ) { response ->
            if (!target.isCurrent()) return@searchPage
            val chat = chatForDialog(target.account, target.dialogId)
            if (!target.accepts(chat)) return@searchPage
            val ids = ArrayList<Int>()
            var minId = 0
            for (message in response.messages) {
                if (message.id <= 0 || offsetId != 0 && message.id >= offsetId) continue
                if (minId == 0 || message.id < minId) minId = message.id
                if (message is TLRPC.TL_messageEmpty || message.action is TLGen_MessageAction_messageActionHistoryClear) continue
                if (target.broadcast && !canDeleteOwnPost(message, target, chat)) continue
                ids.add(message.id)
            }

            if (ids.isNotEmpty()) {
                MessagesController.getInstance(target.account).deleteMessages(
                    ids, null, null, target.dialogId, 0, true, ChatActivity.MODE_DEFAULT,
                )
            }
            val total = count + ids.size
            if (response.messages.size >= PAGE_SIZE && minId != 0) {
                searchNextPage(fragmentRef, target, minId, total)
            } else if (!target.broadcast) {
                finish(fragmentRef, total)
            } else if (total == 0) {
                fragmentRef.get()?.let {
                    BulletinFactory.of(it)
                        .createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.NoResult))
                        .show()
                }
            }
        }
    }

    private fun canDeleteOwnPost(message: TLRPC.Message, target: Target, chat: TLGen_Chat?): Boolean =
        message.post && message.action == null &&
            (message.peer_id as? TLGen_Peer_peerChannel)?.channel_id == -target.dialogId &&
            (message.from_id as? TLGen_Peer_peerUser)?.user_id == target.selfId &&
            MessageObject.canDeleteMessage(target.account, false, message, chat)

    private fun finish(fragmentRef: WeakReference<BaseFragment>, count: Int) {
        if (count <= 0) return
        val fragment = fragmentRef.get() ?: return
        BulletinFactory.of(fragment)
            .createSimpleBulletin(
                R.raw.ic_delete,
                LocaleHelper.formatPluralString(R.plurals.InuDeleteOwnMessagesDone, count),
            )
            .show()
    }
}
