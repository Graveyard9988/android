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
    private val DESTINATION_ERRORS = setOf(
        "CHAT_WRITE_FORBIDDEN", "CHAT_SEND_MEDIA_FORBIDDEN", "CHAT_RESTRICTED", "CHAT_ADMIN_REQUIRED",
        "USER_BANNED_IN_CHANNEL", "PEER_ID_INVALID", "TOPIC_CLOSED",
    )

    private val rejectedSources = ConcurrentHashMap<String, Long>()
    private val failedMessages = ConcurrentHashMap.newKeySet<String>()

    fun resetSlot(account: Int) {
        val prefix = "$account:"
        rejectedSources.keys.removeAll { it.startsWith(prefix) }
        failedMessages.removeAll { it.startsWith(prefix) }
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
    ): List<MessageObject> {
        if (!InuHooks.isCurrentSlot(account, generation)) return emptyList()
        if (scheduleRepeatPeriod != 0) return batch
        val peer = MessagesController.getInstance(account).getInputPeer(did) ?: return batch
        val units = splitUnits(batch)
        for ((index, unit) in units.withIndex()) {
            if (!InuHooks.isCurrentSlot(account, generation)) return emptyList()
            // entiny: one unit falling back sends the rest through the download path too, so the order stays
            if (!isEligible(account, generation, unit) || !sendUnit(account, generation, unit, peer, notify, scheduleDate, threadMsg, mono, hideCaption)) {
                return units.drop(index).flatten()
            }
        }
        return emptyList()
    }

    private fun splitUnits(batch: List<MessageObject>): List<List<MessageObject>> {
        val units = ArrayList<List<MessageObject>>()
        var index = 0
        while (index < batch.size) {
            val groupId = batch[index].groupId
            var end = index + 1
            if (groupId != 0L) {
                while (end < batch.size && batch[end].groupId == groupId && end - index < MAX_ALBUM) end++
            }
            units.add(batch.subList(index, end))
            index = end
        }
        return units
    }

    private fun sourceKey(account: Int, generation: Long, message: MessageObject) = "$account:$generation:${message.dialogId}"

    private fun messageKey(account: Int, generation: Long, message: MessageObject) = "$account:$generation:${message.dialogId}:${message.id}"

    private fun isEligible(account: Int, generation: Long, unit: List<MessageObject>): Boolean {
        val now = SystemClock.uptimeMillis()
        return unit.all { msg ->
            val media = msg.messageOwner?.media
            val rejectedAt = rejectedSources[sourceKey(account, generation, msg)]
            (rejectedAt == null || now - rejectedAt > REJECT_TTL_MS) &&
                !failedMessages.contains(messageKey(account, generation, msg)) &&
                !msg.isAnyKindOfSticker && !msg.isVoiceOnce && !msg.isRoundOnce &&
                media != null && media.ttl_seconds == 0 && referenceInput(msg) != null
        }
    }

    private fun referenceInput(message: MessageObject): TLRPC.InputMedia? {
        val media = message.messageOwner?.media ?: return null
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
    ): Boolean {
        val inputs = unit.mapNotNull { referenceInput(it) }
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

        var outcome = send(account, generation, request)
        if (!outcome.sent && outcome.errorText != null && FileRefController.isFileRefError(outcome.errorText)) {
            if (refreshReferences(account, generation, unit, inputs)) outcome = send(account, generation, request)
        }
        if (!InuHooks.isCurrentSlot(account, generation)) return false
        if (outcome.sent) return true
        // entiny: timeouts and empty responses may still have landed, so a resend would duplicate the post
        if (outcome.errorText == TIMEOUT_ERROR || outcome.errorText == NO_RESPONSE_ERROR) return true
        Log.d(TAG, "reference send refused: ${outcome.errorText}")
        if (outcome.errorText != null && FileRefController.isFileRefError(outcome.errorText)) {
            unit.forEach { failedMessages.add(messageKey(account, generation, it)) }
        } else if (isSourceRefusal(outcome.errorText)) {
            // entiny: a refusal about the source usually means the whole chat is protected, so stop trying it for a while
            rejectedSources[sourceKey(account, generation, unit[0])] = SystemClock.uptimeMillis()
        }
        return false
    }

    // entiny: destination rights, rate limits and lost responses say nothing about the source chat
    private fun isSourceRefusal(text: String?): Boolean {
        if (text == null || text == NO_RESPONSE_ERROR) return false
        return !text.startsWith("FLOOD_WAIT") && text !in DESTINATION_ERRORS
    }

    private fun send(account: Int, generation: Long, request: TLObject): Outcome {
        if (!InuHooks.isCurrentSlot(account, generation)) return Outcome(false, null)
        val latch = CountDownLatch(1)
        var sent = false
        var errorText: String? = null
        val connection = ConnectionsManager.getInstance(account)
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
