package desu.inugram.helpers.security

import android.os.SystemClock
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

    private data class Ticket(val account: Int, val dialogId: Long, val date: Int)
    private val scheduledAt = LinkedHashMap<Ticket, Long>()

    internal fun resetSlot(account: Int) {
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
            val key = Ticket(account, peer, date)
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

    @JvmStatic
    fun shareDate(account: Int, peer: Long, scheduleDate: Int, repeat: Int, stars: Long, mono: Long, comment: Boolean): Int {
        val first = forwardDate(account, peer, scheduleDate, repeat, stars, mono, null)
        if (comment && scheduleDate == 0 && first > 0) date(account, peer, first + 1)
        return first
    }

    internal fun prepareRichRequest(account: Int, request: TLObject) {
        if (!InuConfig.GHOST_SCHEDULE_SEND.value) return
        fun schedule(peer: TLRPC.InputPeer?, reply: TLRPC.InputReplyTo?, current: Int, repeat: Int, stars: Long): Int {
            if (current != 0 || repeat != 0 || stars != 0L || reply?.monoforum_peer_id != null || peer == null) return 0
            val id = DialogObject.getPeerDialogId(peer)
            return if (suits(account, id)) date(account, id) else 0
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
        keepAhead(account, request, true)
    }

    @JvmStatic
    fun justScheduled(account: Int, dialogId: Long): Boolean = synchronized(scheduledAt) {
        val now = SystemClock.elapsedRealtime()
        scheduledAt.entries.any { (key, at) ->
            key.account == account && key.dialogId == dialogId && now - at in 0L until QUIET_MS
        }
    }

    // entiny: a message waits for its media upload or a retry, so its time can pass; move it ahead again
    @JvmStatic
    fun keepAhead(account: Int, request: TLObject?, scheduled: Boolean) {
        if (!scheduled || request == null || !InuConfig.GHOST_SCHEDULE_SEND.value) return
        val peer = when (request) {
            is TLRPC.TL_messages_sendMessage -> request.peer
            is TLRPC.TL_messages_sendMedia -> request.peer
            is TLRPC.TL_messages_sendMultiMedia -> request.peer
            is TLRPC.TL_messages_forwardMessages -> request.to_peer
            is TLRPC.TL_messages_sendInlineBotResult -> request.peer
            else -> return
        }?.let { DialogObject.getPeerDialogId(it) } ?: 0L
        if (peer == 0L || !GhostHelper.isGhostActiveForDialog(account, peer)) return
        val now = ConnectionsManager.getInstance(account).currentTime
        // Explicit schedules and repeating sends must keep the user's date.
        fun refresh(date: Int): Boolean = date > 0 && date < now + MIN &&
            synchronized(scheduledAt) { scheduledAt.containsKey(Ticket(account, peer, date)) }
        fun ahead() = date(account, peer, now + AHEAD)
        when (request) {
            is TLRPC.TL_messages_sendMessage -> if (request.schedule_repeat_period == 0 && refresh(request.schedule_date)) request.schedule_date = ahead()
            is TLRPC.TL_messages_sendMedia -> if (request.schedule_repeat_period == 0 && refresh(request.schedule_date)) request.schedule_date = ahead()
            is TLRPC.TL_messages_sendMultiMedia -> if (refresh(request.schedule_date)) request.schedule_date = ahead()
            is TLRPC.TL_messages_forwardMessages -> if (request.schedule_repeat_period == 0 && refresh(request.schedule_date)) request.schedule_date = ahead()
            is TLRPC.TL_messages_sendInlineBotResult -> if (refresh(request.schedule_date)) request.schedule_date = ahead()
        }
    }
}
