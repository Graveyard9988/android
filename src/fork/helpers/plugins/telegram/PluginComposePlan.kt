package desu.inugram.helpers.plugins.telegram

import desu.inugram.InuHooks
import desu.inugram.core.plugins.PluginRefusal
import desu.inugram.core.plugins.PluginWire.refuse
import desu.inugram.helpers.plugins.PluginLog
import desu.inugram.helpers.plugins.tl.TlJson
import desu.inugram.helpers.plugins.tl.TlReflect
import org.json.JSONObject
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SendMessageChatArguments
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.SendMessagesHelper.SendMessageParams
import org.telegram.messenger.SendMessagesHelper.SendingMediaInfo
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AlertsCreator
import org.telegram.ui.LaunchActivity

internal object PluginComposePlan {
    private const val SCHEDULE_WHEN_ONLINE = 0x7FFFFFFE
    private const val FORWARD_BATCH = 100
    private const val ALBUM_LIMIT = 10

    fun plan(send: PluginCompose.Send, message: JSONObject, items: List<PluginSends.Item>): PluginCompose.Plan {
        val text = message.getJSONObject("text")
        val caption = text.getString("text")
        val entities = PluginComposeMedia.readEntities(text.optJSONArray("entities"))
        val forward = message.optJSONObject("forward")?.let { planForward(send, it) }
        val taken = ArrayList<PluginCompose.Media>()
        val comment = try {
            planComment(send, caption, entities, items, taken)
        } catch (e: Throwable) {
            for (media in taken) media.upload.discard()
            throw e
        }
        if (comment == null && !PluginComposeMedia.isSameJson(message.opt("reply"), send.message.opt("reply"))) {
            refuse("invalid-argument", "reply: the message has no text or media to reply with")
        }
        return PluginCompose.Plan(taken) { target ->
            val original = send.target
            target.scheduledByPlugin = target.scheduleDate != 0 && original.scheduleDate == 0
            val drawnHere = target.dialogId == original.dialogId && (target.scheduleDate != 0) == (original.scheduleDate != 0) &&
                target.replyToTopMsg?.id == original.replyToTopMsg?.id
            if (!drawnHere || (comment == null && forward == null)) {
                PluginCompose.finishSendTransition(send.account, send.target.dialogId)
            }
            val then = Runnable { forward?.invoke(target, comment != null) }
            if (comment == null) then.run() else comment(target, then)
        }
    }

    private fun planComment(
        send: PluginCompose.Send,
        caption: String,
        entities: ArrayList<TLRPC.MessageEntity>,
        items: List<PluginSends.Item>,
        taken: MutableList<PluginCompose.Media>,
    ): ((PluginCompose.Target, Runnable) -> Unit)? {
        val account = send.account
        val origin = send.origin
        val unchanged = items.size == send.items.size && items.withIndex().all { (at, item) -> item.from == at && PluginComposeMedia.isSameMedia(item.json, send.items[at]) }
        if (origin is PluginCompose.Origin.Params && unchanged) {
            val spoiler = items.firstOrNull()?.json?.takeIf { it.optString("_") == PluginComposeMedia.LOCAL_MEDIA }?.optBoolean("spoiler")
            return { target, then ->
                sendParams(account, origin.params, target, caption, entities, spoiler, PluginCompose.COMPOSED)
                then.run()
            }
        }
        if (items.isEmpty()) {
            if (caption.isEmpty()) return null
            return { target, then ->
                sendText(account, target, caption, entities, origin)
                then.run()
            }
        }
        val locals = ArrayList<PluginSends.Item>()
        val medias = ArrayList<TLRPC.InputMedia>()
        for (at in items.indices) {
            val item = items[at]
            if (item.json.optString("_") == PluginComposeMedia.LOCAL_MEDIA) {
                locals.add(item)
                continue
            }
            val media = try {
                TlJson.fromJson(item.json)
            } catch (e: Exception) {
                refuse("invalid-argument", "media[$at]: ${e.message}")
            }
            medias.add(media as? TLRPC.InputMedia ?: refuse("invalid-argument", "media[$at]: expected an InputMedia or a LocalMedia"))
        }
        if (locals.isEmpty()) return { target, then -> sendRequest(account, target, caption, entities, medias, then) }
        val splice = if (medias.isEmpty()) null else items.map { item -> item.json.takeUnless { it.optString("_") == PluginComposeMedia.LOCAL_MEDIA } }
        if (splice != null && items.size > ALBUM_LIMIT) refuse("unsupported", "media: an album holds at most $ALBUM_LIMIT items")
        val claimed = locals.filter { it.from >= 0 }.mapNotNullTo(HashSet()) { it.json.optString("id").toLongOrNull() }
        val files = locals.map { item -> if (item.from >= 0) null else PluginComposeMedia.claimUpload(send, PluginComposeMedia.takeLocal(item.json), claimed).also(taken::add) }
        val spoilers = locals.map { it.json.optBoolean("spoiler") }
        when (origin) {
            is PluginCompose.Origin.Media -> {
                val used = HashSet<SendingMediaInfo>()
                val infos = locals.mapIndexed { at, item ->
                    val info = files[at]?.let(PluginComposeMedia::createInfo) ?: origin.infos[item.from].let { if (used.add(it)) it else PluginComposeMedia.copyInfo(it) }
                    info.hasMediaSpoilers = spoilers[at]
                    info
                }
                for ((at, info) in infos.withIndex()) {
                    if (at == 0) {
                        info.caption = caption
                        info.entities = entities
                    } else if (info === origin.infos.first()) {
                        info.caption = null
                        info.entities = null
                    }
                }
                return { target, then ->
                    val arguments = PluginCompose.bindArguments(PluginCompose.Bound(account, null, splice, then), infos.size, target)
                    origin.resume.send(ArrayList(infos), target.dialogId, target.replyToMsg, target.replyToTopMsg, target.quote, target.notify, target.scheduleDate, arguments)
                }
            }
            is PluginCompose.Origin.Documents -> {
                val documents = locals.mapIndexed { at, item ->
                    files[at]?.let { PluginCompose.Document(it.path.absolutePath, it.path.absolutePath, null) } ?: origin.documents[item.from]
                }
                val paths = documents.filter { it.uri == null }
                val uris = documents.mapNotNull { it.uri }
                return { target, then ->
                    val arguments = PluginCompose.bindArguments(PluginCompose.Bound(account, null, splice, then), documents.size, target)
                    origin.resume.send(
                        paths.mapNotNullTo(ArrayList()) { it.path }.takeIf { it.isNotEmpty() },
                        paths.mapTo(ArrayList()) { it.originalPath ?: it.path!! }.takeIf { it.isNotEmpty() },
                        ArrayList(uris).takeIf { it.isNotEmpty() },
                        caption,
                        entities,
                        target.dialogId,
                        target.replyToMsg,
                        target.replyToTopMsg,
                        target.quote,
                        target.notify,
                        target.scheduleDate,
                        arguments,
                    )
                }
            }
            else -> {
                if (files.any { it == null }) {
                    if (origin !is PluginCompose.Origin.Params || files.size != 1) refuse("unsupported", "media: a send's own file cannot go with a LocalMedia")
                    return { target, then ->
                        sendParams(account, origin.params, target, caption, entities, spoilers[0], PluginCompose.bindArguments(PluginCompose.Bound(account, null, splice, then), 1, target))
                    }
                }
                val created = files.filterNotNull()
                if (created.size == 1) return { target, then -> sendFile(account, target, caption, entities, created[0], spoilers[0], origin, splice, then) }
                return { target, then -> sendFiles(account, target, caption, entities, created, spoilers, splice, then) }
            }
        }
    }

    private fun sendFile(
        account: Int,
        target: PluginCompose.Target,
        caption: String,
        entities: ArrayList<TLRPC.MessageEntity>,
        media: PluginCompose.Media,
        spoiler: Boolean,
        origin: PluginCompose.Origin,
        splice: List<JSONObject?>?,
        then: Runnable,
    ) {
        val params = PluginOptimisticSend.createMediaParams(
            account, media.path, media.name, media.mime, media.asDocument, media.described,
            target.dialogId, target.replyToMsg, target.replyToTopMsg, caption, entities, HashMap(), target.notify, target.scheduleDate,
        )
        params.replyQuote = target.quote
        params.hasMediaSpoilers = spoiler
        params.sendMessageChatArguments = PluginCompose.bindArguments(PluginCompose.Bound(account, media, splice, then), 1, target)
        inheritParams(params, origin, target)
        SendMessagesHelper.getInstance(account).sendMessage(params)
    }

    private fun sendFiles(
        account: Int,
        target: PluginCompose.Target,
        caption: String,
        entities: ArrayList<TLRPC.MessageEntity>,
        medias: List<PluginCompose.Media>,
        spoilers: List<Boolean>,
        splice: List<JSONObject?>?,
        then: Runnable,
    ) {
        val instance = AccountInstance.getInstance(account)
        val arguments = PluginCompose.bindArguments(PluginCompose.Bound(account, null, splice, then), medias.size, target)
        if (medias.all { PluginOptimisticSend.asPhoto(it.mime, it.asDocument) || (!it.asDocument && it.mime.startsWith("video/")) }) {
            val infos = medias.mapIndexedTo(ArrayList()) { at, it -> PluginComposeMedia.createInfo(it).apply { hasMediaSpoilers = spoilers[at] } }
            infos[0].caption = caption
            infos[0].entities = entities
            SendMessagesHelper.prepareSendingMedia(
                instance, infos, target.dialogId, target.replyToMsg, target.replyToTopMsg, null, target.quote,
                false, true, null, null, target.notify, target.scheduleDate, 0, 0, false, null, arguments, 0, false, 0, 0, null, null, false,
            )
        } else {
            val paths = medias.mapTo(ArrayList()) { it.path.absolutePath }
            SendMessagesHelper.prepareSendingDocuments(
                instance, paths, ArrayList(paths), null, caption, entities, null, target.dialogId, target.replyToMsg, target.replyToTopMsg,
                null, target.quote, null, target.notify, target.scheduleDate, 0, null, arguments, 0, false, 0, 0, null, null, null, null, false,
            )
        }
    }

    private fun sendParams(
        account: Int,
        params: SendMessageParams,
        target: PluginCompose.Target,
        caption: String,
        entities: ArrayList<TLRPC.MessageEntity>,
        spoiler: Boolean?,
        arguments: SendMessageChatArguments,
    ) {
        params.peer = target.dialogId
        params.replyToMsg = target.replyToMsg
        params.replyToTopMsg = target.replyToTopMsg
        params.replyQuote = target.quote
        params.notify = target.notify
        params.scheduleDate = target.scheduleDate
        if (params.message != null) params.message = caption else params.caption = caption
        params.entities = entities
        spoiler?.let { params.hasMediaSpoilers = it }
        params.sendMessageChatArguments = arguments
        if (target.scheduledByPlugin) PluginCompose.markScheduled(params)
        SendMessagesHelper.getInstance(account).sendMessage(params)
    }

    private fun sendText(account: Int, target: PluginCompose.Target, text: String, entities: ArrayList<TLRPC.MessageEntity>, origin: PluginCompose.Origin?) {
        val params = SendMessageParams.of(text, target.dialogId, target.replyToMsg, target.replyToTopMsg, null, true, entities, null, null, target.notify, target.scheduleDate, 0, null, false)
        params.replyQuote = target.quote
        params.sendMessageChatArguments = PluginCompose.COMPOSED
        if (target.scheduledByPlugin) PluginCompose.markScheduled(params)
        origin?.let { inheritParams(params, it, target) }
        SendMessagesHelper.getInstance(account).sendMessage(params)
    }

    private fun inheritParams(params: SendMessageParams, origin: PluginCompose.Origin, target: PluginCompose.Target) {
        val original = (origin as? PluginCompose.Origin.Params)?.params ?: return
        if (original.peer != target.dialogId) return
        params.monoForumPeer = original.monoForumPeer
        params.suggestionParams = original.suggestionParams
        params.effect_id = original.effect_id
        params.payStars = original.payStars
    }

    fun sendText(account: Int, message: JSONObject) {
        val text = message.getJSONObject("text")
        val caption = text.getString("text")
        if (caption.isEmpty()) return
        val entities = try {
            PluginComposeMedia.readEntities(text.optJSONArray("entities"))
        } catch (e: PluginRefusal) {
            return PluginLog.HOST.w("compose", "a send's text was not sent: ${PluginComposeMedia.readRefusal(e)}")
        }
        resolveTarget(account, message, { PluginLog.HOST.w("compose", "a send's text was not sent: $it") }) { target ->
            sendText(account, target, caption, entities, null)
        }
    }

    private fun sendRequest(
        account: Int,
        target: PluginCompose.Target,
        caption: String,
        entities: ArrayList<TLRPC.MessageEntity>,
        medias: List<TLRPC.InputMedia>,
        then: Runnable,
    ) {
        val peer = MessagesController.getInstance(account).getInputPeer(target.dialogId)
        val replyTo = createReplyTo(account, target)
        val single = medias.singleOrNull()
        val request: TLObject = if (single != null) {
            TLRPC.TL_messages_sendMedia().apply {
                this.peer = peer
                media = single
                message = caption
                this.entities = entities
                random_id = Utilities.random.nextLong()
                silent = !target.notify
                schedule_date = target.scheduleDate
                reply_to = replyTo
            }
        } else {
            TLMethod_messages_sendMultiMedia().apply {
                this.peer = peer
                silent = !target.notify
                schedule_date = target.scheduleDate
                reply_to = replyTo
                for ((at, media) in medias.withIndex()) {
                    multi_media.add(TLGen_InputSingleMedia().apply {
                        this.media = media
                        random_id = Utilities.random.nextLong()
                        message = if (at == 0) caption else ""
                        this.entities = if (at == 0) entities else ArrayList()
                    })
                }
            }
        }
        TlReflect.syncFlagsDeep(request)
        PluginRpc.resolveAlbumMedia(account, request) { error ->
            if (error == null) return@resolveAlbumMedia sendPlain(account, request) { AndroidUtilities.runOnUIThread(then) }
            AndroidUtilities.runOnUIThread {
                AlertsCreator.processError(account, error, null, request)
                then.run()
            }
        }
        PluginCompose.finishSendTransition(account, target.dialogId)
    }

    private fun sendPlain(account: Int, request: TLObject, done: () -> Unit = {}) {
        val flags = ConnectionsManager.RequestFlagCanCompress or ConnectionsManager.RequestFlagInvokeAfter
        PluginRpc.sendWithoutInterceptors(account, request, flags) { response, error ->
            if (response is TLGen_Updates) MessagesController.getInstance(account).processUpdates(response, false)
            if (error != null) AndroidUtilities.runOnUIThread { AlertsCreator.processError(account, error, null, request) }
            done()
        }
    }

    fun createReplyTo(account: Int, target: PluginCompose.Target): TLGen_InputReplyTo? {
        val replied = target.replyToMsg ?: target.replyToTopMsg ?: return null
        val controller = MessagesController.getInstance(account)
        val peer = controller.getInputPeer(target.dialogId)
        val replyTo = SendMessagesHelper.getInstance(account).createReplyInput(peer, replied.id, target.replyToTopMsg?.id ?: 0, target.quote)
        if (replyTo is TLGen_InputReplyTo_inputReplyToMessage && replyTo.reply_to_peer_id == null && replied.dialogId != target.dialogId) {
            replyTo.reply_to_peer_id = controller.getInputPeer(replied.dialogId)
        }
        return replyTo
    }

    private fun planForward(send: PluginCompose.Send, json: JSONObject): (PluginCompose.Target, Boolean) -> Unit {
        val account = send.account
        val ids = json.optJSONArray("messageIds") ?: refuse("invalid-argument", "forward.messageIds: expected an array of message ids")
        if (ids.length() == 0) refuse("invalid-argument", "forward.messageIds: expected at least one message id; set forward to null to send none")
        val read = (0 until ids.length()).map { readMessageId(ids.opt(it), "forward.messageIds[$it]") }
        val mode = json.optString("mode")
        if (mode != "normal" && mode != "hide-sender" && mode != "hide-caption") {
            refuse("invalid-argument", "forward.mode: expected 'normal', 'hide-sender' or 'hide-caption', got '$mode'")
        }
        val sourceDialogId = PeerSpecs.toSimpleDialogId(readMarkedPeer(json.opt("peer"), "forward.peer"))
        val call = send.forward
        return { commented, behind ->
            val date = commented.scheduleDate
            val target = if (behind && date != 0 && date != SCHEDULE_WHEN_ONLINE) {
                PluginCompose.Target(commented.dialogId, null, commented.replyToTopMsg, null, commented.notify, date + 1).also {
                    it.scheduledByPlugin = commented.scheduledByPlugin
                }
            } else {
                commented
            }
            val known = call?.messages.orEmpty().filter { it.dialogId == sourceDialogId }.associateBy { it.id }
            if (read.all(known::containsKey)) {
                forward(account, read.map(known::getValue), target, mode, call, send.target.dialogId)
            } else {
                PluginReads.loadLocalMessages(account, sourceDialogId, read) { found ->
                    AndroidUtilities.runOnUIThread {
                        if (read.all(found::containsKey)) {
                            forward(account, read.map { MessageObject(account, found.getValue(it), true, true) }, target, mode, call, send.target.dialogId)
                        } else {
                            sendPlainForward(account, sourceDialogId, read, target, mode)
                        }
                    }
                }
            }
        }
    }

    private fun forward(
        account: Int,
        sources: List<MessageObject>,
        target: PluginCompose.Target,
        mode: String,
        call: PluginCompose.ForwardCall?,
        originDialogId: Long,
    ) {
        val same = target.dialogId == originDialogId
        var result = 0
        PluginCompose.withForwardingScheduled(target.scheduledByPlugin) {
            PluginCompose.resending {
                result = SendMessagesHelper.getInstance(account).sendMessage(
                    ArrayList(sources),
                    target.dialogId,
                    mode != "normal",
                    mode == "hide-caption",
                    target.notify,
                    target.scheduleDate,
                    call?.scheduleRepeatPeriod ?: 0,
                    target.replyToTopMsg,
                    call?.videoTimestamp ?: -1,
                    call?.payStars?.takeIf { same } ?: 0L,
                    call?.monoForumPeerId?.takeIf { same } ?: 0L,
                    call?.suggestionParams?.takeIf { same },
                )
            }
        }
        if (result != 0) LaunchActivity.getSafeLastFragment()?.let { AlertsCreator.showSendMediaAlert(result, it, null) }
    }

    private fun sendPlainForward(account: Int, sourceDialogId: Long, ids: List<Int>, target: PluginCompose.Target, mode: String) {
        val controller = MessagesController.getInstance(account)
        for (batch in ids.chunked(FORWARD_BATCH)) {
            val request = TLMethod_messages_forwardMessages()
            request.from_peer = controller.getInputPeer(sourceDialogId)
            request.to_peer = controller.getInputPeer(target.dialogId)
            request.id.addAll(batch)
            for (unused in batch) request.random_id.add(Utilities.random.nextLong())
            request.drop_author = mode != "normal"
            request.drop_media_captions = mode == "hide-caption"
            request.silent = !target.notify
            request.schedule_date = target.scheduleDate
            request.top_msg_id = target.replyToTopMsg?.id ?: 0
            TlReflect.syncFlagsDeep(request)
            sendPlain(account, request)
        }
    }

    fun resolveTarget(send: PluginCompose.Send, message: JSONObject, fail: (String) -> Unit, done: (PluginCompose.Target) -> Unit) {
        val kept = PluginComposeMedia.isSameJson(message.opt("peer"), send.message.opt("peer")) &&
            PluginComposeMedia.isSameJson(message.opt("reply"), send.message.opt("reply")) &&
            PluginComposeMedia.isSameJson(message.opt("topicId"), send.message.opt("topicId"))
        if (!kept) return resolveTarget(send.account, message, fail, done)
        val original = send.target
        done(PluginCompose.Target(original.dialogId, original.replyToMsg, original.replyToTopMsg, original.quote, !message.optBoolean("silent"), message.optInt("scheduleDate")))
    }

    private fun resolveTarget(account: Int, message: JSONObject, fail: (String) -> Unit, done: (PluginCompose.Target) -> Unit) {
        val notify = !message.optBoolean("silent")
        val scheduleDate = message.optInt("scheduleDate")
        val controller = MessagesController.getInstance(account)
        val reply = message.optJSONObject("reply")
        val input = TLGen_InputReplyTo_inputReplyToMessage()
        val dialogId = try {
            val dialogId = readCachedPeer(controller, message.opt("peer"), "peer")
            input.top_msg_id = if (message.isNull("topicId")) 0 else readMessageId(message.opt("topicId"), "topicId")
            input.reply_to_msg_id = reply?.let { readMessageId(it.opt("messageId"), "reply.messageId") } ?: input.top_msg_id
            if (reply != null && !reply.isNull("peer")) {
                input.reply_to_peer_id = controller.getInputPeer(readCachedPeer(controller, reply.opt("peer"), "reply.peer"))
            }
            reply?.optJSONObject("quote")?.let { quote ->
                input.quote_text = quote.getString("text")
                input.quote_entities = PluginComposeMedia.readEntities(quote.optJSONArray("entities"))
                input.quote_offset = quote.optInt("offset")
            }
            dialogId
        } catch (e: PluginRefusal) {
            return fail(PluginComposeMedia.readRefusal(e))
        }
        if (input.reply_to_msg_id == 0) return AndroidUtilities.runOnUIThread { done(PluginCompose.Target(dialogId, null, null, null, notify, scheduleDate)) }
        resolveReply(account, dialogId, input) { replied, top, quote ->
            done(PluginCompose.Target(dialogId, replied, top, quote, notify, scheduleDate))
        }
    }

    private fun readCachedPeer(controller: MessagesController, value: Any?, what: String): Long {
        val dialogId = PeerSpecs.toSimpleDialogId(readMarkedPeer(value, what))
        if (DialogObject.isEncryptedDialog(dialogId) || controller.getUserOrChat(dialogId) == null) {
            refuse("not-found", "$what: $value is not a chat this account knows")
        }
        return dialogId
    }

    private fun readMarkedPeer(value: Any?, what: String): Long =
        (value as? Number)?.toLong()?.takeIf { it != 0L } ?: refuse("invalid-argument", "$what: expected a peer id, got $value")

    private fun readMessageId(value: Any?, what: String): Int =
        (value as? Int)?.takeIf { it > 0 } ?: refuse("invalid-argument", "$what: expected a positive integer, got $value")

    private fun resolveReply(
        account: Int,
        dialogId: Long,
        reply: TLGen_InputReplyTo_inputReplyToMessage,
        done: (MessageObject, MessageObject?, ChatActivity.ReplyQuote?) -> Unit,
    ) {
        val generation = InuHooks.slotGeneration(account)
        val repliedDialogId = reply.reply_to_peer_id?.let { PluginRpc.getDialogId(account, it) } ?: dialogId
        PluginReads.loadLocalMessages(account, repliedDialogId, listOf(reply.reply_to_msg_id)) repliedLoad@{ replied ->
            if (!InuHooks.isCurrentSlot(account, generation)) return@repliedLoad
            val topIds = listOfNotNull(reply.top_msg_id.takeIf { it != 0 })
            PluginReads.loadLocalMessages(account, dialogId, topIds) { tops ->
                AndroidUtilities.runOnUIThread {
                    if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                    val repliedObject = toMessageObject(account, repliedDialogId, reply.reply_to_msg_id, replied[reply.reply_to_msg_id])
                    val topObject = topIds.firstOrNull()?.let { toMessageObject(account, dialogId, it, tops[it]) }
                    val quote = reply.quote_text?.takeIf { it.isNotEmpty() }?.let { text ->
                        ChatActivity.ReplyQuote.from(repliedObject, reply.quote_offset, reply.quote_offset + text.length)?.also {
                            it.text = text
                            it.entities = reply.quote_entities?.let(::ArrayList)
                            it.start = reply.quote_offset
                        }
                    }
                    done(repliedObject, topObject, quote)
                }
            }
        }
    }

    private fun toMessageObject(account: Int, dialogId: Long, id: Int, found: TLRPC.Message?): MessageObject {
        val message = found ?: TLRPC.TL_message().apply {
            this.id = id
            peer_id = MessagesController.getInstance(account).getPeer(dialogId)
            dialog_id = dialogId
            message = ""
        }
        return MessageObject(account, message, false, false)
    }
}
