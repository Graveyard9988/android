package desu.inugram.helpers.feed

import android.util.SparseArray
import android.util.SparseIntArray
import androidx.collection.LongSparseArray
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*

internal object FeedUpdatesHelper {
    private const val MAX_RECENT_REPLIERS = 3

    fun createMessageObjects(
        account: Int,
        messages: ArrayList<TLRPC.Message>,
        users: ArrayList<TLGen_User>,
        chats: ArrayList<TLGen_Chat>,
        searchType: Int,
    ): ArrayList<MessageObject> {
        val usersMap = HashMap<Long, TLGen_User>(users.size)
        val chatsMap = HashMap<Long, TLGen_Chat>(chats.size)
        for (user in users) usersMap[user.id] = user
        for (chat in chats) chatsMap[chat.id] = chat
        val result = ArrayList<MessageObject>(messages.size)
        for (message in messages) {
            result.add(
                MessageObject(
                    account, message, null, usersMap, chatsMap, null, null,
                    true, true, 0L, false, false, false, searchType
                )
            )
        }
        return result
    }

    fun updateViews(
        views: LongSparseArray<SparseIntArray>?,
        forwards: LongSparseArray<SparseIntArray>?,
        replies: LongSparseArray<SparseArray<TLGen_MessageReplies>>?,
        addedReplies: Boolean,
        getMessage: (Long, Int) -> MessageObject?,
    ): ArrayList<MessageObject> {
        val updated = LinkedHashSet<MessageObject>()
        updateCounters(views, true, updated, getMessage)
        updateCounters(forwards, false, updated, getMessage)
        updateReplies(replies, addedReplies, updated, getMessage)
        return ArrayList(updated)
    }

    private fun updateCounters(
        counters: LongSparseArray<SparseIntArray>?,
        views: Boolean,
        updated: MutableSet<MessageObject>,
        getMessage: (Long, Int) -> MessageObject?,
    ) {
        if (counters == null) return
        for (a in 0 until counters.size()) {
            val dialogId = counters.keyAt(a)
            val values = counters.valueAt(a)
            for (b in 0 until values.size()) {
                val messageObject = getMessage(dialogId, values.keyAt(b)) ?: continue
                val value = values.valueAt(b)
                val owner = messageObject.messageOwner
                if (views) {
                    if (value > owner.views) {
                        owner.views = value
                        updated.add(messageObject)
                    }
                } else if (value > owner.forwards) {
                    owner.forwards = value
                    updated.add(messageObject)
                }
            }
        }
    }

    private fun updateReplies(
        repliesArray: LongSparseArray<SparseArray<TLGen_MessageReplies>>?,
        added: Boolean,
        updated: MutableSet<MessageObject>,
        getMessage: (Long, Int) -> MessageObject?,
    ) {
        if (repliesArray == null) return
        for (a in 0 until repliesArray.size()) {
            val dialogId = repliesArray.keyAt(a)
            val values = repliesArray.valueAt(a)
            for (b in 0 until values.size()) {
                val messageObject = getMessage(dialogId, values.keyAt(b)) ?: continue
                val update = values.valueAt(b) ?: continue
                val owner = messageObject.messageOwner
                if (added) {
                    if (owner.replies == null) {
                        owner.replies = TLGen_MessageReplies_messageReplies()
                    }
                    owner.replies.replies += update.replies
                    for (c in 0 until update.recent_repliers.size) {
                        owner.replies.recent_repliers.remove(update.recent_repliers[c])
                    }
                    owner.replies.recent_repliers.addAll(0, update.recent_repliers)
                    while (owner.replies.recent_repliers.size > MAX_RECENT_REPLIERS) {
                        owner.replies.recent_repliers.removeAt(owner.replies.recent_repliers.size - 1)
                    }
                } else if (owner.replies == null ||
                    update.replies_pts > owner.replies.replies_pts ||
                    update.read_max_id > owner.replies.read_max_id ||
                    update.max_id > owner.replies.max_id
                ) {
                    owner.replies = update
                }
                messageObject.animateComments = true
                updated.add(messageObject)
            }
        }
    }

    private fun scrollPositionKey(account: Int): String {
        val config = FeedConfig.getInstance(account)
        val scope = config.categories.selected?.let { "category_${it.id}" } ?: config.folderFilterId.toString()
        return "inu_feed_scroll_${UserConfig.getInstance(account).clientUserId}_$scope"
    }

    fun readScrollPosition(account: Int): FeedController.SavedScrollPosition? {
        val fields = MessagesController.getMainSettings(account)
            .getString(scrollPositionKey(account), null)?.split(':', limit = 3) ?: return null
        val dialogId = fields.getOrNull(0)?.toLongOrNull() ?: return null
        val messageId = fields.getOrNull(1)?.toIntOrNull() ?: return null
        val offsetTop = fields.getOrNull(2)?.toIntOrNull() ?: return null
        return FeedController.SavedScrollPosition(dialogId, messageId, offsetTop)
    }

    fun clearScrollPosition(account: Int) {
        MessagesController.getMainSettings(account).edit().remove(scrollPositionKey(account)).apply()
    }

    fun saveScrollPosition(account: Int, dialogId: Long, messageId: Int, offsetTop: Int) {
        if (dialogId == 0L || messageId <= 0) return
        MessagesController.getMainSettings(account).edit()
            .putString(scrollPositionKey(account), "$dialogId:$messageId:$offsetTop").apply()
    }
}
