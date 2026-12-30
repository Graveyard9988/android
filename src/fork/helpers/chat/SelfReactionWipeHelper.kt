package desu.inugram.helpers.chat

import desu.inugram.InuHooks
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.RequestDelegate
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.lang.ref.WeakReference
import org.telegram.tgnet.TLMethod
import org.telegram.tlgen.*

object SelfReactionWipeHelper {

    private const val PAGE_SIZE = 100
    private const val REMOVE_DELAY_MS = 400L

    private val running = HashMap<Pair<Int, Long>, Job>()

    internal fun resetSlot(account: Int) {
        running.values.filter { it.account == account }.forEach { it.stop() }
    }

    @JvmStatic
    fun confirmAndDelete(fragment: BaseFragment, account: Int, dialogId: Long) {
        val context = fragment.parentActivity ?: return
        val generation = InuHooks.slotGeneration(account)
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuDeleteMyReactionsTitle))
            .setMessage(LocaleController.getString(R.string.InuDeleteMyReactionsConfirm))
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ -> if (InuHooks.isCurrentSlot(account, generation)) start(fragment, account, dialogId, generation) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun start(fragment: BaseFragment, account: Int, dialogId: Long, generation: Long) {
        if ((account to dialogId) in running) return
        BulletinFactory.of(fragment)
            .createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.InuDeleteMyReactionsStarted))
            .show()
        val controller = MessagesController.getInstance(account)
        val targets = arrayListOf(dialogId)
        val chat = if (dialogId < 0) controller.getChat(-dialogId) else null
        if (ChatObject.isChannelAndNotMegaGroup(chat)) {
            val linked = controller.getChatFull(-dialogId)?.linked_chat_id ?: 0L
            if (linked != 0L) targets.add(-linked)
        }
        val job = Job(WeakReference(fragment), account, dialogId, generation, targets)
        running[account to dialogId] = job
        job.scan(0)
    }

    private class Job(
        val fragmentRef: WeakReference<BaseFragment>,
        val account: Int,
        val dialogId: Long,
        private val generation: Long,
        val targets: List<Long>,
    ) {
        private val controller = MessagesController.getInstance(account)
        private val found = ArrayList<Pair<Long, Int>>()
        private var target = 0
        private var removed = 0
        private var failed = false
        private var requestId = 0
        private var timer: Runnable? = null

        private fun send(request: TLMethod<*>, callback: RequestDelegate) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            requestId = ConnectionsManager.getInstance(account).sendRequest(request, callback)
        }

        private fun later(delay: Long, action: () -> Unit) {
            val task = Runnable {
                timer = null
                if (InuHooks.isCurrentSlot(account, generation)) action()
            }
            timer = task
            AndroidUtilities.runOnUIThread(task, delay)
        }

        fun stop() {
            running.remove(account to dialogId)
            timer?.let(AndroidUtilities::cancelRunOnUIThread)
            if (requestId != 0) ConnectionsManager.getInstance(account).cancelRequest(requestId, false)
        }

        fun scan(offsetId: Int) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            if (target >= targets.size) {
                remove(0)
                return
            }
            val did = targets[target]
            val peer = controller.getInputPeer(did)
            if (peer == null) {
                nextTarget()
                return
            }
            val req = TLMethod_messages_getHistory().apply {
                this.peer = peer
                offset_id = offsetId
                limit = PAGE_SIZE
            }
            send(req) { response, error ->
                AndroidUtilities.runOnUIThread {
                    if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                    requestId = 0
                    val wait = floodWait(error)
                    if (wait > 0) {
                        later(wait * 1000L) { scan(offsetId) }
                        return@runOnUIThread
                    }
                    if (response !is TLGen_messages_Messages) {
                        failed = true
                        FileLog.e("SelfReactionWipeHelper: history failed for $did: ${error?.text}")
                        nextTarget()
                        return@runOnUIThread
                    }
                    val pending = ArrayList<Int>()
                    var minId = Int.MAX_VALUE
                    for (message in response.messages) {
                        if (message.id <= 0 || (offsetId != 0 && message.id >= offsetId)) continue
                        minId = minOf(minId, message.id)
                        val reactions = message.reactions ?: continue
                        if (hasOwnReaction(reactions)) {
                            found.add(did to message.id)
                        } else if (reactions.min && reactions.results.any { it.reaction !is TLRPC.TL_reactionPaid }) {
                            pending.add(message.id)
                        }
                    }
                    if (pending.isEmpty()) continueScan(minId) else scanReactions(did, peer, pending, minId)
                }
            }
        }

        private fun scanReactions(did: Long, peer: TLGen_InputPeer, ids: ArrayList<Int>, nextOffset: Int) {
            val req = TLMethod_messages_getMessagesReactions().apply {
                this.peer = peer
                id = ids
            }
            send(req) { response, error ->
                AndroidUtilities.runOnUIThread {
                    if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                    requestId = 0
                    val wait = floodWait(error)
                    if (wait > 0) {
                        later(wait * 1000L) { scanReactions(did, peer, ids, nextOffset) }
                        return@runOnUIThread
                    }
                    val updates = when (response) {
                        is TLGen_Updates_updateShort -> listOf(response.update)
                        is TLGen_Updates -> response.updates
                        else -> {
                            failed = true
                            emptyList()
                        }
                    }
                    for (update in updates.filterIsInstance<TLGen_Update_updateMessageReactions>()) {
                        if (update.msg_id in ids && hasOwnReaction(update.reactions)) found.add(did to update.msg_id)
                    }
                    continueScan(nextOffset)
                }
            }
        }

        private fun continueScan(offsetId: Int) {
            if (offsetId == Int.MAX_VALUE) nextTarget() else scan(offsetId)
        }

        private fun nextTarget() {
            target++
            scan(0)
        }

        private fun remove(index: Int) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            if (index >= found.size) {
                finish()
                return
            }
            val (did, msgId) = found[index]
            val peer = controller.getInputPeer(did)
            if (peer == null) {
                remove(index + 1)
                return
            }
            val req = TLMethod_messages_sendReaction().apply {
                this.peer = peer
                msg_id = msgId
            }
            send(req) { response, error ->
                if (response is TLGen_Updates && InuHooks.isCurrentSlot(account, generation)) controller.processUpdates(response, false)
                AndroidUtilities.runOnUIThread {
                    if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                    requestId = 0
                    val wait = floodWait(error)
                    if (wait > 0) {
                        later(wait * 1000L) { remove(index) }
                        return@runOnUIThread
                    }
                    if (response is TLGen_Updates) removed++ else failed = true
                    later(REMOVE_DELAY_MS) { remove(index + 1) }
                }
            }
        }

        private fun finish() {
            running.remove(account to dialogId)
            val fragment = fragmentRef.get() ?: return
            val text = when {
                removed > 0 -> LocaleController.formatString(R.string.InuDeleteMyReactionsDone, removed)
                failed -> LocaleController.getString(R.string.ErrorOccurred)
                else -> LocaleController.getString(R.string.InuDeleteMyReactionsNone)
            }
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.ic_delete, text).show()
        }
    }

    private fun hasOwnReaction(reactions: TLGen_MessageReactions): Boolean =
        reactions.results.any { it.chosen && it.reaction !is TLRPC.TL_reactionPaid }

    private fun floodWait(error: TLRPC.TL_error?): Int {
        val text = error?.text ?: return 0
        if (!text.startsWith("FLOOD_WAIT_")) return 0
        return (text.removePrefix("FLOOD_WAIT_").toIntOrNull() ?: 5).coerceIn(1, 300)
    }
}
