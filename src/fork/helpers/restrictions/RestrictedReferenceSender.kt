package desu.inugram.helpers.restrictions

import desu.inugram.InuHooks
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.telegram.messenger.FileRefController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC

// entiny: sends copies by server reference (no download, no re-upload) and leaves the rest to the download path, idea from NagramXTurbo (@temporaryna)
internal object RestrictedReferenceSender {
    private const val TAG = "InuRefForward"
    private const val REQUEST_TIMEOUT_MS = 60_000L
    private const val REFRESH_TIMEOUT_MS = 30_000L
    private const val REJECT_TTL_MS = 10 * 60 * 1000L
    private const val MAX_ALBUM = 10
    private const val TIMEOUT_ERROR = "TIMEOUT"
    private const val NO_RESPONSE_ERROR = "NO_RESPONSE"
    private val destinationErrors = setOf(
        "CHAT_WRITE_FORBIDDEN", "CHAT_SEND_MEDIA_FORBIDDEN", "CHAT_RESTRICTED", "CHAT_ADMIN_REQUIRED",
        "USER_BANNED_IN_CHANNEL", "PEER_ID_INVALID", "TOPIC_CLOSED",
    )
    private val failedMessages = ConcurrentHashMap<String, Long>()

    fun resetSlot(account: Int) {
        val prefix = "$account:"
        failedMessages.keys.removeAll { it.startsWith(prefix) }
    }

    private class Outcome(val sent: Boolean, val errorText: String?)

    /** sends leading units by reference and returns the messages that still need the download path */
    fun sendLeading(
        account: Int,
        generation: Long,
        batch: List<MessageObject>,
        did: Long,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        threadMsg: MessageObject?,
        mono: Long,
        hideCaption: Boolean,
        transfers: ForwardTransfers?,
    ): List<MessageObject> {
        if (!InuHooks.isCurrentSlot(account, generation)) return emptyList()
        if (scheduleRepeatPeriod != 0) return batch
        val peer = MessagesController.getInstance(account).getInputPeer(did) ?: return batch
        val units = splitUnits(batch)
        for ((index, unit) in units.withIndex()) {
            if (!InuHooks.isCurrentSlot(account, generation)) return emptyList()
            // entiny: one unit falling back sends the rest through the download path too, so the order stays
            if (!isEligible(account, generation, unit, transfers) || !sendUnit(account, generation, unit, peer, notify, scheduleDate, threadMsg, mono, hideCaption, transfers)) {
                return units.drop(index).flatten()
            }
        }
        return emptyList()
    }

    fun splitUnits(batch: List<MessageObject>): List<List<MessageObject>> {
        val units = ArrayList<List<MessageObject>>()
        var index = 0
        while (index < batch.size) {
            val groupId = batch[index].groupId
            var end = index + 1
            if (groupId != 0L) {
                while (end < batch.size && batch[end].groupId == groupId && batch[end].dialogId == batch[index].dialogId && end - index < MAX_ALBUM) end++
            }
            units.add(batch.subList(index, end))
            index = end
        }
        return units
    }

    private fun messageKey(account: Int, generation: Long, message: MessageObject) = "$account:$generation:${message.dialogId}:${message.id}"

    private fun isEligible(account: Int, generation: Long, unit: List<MessageObject>, transfers: ForwardTransfers?): Boolean {
        val now = SystemClock.uptimeMillis()
        return unit.all { msg ->
            val rejectedAt = failedMessages[messageKey(account, generation, msg)]
            (transfers?.media(msg) != null || rejectedAt == null || now - rejectedAt >= REJECT_TTL_MS) &&
                !msg.isAnyKindOfSticker && !msg.isVoiceOnce && !msg.isRoundOnce &&
                msg.messageOwner?.media?.ttl_seconds == 0
        }
    }

    private fun referenceInput(message: MessageObject, transfers: ForwardTransfers?): TLRPC.InputMedia? {
        val media = transfers?.media(message) ?: message.messageOwner?.media ?: return null
        val photo = media.photo as? TLRPC.TL_photo
        if (photo != null) {
            if (photo.id == 0L || photo.access_hash == 0L || photo.file_reference == null || photo.file_reference.isEmpty()) return null
            return TLRPC.TL_inputMediaPhoto().apply {
                id = TLRPC.TL_inputPhoto().also {
                    it.id = photo.id
                    it.access_hash = photo.access_hash
                    it.file_reference = photo.file_reference
                }
                spoiler = message.hasMediaSpoilers()
            }
        }
        val document = media.document as? TLRPC.TL_document ?: return null
        if (document.id == 0L || document.access_hash == 0L || document.file_reference == null || document.file_reference.isEmpty()) return null
        return TLRPC.TL_inputMediaDocument().apply {
            id = TLRPC.TL_inputDocument().also {
                it.id = document.id
                it.access_hash = document.access_hash
                it.file_reference = document.file_reference
            }
            spoiler = message.hasMediaSpoilers()
        }
    }

    private fun inputOf(media: TLRPC.InputMedia): TLObject? = when (media) {
        is TLRPC.TL_inputMediaPhoto -> media.id
        is TLRPC.TL_inputMediaDocument -> media.id
        else -> null
    }

    private fun replyTo(account: Int, threadMsg: MessageObject?, mono: Long): TLRPC.InputReplyTo? {
        val controller = MessagesController.getInstance(account)
        if (mono != 0L) {
            val monoPeer = controller.getInputPeer(mono)
            if (threadMsg != null) {
                return TLRPC.TL_inputReplyToMessage().apply {
                    reply_to_msg_id = threadMsg.id
                    monoforum_peer_id = monoPeer
                    flags = flags or 32
                }
            }
            return TLRPC.TL_inputReplyToMonoForum().apply { monoforum_peer_id = monoPeer }
        }
        return threadMsg?.let { SendMessagesHelper.getInstance(account).createReplyInput(it.id) }
    }

    private fun sendUnit(
        account: Int,
        generation: Long,
        unit: List<MessageObject>,
        peer: TLRPC.InputPeer,
        notify: Boolean,
        scheduleDate: Int,
        threadMsg: MessageObject?,
        mono: Long,
        hideCaption: Boolean,
        transfers: ForwardTransfers?,
    ): Boolean {
        val inputs = unit.mapNotNull { referenceInput(it, transfers) }
        if (inputs.size != unit.size) return false
        val helper = SendMessagesHelper.getInstance(account)
        val invert = unit[0].messageOwner?.invert_media == true
        val reply = replyTo(account, threadMsg, mono)
        val request: TLObject = if (unit.size == 1) {
            TLRPC.TL_messages_sendMedia().also {
                it.peer = peer
                it.media = inputs[0]
                it.random_id = helper.nextRandomId
                it.silent = !notify
                it.invert_media = invert
                it.message = if (hideCaption) "" else unit[0].messageOwner?.message.orEmpty()
                val entities = unit[0].messageOwner?.entities
                if (!hideCaption && !entities.isNullOrEmpty()) {
                    it.entities = entities
                    it.flags = it.flags or 8
                }
                if (reply != null) {
                    it.reply_to = reply
                    it.flags = it.flags or 1
                }
                if (scheduleDate != 0) {
                    it.schedule_date = scheduleDate
                    it.flags = it.flags or 1024
                }
            }
        } else {
            TLRPC.TL_messages_sendMultiMedia().also {
                it.peer = peer
                it.silent = !notify
                it.invert_media = invert
                unit.forEachIndexed { i, msg ->
                    it.multi_media.add(
                        TLRPC.TL_inputSingleMedia().also { single ->
                            single.media = inputs[i]
                            single.random_id = helper.nextRandomId
                            single.message = if (hideCaption) "" else msg.messageOwner?.message.orEmpty()
                            val entities = msg.messageOwner?.entities
                            if (!hideCaption && !entities.isNullOrEmpty()) {
                                single.entities = entities
                                single.flags = single.flags or 1
                            }
                        }
                    )
                }
                if (reply != null) {
                    it.reply_to = reply
                    it.flags = it.flags or 1
                }
                if (scheduleDate != 0) {
                    it.schedule_date = scheduleDate
                    it.flags = it.flags or 1024
                }
            }
        }

        val reused = unit.any { transfers?.media(it) != null }
        var outcome = send(account, generation, request, transfers, scheduleDate)
        if (!reused && !outcome.sent && outcome.errorText != null && FileRefController.isFileRefError(outcome.errorText)) {
            if (refreshReferences(account, generation, unit, inputs)) outcome = send(account, generation, request, transfers, scheduleDate)
        }
        if (!InuHooks.isCurrentSlot(account, generation)) return false
        if (outcome.sent) return true
        // entiny: timeouts and empty responses may still have landed, so a resend would duplicate the post
        if (outcome.errorText == TIMEOUT_ERROR || outcome.errorText == NO_RESPONSE_ERROR) {
            transfers?.markFailed()
            return true
        }
        Log.d(TAG, "reference send refused: ${outcome.errorText}")
        val error = outcome.errorText
        if (transfers != null && error != null && (error.startsWith("FLOOD_WAIT") || error in destinationErrors)) {
            transfers.reportFailure()
            return true
        }
        if (!reused && error != null && (error == "CHAT_FORWARDS_RESTRICTED" || FileRefController.isFileRefError(error))) {
            val now = SystemClock.uptimeMillis()
            failedMessages.entries.removeAll { now - it.value >= REJECT_TTL_MS }
            unit.forEach { failedMessages[messageKey(account, generation, it)] = now }
        }
        return false
    }

    private fun send(account: Int, generation: Long, request: TLObject, transfers: ForwardTransfers?, scheduleDate: Int): Outcome {
        if (!InuHooks.isCurrentSlot(account, generation)) return Outcome(false, null)
        val latch = CountDownLatch(1)
        var sent = false
        var errorText: String? = null
        val connection = ConnectionsManager.getInstance(account)
        if (transfers != null && scheduleDate > 0) {
            val target = transfers.date(scheduleDate)
            when (request) {
                is TLRPC.TL_messages_sendMedia -> request.schedule_date = target
                is TLRPC.TL_messages_sendMultiMedia -> request.schedule_date = target
            }
        }
        val requestId = connection.sendRequest(request) { response, error ->
            if (!InuHooks.isCurrentSlot(account, generation)) {
                latch.countDown()
                return@sendRequest
            }
            if (error == null && response is TLRPC.Updates) {
                MessagesController.getInstance(account).processUpdates(response, false)
                sent = true
            } else {
                errorText = error?.text ?: NO_RESPONSE_ERROR
            }
            latch.countDown()
        }
        if (!await(account, generation, latch, REQUEST_TIMEOUT_MS)) {
            if (!InuHooks.isCurrentSlot(account, generation)) connection.cancelRequest(requestId, false)
            return Outcome(false, TIMEOUT_ERROR)
        }
        return Outcome(sent, errorText)
    }

    private fun refreshReferences(account: Int, generation: Long, unit: List<MessageObject>, inputs: List<TLRPC.InputMedia>): Boolean {
        val latch = CountDownLatch(inputs.size)
        inputs.forEachIndexed { i, media ->
            if (!InuHooks.isCurrentSlot(account, generation)) return false
            val input = inputOf(media)
            if (input == null) {
                latch.countDown()
            } else {
                FileRefController.getInstance(account).requestReference(unit[minOf(i, unit.size - 1)], input, Runnable { latch.countDown() })
            }
        }
        return await(account, generation, latch, REFRESH_TIMEOUT_MS)
    }

    private fun await(account: Int, generation: Long, latch: CountDownLatch, timeoutMs: Long): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (InuHooks.isCurrentSlot(account, generation)) {
            val remaining = end - SystemClock.uptimeMillis()
            if (remaining <= 0L) return false
            if (latch.await(minOf(remaining, 250L), TimeUnit.MILLISECONDS)) return InuHooks.isCurrentSlot(account, generation)
        }
        return false
    }
}
