package desu.inugram.helpers.news

import android.view.ViewGroup
import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.AccountFrozenAlert
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Cells.FeedItemCell
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble
import java.util.IdentityHashMap
import org.telegram.tlgen.*

object NewsFeedHelper {
    @JvmStatic
    fun buildMessageObjects(account: Int, response: TLObject?): Map<TLRPC.Message, MessageObject>? = when (response) {
        is TLGen_feed_ForYouFeed -> {
            val messages = ArrayList<TLRPC.Message>()
            for (item in response.items) {
                when (item) {
                    is TLGen_FeedItem_feedItemMessage -> item.message?.let(messages::add)
                    is TLGen_FeedItem_feedItemMessageGroup -> item.messages?.let(messages::addAll)
                }
            }
            buildMessageObjects(account, messages, response.users, response.chats)
        }

        is TLGen_feed_FeedMessages_feedMessages -> buildMessageObjects(account, response.messages, response.users, response.chats)
        else -> null
    }

    @JvmStatic
    fun buildMessageObjects(
        account: Int,
        messages: List<TLRPC.Message?>,
        users: List<TLGen_User>,
        chats: List<TLGen_Chat>,
    ): Map<TLRPC.Message, MessageObject> {
        val usersById = users.associateByTo(HashMap()) { it.id }
        val chatsById = chats.associateByTo(HashMap()) { it.id }
        val out = IdentityHashMap<TLRPC.Message, MessageObject>(messages.size)
        for (message in messages) {
            if (message == null || message is TLRPC.TL_messageEmpty || message.peer_id == null) continue
            out[message] = MessageObject(account, message, usersById, chatsById, false, false)
        }
        return out
    }

    /** @return false when the reaction can't be sent from the feed (a paid one) */
    @JvmStatic
    fun sendReaction(fragment: BaseFragment, cell: FeedItemCell, message: MessageObject, reaction: TLRPC.ReactionCount): Boolean {
        val visible = ReactionsLayoutInBubble.VisibleReaction.fromTL(reaction.reaction)
        if (visible.isStar) return false
        if (fragment.messagesController.isFrozen) {
            AccountFrozenAlert.show(fragment.currentAccount)
            return true
        }
        val added = message.selectReaction(visible, false, false)
        cell.inu_footer.update()
        if (added) cell.inu_footer.reactions.animateReaction(visible)
        fragment.sendMessagesHelper.sendReaction(message, ArrayList(message.choosenReactions), if (added) visible else null, false, false, fragment, null)
        return true
    }

    @JvmStatic
    fun openComments(fragment: BaseFragment, cell: FeedItemCell, message: MessageObject) {
        NewsFeedComments.open(fragment, cell, message)
    }

    @JvmStatic
    fun applyReactions(
        items: List<Any>,
        albums: Map<MessageObject, List<MessageObject>>,
        list: ViewGroup?,
        dialogId: Long,
        messageId: Int,
        reactions: TLGen_MessageReactions_messageReactions,
    ) {
        fun updateIfMatching(message: MessageObject) {
            if (message.dialogId == dialogId && message.id == messageId) {
                MessageObject.updateReactions(message.messageOwner, reactions)
            }
        }

        for (item in items) {
            if (item !is MessageObject) continue
            val album = albums[item]
            if (album == null) {
                updateIfMatching(item)
            } else {
                for (message in album) updateIfMatching(message)
            }
        }
        list ?: return
        for (i in 0 until list.childCount) {
            val cell = list.getChildAt(i) as? FeedItemCell ?: continue
            val footer = cell.inu_footer.message ?: continue
            if (footer.dialogId == dialogId && footer.id == messageId) cell.inu_footer.update()
        }
    }
}
