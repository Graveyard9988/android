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
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.TLMethod
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*

// entiny: sends copies by server reference (no download, no re-upload) and leaves the rest to the download path, idea from NagramXTurbo (@temporaryna)
internal object RestrictedReferenceSender {
    private const val TAG = "InuRefForward"
    private const val REQUEST_TIMEOUT_MS = 60_000L
    private const val REFRESH_TIMEOUT_MS = 30_000L
    private const val REJECT_TTL_MS = 10 * 60 * 1000L
    private const val PHOTO_COPY_WAIT_MS = 15_000L
    private const val PHOTO_COPY_FORGET_MS = 60_000L
    private const val MAX_ALBUM = 10
    private const val TIMEOUT_ERROR = "TIMEOUT"
    private const val NO_RESPONSE_ERROR = "NO_RESPONSE"
    private val DESTINATION_ERRORS = setOf(
        "CHAT_WRITE_FORBIDDEN", "CHAT_SEND_MEDIA_FORBIDDEN", "CHAT_RESTRICTED", "CHAT_ADMIN_REQUIRED",
        "USER_BANNED_IN_CHANNEL", "PEER_ID_INVALID", "TOPIC_CLOSED",
    )

    private val failedMessages = ConcurrentHashMap<String, Long>()
    private val uploadingPhotos = ConcurrentHashMap<String, Long>()

    fun resetSlot(account: Int) {
        val prefix = "$account:"
        failedMessages.keys.removeAll { it.startsWith(prefix) }
        uploadingPhotos.keys.removeAll { it.startsWith(prefix) }
    }

    private class Reference(val input: TLRPC.InputMedia, val parent: Any)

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
            val copies = unit.mapNotNull { msg ->
                transfers?.media(msg)?.let { sent ->
                    val media = sent.media
                    referenceInput(msg, media?.photo as? TLRPC.TL_photo, media?.document as? TLRPC.TL_document)
                        ?.let { Reference(it, MessageObject(account, sent, false, false)) }
                } ?: sentCopy(account, msg) ?: if (transfers == null) awaitPhotoCopy(account, generation, msg) else null
            }
            if (!InuHooks.isCurrentSlot(account, generation)) return emptyList()
            if (copies.size == unit.size && sendUnit(account, generation, unit, copies, true, peer, notify, scheduleDate, threadMsg, mono, hideCaption, transfers)) continue
            val sources = unit.mapNotNull { sourceReference(it) }
            // entiny: one unit falling back sends the rest through the download path too, so the order stays
            if (!isEligible(account, generation, unit) || !sendUnit(account, generation, unit, sources, false, peer, notify, scheduleDate, threadMsg, mono, hideCaption, transfers)) {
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

    private fun isEligible(account: Int, generation: Long, unit: List<MessageObject>): Boolean {
        val now = SystemClock.uptimeMillis()
        return unit.all { msg ->
            val rejectedAt = failedMessages[messageKey(account, generation, msg)]
            (rejectedAt == null || now - rejectedAt > REJECT_TTL_MS) &&
                isReusable(msg) && sourceReference(msg) != null
        }
    }

    private fun isReusable(message: MessageObject): Boolean {
        val media = message.messageOwner?.media ?: return false
        return media.ttl_seconds == 0 && !message.isAnyKindOfSticker && !message.isVoiceOnce && !message.isRoundOnce
    }

    fun sentCopyKey(message: MessageObject): String? {
        if (!isReusable(message)) return null
        val media = message.messageOwner.media ?: return null
        (media.photo as? TLRPC.TL_photo)?.let { return "inu_copy_photo_${it.id}" }
        return (media.document as? TLRPC.TL_document)?.let { "inu_copy_document_${it.id}" }
    }

    private fun sentCopy(account: Int, message: MessageObject): Reference? {
        val key = sentCopyKey(message) ?: return null
        val types = if (message.messageOwner.media?.photo is TLRPC.TL_photo) {
            intArrayOf(MessagesStorage.SENT_FILE_TYPE_PHOTO)
        } else {
            intArrayOf(MessagesStorage.SENT_FILE_TYPE_AUDIO, MessagesStorage.SENT_FILE_TYPE_VIDEO)
        }
        for (type in types) {
            val sent = MessagesStorage.getInstance(account).getSentFile(key, type) ?: continue
            val input = referenceInput(message, sent[0] as? TLRPC.TL_photo, sent[0] as? TLRPC.TL_document) ?: continue
            return Reference(input, sent[1] ?: continue)
        }
        return null
    }

    fun onPhotoUploadStarted(account: Int, key: String) {
        val now = SystemClock.uptimeMillis()
        uploadingPhotos.values.removeAll { now - it > PHOTO_COPY_FORGET_MS }
        uploadingPhotos.putIfAbsent("$account:$key", now)
    }

    // entiny: every re-uploaded photo is a new file, so stock cannot share its upload between recipients
    private fun awaitPhotoCopy(account: Int, generation: Long, message: MessageObject): Reference? {
        val startedAt = uploadingPhotos["$account:${sentCopyKey(message) ?: return null}"] ?: return null
        while (InuHooks.isCurrentSlot(account, generation) && SystemClock.uptimeMillis() - startedAt < PHOTO_COPY_WAIT_MS) {
            SystemClock.sleep(250L)
            sentCopy(account, message)?.let { return it }
        }
        return null
    }

    private fun sourceReference(message: MessageObject): Reference? {
        val media = message.messageOwner?.media ?: return null
        val input = referenceInput(message, media.photo as? TLRPC.TL_photo, media.document as? TLRPC.TL_document) ?: return null
        return Reference(input, message)
    }

    private fun referenceInput(message: MessageObject, photo: TLRPC.TL_photo?, document: TLRPC.TL_document?): TLRPC.InputMedia? {
        if (photo != null) {
            if (photo.id == 0L || photo.access_hash == 0L || photo.file_reference == null || photo.file_reference.isEmpty()) return null
            return TLRPC.TL_inputMediaPhoto().apply {
                id = TLGen_InputPhoto_inputPhoto().also {
                    it.id = photo.id
                    it.access_hash = photo.access_hash
                    it.file_reference = photo.file_reference
                }
                spoiler = message.hasMediaSpoilers()
            }
        }
        if (document == null) return null
        if (document.id == 0L || document.access_hash == 0L || document.file_reference == null || document.file_reference.isEmpty()) return null
        return TLRPC.TL_inputMediaDocument().apply {
            id = TLGen_InputDocument_inputDocument().also {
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

    private fun replyTo(account: Int, threadMsg: MessageObject?, mono: Long): TLGen_InputReplyTo? {
        val controller = MessagesController.getInstance(account)
        if (mono != 0L) {
            val monoPeer = controller.getInputPeer(mono)
            if (threadMsg != null) {
                return TLGen_InputReplyTo_inputReplyToMessage().apply {
                    reply_to_msg_id = threadMsg.id
                    monoforum_peer_id = monoPeer
                    flags = flags or 32
                }
            }
            return TLGen_InputReplyTo_inputReplyToMonoForum().apply { monoforum_peer_id = monoPeer }
        }
        return threadMsg?.let { SendMessagesHelper.getInstance(account).createReplyInput(it.id) }
    }

    private fun sendUnit(
        account: Int,
        generation: Long,
        unit: List<MessageObject>,
        references: List<Reference>,
        copies: Boolean,
        peer: TLGen_InputPeer,
        notify: Boolean,
        scheduleDate: Int,
        threadMsg: MessageObject?,
        mono: Long,
        hideCaption: Boolean,
        transfers: ForwardTransfers?,
    ): Boolean {
        if (references.size != unit.size) return false
        val inputs = references.map { it.input }
        val helper = SendMessagesHelper.getInstance(account)
        val invert = unit[0].messageOwner?.invert_media == true
        val reply = replyTo(account, threadMsg, mono)
        val request: TLMethod<*> = if (unit.size == 1) {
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
            TLMethod_messages_sendMultiMedia().also {
                it.peer = peer
                it.silent = !notify
                it.invert_media = invert
                unit.forEachIndexed { i, msg ->
                    it.multi_media.add(
                        TLGen_InputSingleMedia().also { single ->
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

        var outcome = send(account, generation, request, transfers, scheduleDate)
        if (!outcome.sent && outcome.errorText != null && FileRefController.isFileRefError(outcome.errorText)) {
            if (refreshReferences(account, generation, references)) outcome = send(account, generation, request, transfers, scheduleDate)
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
        if (transfers != null && error != null && (error.startsWith("FLOOD_WAIT") || error in DESTINATION_ERRORS)) {
            transfers.reportFailure()
            return true
        }
        if (!copies && error != null && (error == "CHAT_FORWARDS_RESTRICTED" || FileRefController.isFileRefError(error))) {
            val now = SystemClock.uptimeMillis()
            failedMessages.entries.removeAll { now - it.value >= REJECT_TTL_MS }
            unit.forEach { failedMessages[messageKey(account, generation, it)] = now }
        }
        return false
    }

    private fun send(account: Int, generation: Long, request: TLMethod<*>, transfers: ForwardTransfers?, scheduleDate: Int): Outcome {
        if (!InuHooks.isCurrentSlot(account, generation)) return Outcome(false, null)
        val latch = CountDownLatch(1)
        var sent = false
        var errorText: String? = null
        val connection = ConnectionsManager.getInstance(account)
        if (transfers != null && scheduleDate > 0) {
            val target = transfers.date(scheduleDate)
            when (request) {
                is TLRPC.TL_messages_sendMedia -> request.schedule_date = target
                is TLMethod_messages_sendMultiMedia -> request.schedule_date = target
            }
        }
        val requestId = connection.sendRequest(request) { response, error ->
            if (!InuHooks.isCurrentSlot(account, generation)) {
                latch.countDown()
                return@sendRequest
            }
            if (error == null && response is TLGen_Updates) {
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

    private fun refreshReferences(account: Int, generation: Long, references: List<Reference>): Boolean {
        val latch = CountDownLatch(references.size)
        references.forEach { reference ->
            if (!InuHooks.isCurrentSlot(account, generation)) return false
            val input = inputOf(reference.input)
            if (input == null) {
                latch.countDown()
            } else {
                FileRefController.getInstance(account).requestReference(reference.parent, input, Runnable { latch.countDown() })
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
