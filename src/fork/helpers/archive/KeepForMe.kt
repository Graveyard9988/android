package desu.inugram.helpers.archive

import android.util.SparseArray
import desu.inugram.InuHooks
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.TLGen_MessageAction_messageActionEmpty

class KeepForMe private constructor(
    private val account: Int,
    private val dialog: Long,
    private val selection: () -> List<MessageObject>,
) {
    private val generation = InuHooks.slotGeneration(account)
    private val owner = UserConfig.getInstance(account).clientUserId
    private val ids = selection().map { it.id }

    private fun valid(): Boolean {
        if (owner == 0L || owner == dialog || !InuHooks.isCurrentSlot(account, generation) ||
            UserConfig.getInstance(account).clientUserId != owner || ids.isEmpty()
        ) return false
        val messages = selection()
        if (messages.size != ids.size) return false
        return messages.indices.all { i ->
            val item = messages[i]
            val message = item.messageOwner ?: return false
            item.currentAccount == account && item.dialogId == dialog && item.id == ids[i] && item.id > 0 &&
                !item.scheduled && !item.isEphemeral && !item.isSendError && !item.isSponsored && !item.isDice &&
                !EditHistoryHelper.isHistoryPreview(item) && !DeletedMessagesHelper.isKept(item) &&
                (message.action == null || message.action is TLGen_MessageAction_messageActionEmpty) &&
                message.ttl == 0 && message.ttl_period == 0 && message.destroyTime == 0 && (message.media?.ttl_seconds ?: 0) == 0 &&
                (!message.message.isNullOrBlank() || message.media != null && message.media !is TLRPC.TL_messageMediaEmpty)
        }
    }

    fun revoke(topic: Int): Boolean {
        if (!valid()) return false
        BurnHelper.markBatch(account, dialog, ids)
        MessagesController.getInstance(account).deleteMessages(ArrayList(ids), null, null, dialog, topic, true, 0)
        return true
    }

    companion object {
        @JvmStatic
        fun prepare(
            account: Int, dialog: Long, single: MessageObject?, selected: Array<SparseArray<MessageObject>>?,
            group: MessageObject.GroupedMessages?,
        ): KeepForMe? {
            val request = KeepForMe(account, dialog) {
                when {
                    group != null -> group.messages.toList()
                    single != null -> listOf(single)
                    selected != null -> selected.flatMap { bucket -> List(bucket.size()) { bucket.valueAt(it) } }
                    else -> emptyList()
                }
            }
            return request.takeIf { it.valid() }
        }
    }
}
