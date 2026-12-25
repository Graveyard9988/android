package desu.inugram.helpers.feed

import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_iv
import org.telegram.tgnet.tl.TL_stars

object FeedRequestNormalizer {

    @JvmStatic
    fun normalize(currentAccount: Int, request: TLObject?): TLObject? {
        if (request == null) return null
        val controller = FeedController.peekInstance(currentAccount)
        if (controller == null || controller.hasNoSyntheticIds()) return request

        when (request) {
            is TLRPC.TL_messages_sendReaction -> {
                val r = resolveSingle(currentAccount, controller, request.peer, request.msg_id)
                if (r.peer != null) request.peer = r.peer
                request.msg_id = r.id
            }
            is TLRPC.TL_messages_sendPaidReaction -> {
                val r = resolveSingle(currentAccount, controller, request.peer, request.msg_id)
                if (r.peer != null) request.peer = r.peer
                request.msg_id = r.id
            }
            is TLRPC.TL_messages_sendVote -> {
                val r = resolveSingle(currentAccount, controller, request.peer, request.msg_id)
                if (r.peer != null) request.peer = r.peer
                request.msg_id = r.id
            }
            is TLRPC.TL_messages_getPollResults -> {
                val r = resolveSingle(currentAccount, controller, request.peer, request.msg_id)
                if (r.peer != null) request.peer = r.peer
                request.msg_id = r.id
            }
            is TLRPC.TL_messages_getDiscussionMessage -> {
                val r = resolveSingle(currentAccount, controller, request.peer, request.msg_id)
                if (r.peer != null) request.peer = r.peer
                request.msg_id = r.id
            }
            is TLRPC.TL_messages_transcribeAudio -> {
                val r = resolveSingle(currentAccount, controller, request.peer, request.msg_id)
                if (r.peer != null) request.peer = r.peer
                request.msg_id = r.id
            }
            is TL_iv.getRichMessage -> {
                val r = resolveSingle(currentAccount, controller, request.peer, request.id)
                if (r.peer != null) request.peer = r.peer
                request.id = r.id
            }
            is TLRPC.TL_messages_summarizeText -> {
                val r = resolveSingle(currentAccount, controller, request.peer, request.id)
                if (r.peer != null) request.peer = r.peer
                request.id = r.id
            }
            is TLRPC.TL_messages_reportReaction -> {
                val r = resolveSingle(currentAccount, controller, request.peer, request.id)
                if (r.peer != null) request.peer = r.peer
                request.id = r.id
            }
            is TLRPC.TL_messages_getMessagesViews -> {
                resolveList(currentAccount, controller, request.peer, request.id)?.let { request.peer = it }
            }
            is TLRPC.TL_messages_getMessagesReactions -> {
                resolveList(currentAccount, controller, request.peer, request.id)?.let { request.peer = it }
            }
            is TLRPC.TL_messages_getExtendedMedia -> {
                resolveList(currentAccount, controller, request.peer, request.id)?.let { request.peer = it }
            }
            is TLRPC.TL_messages_translateText -> {
                resolveList(currentAccount, controller, request.peer, request.id)?.let { request.peer = it }
            }
            is TLRPC.TL_messages_report -> {
                resolveList(currentAccount, controller, request.peer, request.id)?.let { request.peer = it }
            }
            is TLRPC.TL_messages_forwardMessages -> {
                resolveList(currentAccount, controller, request.from_peer, request.id)?.let { request.from_peer = it }
            }
            is TLRPC.TL_messages_readMessageContents -> {
                resolveIdListOnly(controller, request.id)
            }
            is TLRPC.TL_channels_readMessageContents -> {
                resolveChannelList(currentAccount, controller, request.channel, request.id)?.let { request.channel = it }
            }
            is TLRPC.TL_channels_exportMessageLink -> {
                val currentDialogId = channelDialogId(request.channel)
                val resolvedDialogId = if (currentDialogId != 0L) currentDialogId else controller.resolveRealDialogId(request.id)
                if (resolvedDialogId != 0L) {
                    if (currentDialogId == 0L) {
                        val chat = MessagesController.getInstance(currentAccount).getChat(-resolvedDialogId)
                        if (chat != null) request.channel = MessagesController.getInputChannel(chat)
                    }
                    request.id = controller.resolveRealMessageId(resolvedDialogId, request.id)
                }
            }
            is TLRPC.TL_payments_getPaymentForm -> normalizeInvoice(currentAccount, controller, request.invoice)
            is TL_stars.TL_payments_sendStarsForm -> normalizeInvoice(currentAccount, controller, request.invoice)
        }
        return request
    }

    private class SingleResult(val peer: TLRPC.InputPeer?, val id: Int)

    private fun resolveSingle(
        currentAccount: Int,
        controller: FeedController,
        peer: TLRPC.InputPeer?,
        id: Int,
    ): SingleResult {
        val currentDialogId = peerDialogId(peer)
        val resolvedDialogId = if (currentDialogId != 0L) currentDialogId else controller.resolveRealDialogId(id)
        if (resolvedDialogId == 0L) return SingleResult(null, id)
        val resolvedPeer = if (currentDialogId == 0L) MessagesController.getInstance(currentAccount).getInputPeer(resolvedDialogId) else null
        return SingleResult(resolvedPeer, controller.resolveRealMessageId(resolvedDialogId, id))
    }

    private fun resolveList(
        currentAccount: Int,
        controller: FeedController,
        peer: TLRPC.InputPeer?,
        ids: ArrayList<Int>?,
    ): TLRPC.InputPeer? {
        if (ids == null || ids.isEmpty()) return null
        val currentDialogId = peerDialogId(peer)
        var resolvedDialogId = currentDialogId
        if (resolvedDialogId == 0L) {
            for (i in ids.indices) {
                val candidate = controller.resolveRealDialogId(ids[i])
                if (candidate == 0L) continue
                if (resolvedDialogId == 0L) {
                    resolvedDialogId = candidate
                } else if (resolvedDialogId != candidate) {
                    return null
                }
            }
        }
        if (resolvedDialogId == 0L) return null
        for (i in ids.indices) {
            ids[i] = controller.resolveRealMessageId(resolvedDialogId, ids[i])
        }
        return if (currentDialogId == 0L) MessagesController.getInstance(currentAccount).getInputPeer(resolvedDialogId) else null
    }

    private fun resolveIdListOnly(controller: FeedController, ids: ArrayList<Int>?) {
        if (ids == null || ids.isEmpty()) return
        for (i in ids.indices) {
            val id = ids[i]
            val dialogId = controller.resolveRealDialogId(id)
            if (dialogId != 0L) {
                ids[i] = controller.resolveRealMessageId(dialogId, id)
            }
        }
    }

    private fun resolveChannelList(
        currentAccount: Int,
        controller: FeedController,
        channel: TLRPC.InputChannel?,
        ids: ArrayList<Int>?,
    ): TLRPC.InputChannel? {
        if (ids == null || ids.isEmpty()) return null
        val currentDialogId = channelDialogId(channel)
        var resolvedDialogId = currentDialogId
        if (resolvedDialogId == 0L) {
            for (i in ids.indices) {
                val candidate = controller.resolveRealDialogId(ids[i])
                if (candidate == 0L) continue
                if (resolvedDialogId == 0L) {
                    resolvedDialogId = candidate
                } else if (resolvedDialogId != candidate) {
                    return null
                }
            }
        }
        if (resolvedDialogId == 0L) return null
        for (i in ids.indices) {
            ids[i] = controller.resolveRealMessageId(resolvedDialogId, ids[i])
        }
        if (currentDialogId != 0L) return null
        val chat = MessagesController.getInstance(currentAccount).getChat(-resolvedDialogId) ?: return null
        return MessagesController.getInputChannel(chat)
    }

    private fun normalizeInvoice(currentAccount: Int, controller: FeedController, invoice: TLRPC.InputInvoice?) {
        if (invoice !is TLRPC.TL_inputInvoiceMessage) return
        val r = resolveSingle(currentAccount, controller, invoice.peer, invoice.msg_id)
        if (r.peer != null) invoice.peer = r.peer
        invoice.msg_id = r.id
    }

    private fun peerDialogId(peer: TLRPC.InputPeer?): Long =
        if (peer == null || peer is TLRPC.TL_inputPeerEmpty) 0L else DialogObject.getPeerDialogId(peer)

    private fun channelDialogId(channel: TLRPC.InputChannel?): Long =
        if (channel == null || channel.channel_id == 0L) 0L else -channel.channel_id
}
