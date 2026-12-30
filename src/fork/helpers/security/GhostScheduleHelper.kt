package desu.inugram.helpers.security

import android.os.SystemClock
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessageSuggestionParams
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.BulletinFactory
import java.util.WeakHashMap
import org.telegram.tlgen.*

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
        val ids = mutableSetOf<Int>()
        var observer: NotificationCenter.NotificationCenterDelegate? = null
        var timeout: Runnable? = null
        var last: SendMessagesHelper.SendMessageParams? = null
    }

    private class Part(val plan: Plan, val offset: Int, var pending: Boolean)
    private val parts = WeakHashMap<TLObject, Part>()
    private val share = ThreadLocal<Plan>()

    private val waiting = mutableSetOf<Plan>()

    private fun stopWaiting(plan: Plan) {
        waiting.remove(plan)
        val observer = plan.observer
        val timer = plan.timeout
        plan.observer = null
        plan.timeout = null
        plan.last = null
        if (observer != null) AndroidUtilities.runOnUIThread {
            val center = NotificationCenter.getInstance(plan.account)
            center.removeObserver(observer, NotificationCenter.messageSendError)
            center.removeObserver(observer, NotificationCenter.messagesDeleted)
            if (timer != null) AndroidUtilities.cancelRunOnUIThread(timer)
        }
    }

    private fun failed(plan: Plan) {
        val text = synchronized(parts) {
            val last = plan.last ?: return
            stopWaiting(plan)
            last.message
        }
        if (!text.isNullOrEmpty()) offerRecovery(plan.account, plan.generation, text, 0)
    }

    private fun offerRecovery(account: Int, generation: Long, text: String, attempt: Int) {
        if (!InuHooks.isCurrentSlot(account, generation)) return
        if (UserConfig.selectedAccount != account ||
            ApplicationLoader.mainInterfacePaused || SharedConfig.appLocked ||
            SharedConfig.isWaitingForPasscodeEnter) {
            if (attempt < 60) AndroidUtilities.runOnUIThread({ offerRecovery(account, generation, text, attempt + 1) }, 5000L)
            return
        }
        BulletinFactory.global().createSimpleBulletin(
            R.raw.info, LocaleController.getString(R.string.InuForwardCommentNotSent), LocaleController.getString(R.string.Copy)
        ) {
            if (InuHooks.isCurrentSlot(account, generation) &&
                UserConfig.selectedAccount == account) AndroidUtilities.addToClipboard(text)
        }.show()
    }

    private fun watch(plan: Plan) {
        waiting.add(plan)
        AndroidUtilities.runOnUIThread {
            synchronized(parts) {
                if (plan !in waiting || plan.last == null) return@runOnUIThread
                val center = NotificationCenter.getInstance(plan.account)
                val observer = NotificationCenter.NotificationCenterDelegate { event, account, args ->
                    if (account == plan.account) {
                        val match = synchronized(parts) {
                            val value = args.firstOrNull()
                            if (event == NotificationCenter.messageSendError) value is Int && value in plan.ids
                            else (value as? List<*>)?.any { it is Int && it in plan.ids } == true
                        }
                        if (match) failed(plan)
                    }
                }
                plan.observer = observer
                center.addObserver(observer, NotificationCenter.messageSendError)
                center.addObserver(observer, NotificationCenter.messagesDeleted)
                val timer = Runnable { failed(plan) }
                plan.timeout = timer
                AndroidUtilities.runOnUIThread(timer, 30 * 60_000L)
            }
        }
    }

    internal fun resetSlot(account: Int) {
        synchronized(parts) {
            waiting.filter { it.account == account }.forEach(::stopWaiting)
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
        if (p.invoice != null || p.game != null || p.dice_stake != 0L || p.suggestionParams != null) return 0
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
        val scope = openScope(account, peer, first, scheduleDate == 0)
        val previous = ordered.get()
        ordered.set(OrderedShare(account, peer))
        return Scope(first) {
            ordered.set(previous)
            scope.close()
        }
    }

    @JvmStatic
    fun openScope(account: Int, peer: Long, first: Int, automatic: Boolean): Scope {
        val previous = share.get()
        share.set(if (automatic && first > 0) Plan(account, peer, first) else null)
        return Scope(first) { share.set(previous) }
    }

    private fun track(account: Int, peer: Long, date: Int, automatic: Boolean, message: TLObject) {
        if (date <= 0) return
        val plan = share.get()?.takeIf { it.account == account && it.peer == peer && date - it.first in 0..1 }
            ?: if (automatic) Plan(account, peer, date) else return
        synchronized(parts) {
            if (parts.containsKey(message)) return
            val pending = date == plan.first
            if (pending) {
                plan.pending++
                if (message is TLRPC.Message && message.id < 0) plan.ids.add(message.id)
            }
            parts[message] = Part(plan, date - plan.first, pending)
        }
    }

    private class OrderedShare(val account: Int, val peer: Long) {
        var last: ((SendMessagesHelper.SendMessageParams) -> Unit)? = null
    }

    private val ordered = ThreadLocal<OrderedShare>()

    internal fun orderForward(
        account: Int, peer: Long, last: (SendMessagesHelper.SendMessageParams) -> Unit,
    ): (Int, SendMessagesHelper.SendMessageParams?) -> Int {
        ordered.get()?.takeIf { it.account == account && it.peer == peer }?.last = last
        val plan = share.get()?.takeIf { it.account == account && it.peer == peer }
        return { original, params ->
            if (plan == null || original - plan.first !in 0..1 || !InuHooks.isCurrentSlot(account, plan.generation)) {
                original
            } else synchronized(parts) {
                val offset = original - plan.first
                val now = ConnectionsManager.getInstance(account).currentTime
                if (plan.base < now + MIN) plan.base = date(account, peer, now + AHEAD)
                if (params != null) deferred[params] = Part(plan, offset, false)
                plan.base + offset
            }
        }
    }

    internal fun recoverComment(account: Int, generation: Long, params: SendMessagesHelper.SendMessageParams) {
        params.message?.takeIf { it.isNotEmpty() }?.let { offerRecovery(account, generation, it, 0) }
    }

    @JvmStatic
    fun sendLast(account: Int, params: SendMessagesHelper.SendMessageParams) {
        val queue = ordered.get()
        if (queue != null && queue.account == account && queue.peer == params.peer) {
            val last = queue.last
            if (last != null) {
                queue.last = null
                last(params)
                return
            }
        }
        val plan = share.get()
        if (plan != null && plan.account == account && plan.peer == params.peer) {
            synchronized(parts) {
                if (plan.pending > 0) {
                    plan.last = params
                    watch(plan)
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
        fun schedule(peer: TLGen_InputPeer?, reply: TLGen_InputReplyTo?, current: Int, repeat: Int, stars: Long): Int {
            if (repeat != 0 || stars != 0L || reply?.monoforum_peer_id != null || reply is TLGen_InputReplyTo_inputReplyToStory || peer == null) return 0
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
            is TLMethod_messages_sendMultiMedia -> {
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
        val at = scheduledAt[Ticket(account, dialogId)] ?: return false
        SystemClock.elapsedRealtime() - at in 0L until QUIET_MS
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
            if (part.offset > 0) plan.base = maxOf(plan.base, now + AHEAD)
            val target = plan.base + part.offset
            when (request) {
                is TLRPC.TL_messages_sendMessage -> request.schedule_date = target
                is TLRPC.TL_messages_sendMedia -> request.schedule_date = target
                is TLMethod_messages_sendMultiMedia -> request.schedule_date = target
                is TLMethod_messages_sendInlineBotResult -> request.schedule_date = target
                else -> return
            }
            for (message in messages) {
                val item = parts[message] ?: continue
                if (item.plan !== plan || !item.pending) continue
                item.pending = false
                plan.pending--
                if (message is TLRPC.Message) plan.ids.remove(message.id)
            }
            if (plan.pending != 0) return
            val last = plan.last ?: return
            stopWaiting(plan)
            deferred[last] = Part(plan, 1, false)
            AndroidUtilities.runOnUIThread({
                if (InuHooks.isCurrentSlot(account, plan.generation)) {
                    val earliest = ConnectionsManager.getInstance(account).currentTime + AHEAD
                    last.scheduleDate = maxOf(plan.base, earliest) + 1
                    SendMessagesHelper.getInstance(account).sendMessage(last)
                }
            }, 1L)
        }
    }
}
