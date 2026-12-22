package desu.inugram.helpers.security

import android.os.SystemClock
import desu.inugram.InuHooks
import java.util.WeakHashMap
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import desu.inugram.InuConfig
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessageSuggestionParams
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC

object GhostScheduleHelper {
    private const val AHEAD = 12

    // entiny: the server sends nothing scheduled closer than this
    private const val MIN = 10
    private const val QUIET_MS = 5000L

    private data class Ticket(val account: Int, val dialogId: Long)
    private val scheduledAt = LinkedHashMap<Ticket, Long>()

    private class Plan(val account: Int, val peer: Long, val first: Int) {
        val generation = InuHooks.slotGeneration(account)
        var base = first
        var pending = 0
        var last: SendMessagesHelper.SendMessageParams? = null
    }

    private class Part(val plan: Plan, val offset: Int, var pending: Boolean)
    private val parts = WeakHashMap<TLObject, Part>()
    private val share = ThreadLocal<Plan>()

    internal fun resetSlot(account: Int) {
        synchronized(parts) {
            parts.values.removeAll { it.plan.account == account }
            deferred.values.removeAll { it.plan.account == account }
        }
        synchronized(scheduledAt) { scheduledAt.keys.removeAll { it.account == account } }
    }

    private fun suits(account: Int, peer: Long): Boolean {
        if (!InuConfig.GHOST_SCHEDULE_SEND.value || peer == 0L || DialogObject.isEncryptedDialog(peer)) return false
        if (!GhostHelper.isGhostActiveForDialog(account, peer)) return false
        // entiny: the server refuses scheduled messages to bots
        if (peer > 0 && MessagesController.getInstance(account).getUser(peer)?.bot == true) return false
        return true
    }

    private fun date(account: Int, peer: Long, date: Int = ConnectionsManager.getInstance(account).currentTime + AHEAD): Int {
        synchronized(scheduledAt) {
            val key = Ticket(account, peer)
            scheduledAt.remove(key)
            scheduledAt[key] = SystemClock.elapsedRealtime()
            if (scheduledAt.size > 512) scheduledAt.remove(scheduledAt.keys.first())
        }
        return date
    }

    @JvmStatic
    fun paramsDate(account: Int, p: SendMessagesHelper.SendMessageParams): Int {
        if (p.scheduleDate != 0 || p.retryMessageObject != null || p.scheduleRepeatPeriod != 0) return p.scheduleDate
        if (p.quick_reply_shortcut != null || p.quick_reply_shortcut_id != 0 || p.replyToStoryItem != null || p.sendingStory != null) return 0
        if (p.payStars != 0L || p.stars != 0L || p.monoForumPeer != 0L || p.ephemeralReceiverBotId != 0L) return 0
        if (p.invoice != null || p.game != null || p.dice_stake != 0L) return 0
        return if (suits(account, p.peer)) date(account, p.peer) else 0
    }

    @JvmStatic
    fun forwardDate(
        account: Int,
        peer: Long,
        scheduleDate: Int,
        repeat: Int,
        payStars: Long,
        monoForumPeer: Long,
        suggestion: MessageSuggestionParams?,
    ): Int {
        if (scheduleDate != 0 || repeat != 0 || payStars != 0L || monoForumPeer != 0L || suggestion != null) return scheduleDate
        return if (suits(account, peer)) date(account, peer) else 0
    }

    class Scope internal constructor(val first: Int, private val restore: () -> Unit) : AutoCloseable {
        override fun close() = restore()
    }

    @JvmStatic
    fun beginShare(account: Int, peer: Long, scheduleDate: Int, repeat: Int, stars: Long, mono: Long, suggestion: MessageSuggestionParams?): Scope {
        val first = forwardDate(account, peer, scheduleDate, repeat, stars, mono, suggestion)
        return openScope(account, peer, first, scheduleDate == 0)
    }

    @JvmStatic
    fun openScope(account: Int, peer: Long, first: Int, automatic: Boolean): Scope {
        val previous = share.get()
        share.set(if (automatic && first > 0) Plan(account, peer, first) else null)
        return Scope(first) { share.set(previous) }
    }

    @JvmStatic
    private fun track(account: Int, peer: Long, date: Int, automatic: Boolean, message: TLObject) {
        if (date <= 0) return
        val plan = share.get()?.takeIf { it.account == account && it.peer == peer && date - it.first in 0..1 }
            ?: if (automatic) Plan(account, peer, date) else return
        synchronized(parts) {
            if (parts.containsKey(message)) return
            val pending = date == plan.first
            if (pending) plan.pending++
            parts[message] = Part(plan, date - plan.first, pending)
        }
    }

    @JvmStatic
    fun sendLast(account: Int, params: SendMessagesHelper.SendMessageParams) {
        val plan = share.get()
        if (plan != null && plan.account == account && plan.peer == params.peer) {
            synchronized(parts) {
                if (plan.pending > 0) {
                    plan.last = params
                    return
                }
                params.scheduleDate = plan.base + 1
                deferred[params] = Part(plan, 1, false)
            }
        }
        SendMessagesHelper.getInstance(account).sendMessage(params)
    }

    @JvmStatic
    fun trackParams(account: Int, params: SendMessagesHelper.SendMessageParams, automatic: Boolean, message: TLObject) {
        if (params.scheduleDate <= 0 || params.scheduleRepeatPeriod != 0 || params.retryMessageObject != null) return
        synchronized(parts) {
            val part = deferred.remove(params)
            if (part != null) parts[message] = part
            else track(account, params.peer, params.scheduleDate, automatic, message)
        }
    }

    private val deferred = WeakHashMap<SendMessagesHelper.SendMessageParams, Part>()

    internal fun prepareRichRequest(account: Int, request: TLObject) {
        if (!InuConfig.GHOST_SCHEDULE_SEND.value) return
        fun schedule(peer: TLRPC.InputPeer?, reply: TLRPC.InputReplyTo?, current: Int, repeat: Int, stars: Long): Int {
            if (repeat != 0 || stars != 0L || reply?.monoforum_peer_id != null || peer == null) return 0
            val id = DialogObject.getPeerDialogId(peer)
            val next = if (current == 0 && suits(account, id)) date(account, id) else current
            track(account, id, next, current == 0, request)
            return next
        }
        when (request) {
            is TLRPC.TL_messages_sendMessage -> {
                val next = schedule(request.peer, request.reply_to, request.schedule_date, request.schedule_repeat_period, request.allow_paid_stars)
                if (next != 0) {
                    request.schedule_date = next
                    request.flags = request.flags or 1024
                }
            }
            is TLRPC.TL_messages_sendMedia -> {
                val next = schedule(request.peer, request.reply_to, request.schedule_date, request.schedule_repeat_period, request.allow_paid_stars)
                if (next != 0) {
                    request.schedule_date = next
                    request.flags = request.flags or 1024
                }
            }
            is TLRPC.TL_messages_sendMultiMedia -> {
                val next = schedule(request.peer, request.reply_to, request.schedule_date, 0, request.allow_paid_stars)
                if (next != 0) {
                    request.schedule_date = next
                    request.flags = request.flags or 1024
                }
            }
            else -> return
        }
        dispatch(account, request, listOf(request))
    }

    @JvmStatic
    fun justScheduled(account: Int, dialogId: Long): Boolean = synchronized(scheduledAt) {
        val now = SystemClock.elapsedRealtime()
        scheduledAt.entries.any { (key, at) ->
            key.account == account && key.dialogId == dialogId && now - at in 0L until QUIET_MS
        }
    }

    @JvmStatic
    fun dispatchMessages(account: Int, request: TLObject, messages: List<MessageObject>) {
        dispatch(account, request, messages.map { it.messageOwner })
    }

    private fun dispatch(account: Int, request: TLObject, messages: List<TLObject>) {
        val now = ConnectionsManager.getInstance(account).currentTime
        synchronized(parts) {
            val part = parts[messages.firstOrNull() ?: return] ?: return
            val plan = part.plan
            if (account != plan.account || !InuHooks.isCurrentSlot(account, plan.generation)) return
            if (plan.base < now + MIN) plan.base = date(account, plan.peer, now + AHEAD)
            val target = plan.base + part.offset
            when (request) {
                is TLRPC.TL_messages_sendMessage -> request.schedule_date = target
                is TLRPC.TL_messages_sendMedia -> request.schedule_date = target
                is TLRPC.TL_messages_sendMultiMedia -> request.schedule_date = target
                is TLRPC.TL_messages_sendInlineBotResult -> request.schedule_date = target
                else -> return
            }
            for (message in messages) {
                val item = parts[message] ?: continue
                if (item.plan !== plan || !item.pending) continue
                item.pending = false
                plan.pending--
            }
            if (plan.pending != 0) return
            val last = plan.last ?: return
            plan.last = null
            deferred[last] = Part(plan, 1, false)
            AndroidUtilities.runOnUIThread({
                if (InuHooks.isCurrentSlot(account, plan.generation)) {
                    last.scheduleDate = plan.base + 1
                    SendMessagesHelper.getInstance(account).sendMessage(last)
                }
            }, 1L)
        }
    }
}
