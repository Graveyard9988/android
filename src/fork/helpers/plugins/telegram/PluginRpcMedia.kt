package desu.inugram.helpers.plugins.telegram

import android.os.Looper
import desu.inugram.core.plugins.PluginRefusal
import desu.inugram.core.plugins.PluginWire
import desu.inugram.helpers.plugins.EngineDispatch
import desu.inugram.helpers.plugins.PluginLog
import desu.inugram.helpers.plugins.tl.TlJson
import desu.inugram.helpers.plugins.tl.TlReflect
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*
import org.telegram.ui.ChatActivity

internal object PluginRpcMedia {
    class OptimisticMessages(
        val account: Int,
        val messages: List<MessageObject>,
        val drawn: List<Pair<TLRPC.InputMedia, Long>>,
        val draft: DraftKey?,
        val splice: List<JSONObject?>?,
    ) {
        val sentScheduled = messages.firstOrNull()?.scheduled == true
    }

    class DraftKey(val dialogId: Long, val threadId: Long)

    class OptimisticText(val text: String, val entities: ArrayList<TLRPC.MessageEntity>)

    class Restructure(val slots: List<MessageObject?>) {
        val drawn = arrayOfNulls<MessageObject>(slots.size)
    }

    private class SendFields(
        val peer: TLGen_InputPeer?,
        val replyTo: TLGen_InputReplyTo?,
        val silent: Boolean,
        val scheduleDate: Int,
    )

    private const val TTL_PERIOD_FLAG = 33554432
    private const val VERDICT_TTL_MILLIS = 30_000L
    private const val SHARED_SEND_FLAGS = TLObject.FLAG_0 or TLObject.FLAG_10 or TLObject.FLAG_13 or TLObject.FLAG_17 or TLObject.FLAG_18 or TLObject.FLAG_21
    private val IMMUTABLE_UPLOADED_KEYS = arrayOf("peer", "reply", "forward", "topicId", "scheduleDate")
    private val SENT_EVENTS = intArrayOf(NotificationCenter.messageReceivedByServer, NotificationCenter.messageReceivedByServer2)

    private val droppedSends: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val settledSends: MutableSet<TLRPC.Message> = Collections.synchronizedSet(Collections.newSetFromMap(IdentityHashMap()))
    private val optimisticMessagesByRequest = IdentityHashMap<TLObject, OptimisticMessages>()

    @Volatile
    var hasOptimistic = false
        private set

    fun bindOptimisticMessages(request: TLObject, account: Int, messages: ArrayList<MessageObject>) {
        val splice = PluginCompose.onBound(request, account, messages)
        if (messages.any { PluginOptimisticSend.claimRequest(request, it) }) return PluginRpc.markBypassed(request)
        val drawn = readDrawnMedia(request) ?: return
        if (messages.isEmpty()) return
        val peer = PeerSpecs.toMarkedPeerId(MessagesController.getInstance(account), messages[0].dialogId)
        if (splice == null && !PluginSends.mayIntercept(true, PluginSends.Probe(account, peer, collectTexts(request)?.firstOrNull()?.text, true, messages.mapNotNullTo(HashSet()) { PluginSends.readMediaKind(it.messageOwner.media) }, false))) return
        synchronized(optimisticMessagesByRequest) {
            optimisticMessagesByRequest[request] = OptimisticMessages(account, messages.toList(), drawn, draftAwaitingClear(account, messages[0]), splice)
            hasOptimistic = true
        }
    }

    fun takeOptimisticMessages(request: TLObject): OptimisticMessages? =
        synchronized(optimisticMessagesByRequest) {
            optimisticMessagesByRequest.remove(request).also { hasOptimistic = optimisticMessagesByRequest.isNotEmpty() }
        }

    fun getDialogId(account: Int, peer: TLGen_InputPeer?): Long =
        if (peer is TLGen_InputPeer_inputPeerSelf) UserConfig.getInstance(account).clientUserId else DialogObject.getPeerDialogId(peer)

    private fun readSendFields(request: TLObject): SendFields? = when (request) {
        is TLRPC.TL_messages_sendMedia -> SendFields(request.peer, request.reply_to, request.silent, request.schedule_date)
        is TLMethod_messages_sendMultiMedia -> SendFields(request.peer, request.reply_to, request.silent, request.schedule_date)
        else -> null
    }

    private fun draftAwaitingClear(account: Int, message: MessageObject): DraftKey? {
        val dialogId = message.dialogId
        if (dialogId == 0L) return null
        val threadId = getDraftThreadId(message.messageOwner)
        val existing = MediaDataController.getInstance(account).getDraft(dialogId, threadId) ?: return null
        return if (existing is TLGen_DraftMessage_draftMessageEmpty) null else DraftKey(dialogId, threadId)
    }

    private fun getDraftThreadId(message: TLRPC.Message?): Long {
        val replyTo = message?.reply_to ?: return 0L
        return if ((replyTo.flags and 2) != 0) replyTo.reply_to_top_id.toLong() else 0L
    }

    fun clearServerDraft(account: Int, draft: DraftKey) {
        AndroidUtilities.runOnUIThread {
            MediaDataController.getInstance(account)
                .saveDraft(draft.dialogId, draft.threadId, "", null, null, null, null, 0L, false, true)
        }
    }

    fun handleDroppedSend(
        helper: SendMessagesHelper,
        account: Int,
        message: TLRPC.Message,
        scheduled: Boolean,
    ): Boolean {
        if (settledSends.remove(message)) return true
        if (!droppedSends.remove(PluginRpc.accountKey(account, message.id))) return false
        removeDroppedMessage(helper, account, message, scheduled)
        return true
    }

    fun handleDroppedSends(
        helper: SendMessagesHelper,
        account: Int,
        messages: ArrayList<MessageObject>,
        scheduled: Boolean,
    ): Boolean =
        (!droppedSends.isEmpty() || !settledSends.isEmpty()) &&
            messages.count { handleDroppedSend(helper, account, it.messageOwner, scheduled) } > 0

    fun armDropped(optimisticMessages: OptimisticMessages) {
        for (message in optimisticMessages.messages) {
            val key = PluginRpc.accountKey(optimisticMessages.account, message.id)
            droppedSends.add(key)
            EngineDispatch.scheduler.postRunnable({ droppedSends.remove(key) }, VERDICT_TTL_MILLIS)
        }
    }

    fun removeDroppedMessage(helper: SendMessagesHelper, account: Int, message: TLRPC.Message, scheduled: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            return AndroidUtilities.runOnUIThread { removeDroppedMessage(helper, account, message, scheduled) }
        }
        deleteLocalMessages(helper, account, message, scheduled, arrayListOf(message.id))
    }

    private fun getChatMode(message: TLRPC.Message, scheduled: Boolean): Int = when {
        scheduled -> ChatActivity.MODE_SCHEDULED
        MessageObject.isWelcomeMessage(message) -> ChatActivity.MODE_WELCOME_MESSAGES
        message.quick_reply_shortcut_id != 0 || message.quick_reply_shortcut != null -> ChatActivity.MODE_QUICK_REPLIES
        else -> ChatActivity.MODE_DEFAULT
    }

    private fun deleteLocalMessages(
        helper: SendMessagesHelper,
        account: Int,
        first: TLRPC.Message,
        scheduled: Boolean,
        ids: ArrayList<Int>,
    ) {
        val mode = getChatMode(first, scheduled)
        MessagesController.getInstance(account).deleteMessages(
            ids,
            null,
            null,
            first.dialog_id,
            if (mode == ChatActivity.MODE_QUICK_REPLIES) first.quick_reply_shortcut_id else MessageObject.getTopicId(account, first, 0).toInt(),
            false,
            mode,
            true,
        )
        for (id in ids) {
            helper.processSentMessage(id)
            helper.removeFromSendingMessages(id, scheduled)
        }
    }

    fun runUploadedStage(
        request: TLObject,
        optimisticMessages: OptimisticMessages,
        isAlive: () -> Boolean,
        currentTimeMillis: () -> Long,
        onSwapRequest: (TLObject) -> Unit,
        onDropped: (Long) -> Unit,
        onFailed: (TLRPC.TL_error, Long) -> Unit,
        onReady: () -> Unit,
    ) {
        val account = optimisticMessages.account
        val fields = readSendFields(request) ?: return onReady()
        val text = collectTexts(request)?.firstOrNull() ?: return onReady()
        val message = PluginCompose.createMessage(account, getDialogId(account, fields.peer), text.text, text.entities, fields.replyTo, !fields.silent, fields.scheduleDate)
        val drawnItems = optimisticMessages.drawn.map { TlJson.toJson(it.first, PluginCompose.POLICY) }
        val splice = optimisticMessages.splice
        val capacity = splice?.size ?: drawnItems.size
        val items = ArrayList<JSONObject>(capacity)
        val drawnAt = ArrayList<Int>(capacity)
        val kinds = ArrayList<String?>(capacity)
        if (splice != null) {
            var next = 0
            for (json in splice) {
                val item: JSONObject
                val at: Int
                if (json != null) {
                    item = json
                    at = -1
                } else {
                    item = drawnItems.getOrNull(next) ?: continue
                    at = next++
                }
                items.add(item)
                drawnAt.add(at)
                kinds.add(optimisticMessages.messages.getOrNull(at)?.let { PluginSends.readMediaKind(it.messageOwner.media) })
            }
        } else {
            for (at in drawnItems.indices) {
                items.add(drawnItems[at])
                drawnAt.add(at)
                kinds.add(optimisticMessages.messages.getOrNull(at)?.let { PluginSends.readMediaKind(it.messageOwner.media) })
            }
        }
        val settle = settle@{ outcome: PluginSends.Outcome ->
            if (!isAlive()) return@settle
            val now = currentTimeMillis()
            when (outcome) {
                PluginSends.Outcome.Dropped -> onDropped(now)
                is PluginSends.Outcome.Failed -> onFailed(PluginRpcInvoke.syntheticError(outcome.reason), now)
                is PluginSends.Outcome.Send -> try {
                    val swapped = applyUploaded(request, optimisticMessages, message, items, drawnAt, outcome)
                    if (swapped != null) {
                        if (swapped !== request) onSwapRequest(swapped)
                        resolveAlbumMedia(account, swapped) { error ->
                            EngineDispatch.scheduler.postRunnable {
                                if (!isAlive()) return@postRunnable
                                if (error == null) onReady() else onFailed(error, currentTimeMillis())
                            }
                        }
                    } else {
                        onDropped(now)
                        AndroidUtilities.runOnUIThread { PluginCompose.sendText(account, outcome.message) }
                    }
                } catch (e: PluginRefusal) {
                    val refused = PluginCompose.readRefusal(e)
                    PluginLog.HOST.w("rpc", "a send was not sent: $refused")
                    onFailed(PluginRpcInvoke.syntheticError(refused), now)
                }
            }
        }
        if (PluginSends.run(account, true, message, items, kinds, settle)) return
        if (optimisticMessages.splice == null) onReady() else settle(PluginSends.Outcome.Send(message, items.mapIndexed { at, json -> PluginSends.Item(json, at) }))
    }

    private fun applyUploaded(
        request: TLObject,
        optimisticMessages: OptimisticMessages,
        original: JSONObject,
        originalItems: List<JSONObject>,
        drawnAt: List<Int>,
        outcome: PluginSends.Outcome.Send,
    ): TLObject? {
        val edited = outcome.message
        for (key in IMMUTABLE_UPLOADED_KEYS) {
            if (!PluginCompose.isSameJson(edited.opt(key), original.opt(key))) {
                PluginWire.refuse("unsupported", "$key: a send's media is already uploaded, so only its text, media and silent may change; intercept the compose stage")
            }
        }
        if (outcome.items.isEmpty()) return null
        val text = edited.getJSONObject("text")
        val caption = text.getString("text")
        val entities = PluginCompose.readEntities(text.optJSONArray("entities"))
        val drawn = optimisticMessages.drawn
        val captions = (request as? TLMethod_messages_sendMultiMedia)?.multi_media?.map { it.message to it.entities }
        val used = HashSet<Int>()
        val singles = outcome.items.mapIndexed { at, item ->
            if (item.json.optString("_") == "localMedia") {
                PluginWire.refuse("unsupported", "media[$at]: a LocalMedia is only taken before the app uploads; intercept the compose stage")
            }
            val from = item.from
            val slot = if (from >= 0) drawnAt[from] else -1
            TLGen_InputSingleMedia().apply {
                if (slot >= 0 && PluginCompose.isSameJson(item.json, originalItems[from]) && used.add(slot)) {
                    media = drawn[slot].first
                    random_id = drawn[slot].second
                    captions?.getOrNull(slot)?.takeIf { slot != 0 }?.let { (itemCaption, itemEntities) ->
                        this.message = itemCaption
                        this.entities = itemEntities
                    }
                } else {
                    val parsed = try {
                        TlJson.fromJson(item.json)
                    } catch (e: Exception) {
                        PluginWire.refuse("invalid-argument", "media[$at]: ${e.message}")
                    }
                    media = parsed as? TLRPC.InputMedia ?: PluginWire.refuse("invalid-argument", "media[$at]: expected an InputMedia")
                    random_id = Utilities.random.nextLong()
                }
                if (this.message == null) this.message = ""
                if (at == 0) {
                    this.message = caption
                    this.entities = entities
                }
                TlReflect.syncFlags(this)
            }
        }
        val paid = when (request) {
            is TLRPC.TL_messages_sendMedia -> request.allow_paid_stars
            is TLMethod_messages_sendMultiMedia -> request.allow_paid_stars
            else -> 0L
        }
        if (paid != 0L && singles.size != drawn.size) {
            PluginWire.refuse("unsupported", "media: this chat charges per message, so a send cannot change how many it is")
        }
        val swapped = createMediaRequest(request, singles)
        val silent = edited.optBoolean("silent")
        if (silent != original.optBoolean("silent")) {
            when (swapped) {
                is TLRPC.TL_messages_sendMedia -> swapped.silent = silent
                is TLMethod_messages_sendMultiMedia -> swapped.silent = silent
            }
            AndroidUtilities.runOnUIThread { for (message in optimisticMessages.messages) message.messageOwner.silent = silent }
        }
        return swapped
    }

    private fun createMediaRequest(request: TLObject, singles: List<TLGen_InputSingleMedia>): TLObject {
        val single = singles.singleOrNull()
        if (single != null) {
            val media = request as? TLRPC.TL_messages_sendMedia ?: TLRPC.TL_messages_sendMedia().apply {
                val album = request as TLMethod_messages_sendMultiMedia
                silent = album.silent
                background = album.background
                clear_draft = album.clear_draft
                noforwards = album.noforwards
                update_stickersets_order = album.update_stickersets_order
                invert_media = album.invert_media
                peer = album.peer
                reply_to = album.reply_to
                schedule_date = album.schedule_date
                send_as = album.send_as
                quick_reply_shortcut = album.quick_reply_shortcut
                effect = album.effect
                allow_paid_stars = album.allow_paid_stars
                flags = album.flags and SHARED_SEND_FLAGS
            }
            media.media = single.media
            media.random_id = single.random_id
            media.message = single.message
            media.entities = single.entities
            media.flags = if (single.entities.isNullOrEmpty()) media.flags and TLObject.FLAG_3.inv() else media.flags or TLObject.FLAG_3
            return media
        }
        val album = request as? TLMethod_messages_sendMultiMedia ?: TLMethod_messages_sendMultiMedia().apply {
            val media = request as TLRPC.TL_messages_sendMedia
            silent = media.silent
            background = media.background
            clear_draft = media.clear_draft
            noforwards = media.noforwards
            update_stickersets_order = media.update_stickersets_order
            invert_media = media.invert_media
            peer = media.peer
            reply_to = media.reply_to
            schedule_date = media.schedule_date
            send_as = media.send_as
            quick_reply_shortcut = media.quick_reply_shortcut
            effect = media.effect
            allow_paid_stars = media.allow_paid_stars
            flags = media.flags and SHARED_SEND_FLAGS
        }
        album.multi_media = ArrayList(singles)
        return album
    }

    private fun readDrawnMedia(request: TLObject): List<Pair<TLRPC.InputMedia, Long>>? = when (request) {
        is TLRPC.TL_messages_sendMedia -> listOf(request.media to request.random_id)
        is TLMethod_messages_sendMultiMedia -> request.multi_media.map { it.media to it.random_id }
        else -> null
    }

    fun readKeptSlots(request: TLObject, optimisticMessages: OptimisticMessages): List<MessageObject?>? {
        val drawn = optimisticMessages.drawn
        val current = readDrawnMedia(request) ?: return null
        if (current.size == drawn.size && current.indices.all { current[it].second == drawn[it].second }) return null
        return current.map { (_, randomId) ->
            drawn.indexOfFirst { it.second == randomId }.takeIf { it >= 0 }?.let { optimisticMessages.messages[it] }
        }
    }

    fun settleRestructured(optimisticMessages: OptimisticMessages, restructure: Restructure, request: TLObject, response: TLGen_Updates) {
        val account = optimisticMessages.account
        val randomIds = readDrawnMedia(request)?.map { it.second } ?: return
        val ids = HashMap<Long, Int>()
        val sentById = HashMap<Int, TLRPC.Message>()
        for (update in response.updates) {
            when (update) {
                is TLGen_Update_updateMessageID -> ids[update.random_id] = update.id
                is TLGen_Update_updateNewMessage -> sentById[update.message.id] = update.message
                is TLGen_Update_updateNewChannelMessage -> sentById[update.message.id] = update.message
                is TLGen_Update_updateNewScheduledMessage -> sentById[update.message.id] = update.message
            }
        }
        val sentBySlot = randomIds.map { ids[it]?.let(sentById::get) }
        val inPlace = restructure.slots.none { it == null }
        val settledIds = if (!inPlace) HashSet() else sentBySlot.withIndex().mapNotNullTo(HashSet()) { (slot, sent) -> sent?.id?.takeIf { restructure.slots[slot] != null } }
        val controller = MessagesController.getInstance(account)
        response.updates.removeAll { update ->
            when (update) {
                is TLGen_Update_updateMessageID -> update.id in settledIds
                is TLGen_Update_updateNewMessage -> (update.message.id in settledIds).also { if (it) Utilities.stageQueue.postRunnable { controller.processNewDifferenceParams(-1, update.pts, -1, update.pts_count) } }
                is TLGen_Update_updateNewChannelMessage -> (update.message.id in settledIds).also {
                    if (it) Utilities.stageQueue.postRunnable { controller.processNewChannelDifferenceParams(update.pts, update.pts_count, update.message.peer_id.channel_id) }
                }
                is TLGen_Update_updateNewScheduledMessage -> update.message.id in settledIds
                else -> false
            }
        }
        for (message in optimisticMessages.messages) {
            val owner = message.messageOwner
            settledSends.add(owner)
            EngineDispatch.scheduler.postRunnable({ settledSends.remove(owner) }, VERDICT_TTL_MILLIS)
        }
        AndroidUtilities.runOnUIThread {
            val helper = SendMessagesHelper.getInstance(account)
            val storage = MessagesStorage.getInstance(account)
            val center = NotificationCenter.getInstance(account)
            if (!inPlace) {
                for ((slot, sent) in sentBySlot.withIndex()) {
                    val message = restructure.drawn[slot] ?: continue
                    if (sent != null) helper.updateMediaPaths(message, sent, sent.id, null as String?, false, sent.params)
                }
                deleteOptimisticMessages(account, restructure.drawn.filterNotNull())
                return@runOnUIThread
            }
            for ((slot, sent) in sentBySlot.withIndex()) {
                val message = restructure.drawn[slot] ?: continue
                if (sent == null || sent.id !in settledIds) continue
                val owner = message.messageOwner
                val oldId = owner.id
                helper.updateMediaPaths(message, sent, sent.id, null as String?, false, sent.params)
                val existFlags = message.mediaExistanceFlags
                owner.id = sent.id
                if ((sent.flags and TTL_PERIOD_FLAG) != 0) {
                    owner.ttl_period = sent.ttl_period
                    owner.flags = owner.flags or TTL_PERIOD_FLAG
                }
                owner.send_state = MessageObject.MESSAGE_SEND_STATE_SENT
                for (event in SENT_EVENTS) {
                    center.postNotificationName(event, oldId, owner.id, owner, owner.dialog_id, sent.grouped_id, existFlags, message.scheduled)
                }
                val mode = getChatMode(owner, message.scheduled)
                storage.storageQueue.postRunnable {
                    storage.updateMessageStateAndId(owner.random_id, MessageObject.getPeerId(owner.peer_id), oldId, owner.id, 0, false, mode, owner.quick_reply_shortcut_id)
                    storage.putMessages(arrayListOf(sent), true, false, false, 0, mode, owner.quick_reply_shortcut_id.toLong())
                    AndroidUtilities.runOnUIThread {
                        helper.processSentMessage(oldId)
                        helper.removeFromSendingMessages(oldId, optimisticMessages.sentScheduled)
                    }
                }
            }
        }
    }

    fun resolveAlbumMedia(account: Int, request: TLObject, done: (TLRPC.TL_error?) -> Unit) {
        val album = request as? TLMethod_messages_sendMultiMedia ?: return done(null)
        val pending = album.multi_media.filter {
            it.media is TLRPC.TL_inputMediaUploadedPhoto || it.media is TLRPC.TL_inputMediaUploadedDocument ||
                it.media is TLRPC.TL_inputMediaPhotoExternal || it.media is TLRPC.TL_inputMediaDocumentExternal
        }
        if (pending.isEmpty()) return done(null)
        val left = AtomicInteger(pending.size)
        val failure = AtomicReference<TLRPC.TL_error?>()
        for (single in pending) {
            val upload = TLMethod_messages_uploadMedia().apply {
                peer = album.peer
                media = single.media
            }
            PluginRpc.sendWithoutInterceptors(account, upload, 0) { response, error ->
                val uploaded = single.media
                when (response) {
                    is TLRPC.TL_messageMediaPhoto -> single.media = TLRPC.TL_inputMediaPhoto().apply {
                        id = TLGen_InputPhoto_inputPhoto().apply {
                            id = response.photo.id
                            access_hash = response.photo.access_hash
                            file_reference = response.photo.file_reference
                        }
                        spoiler = uploaded.spoiler
                        TlReflect.syncFlags(this)
                    }
                    is TLRPC.TL_messageMediaDocument -> single.media = TLRPC.TL_inputMediaDocument().apply {
                        id = TLGen_InputDocument_inputDocument().apply {
                            id = response.document.id
                            access_hash = response.document.access_hash
                            file_reference = response.document.file_reference
                        }
                        spoiler = uploaded.spoiler
                        TlReflect.syncFlags(this)
                    }
                    else -> failure.compareAndSet(null, error ?: PluginRpcInvoke.syntheticError("messages.uploadMedia answered no photo or document"))
                }
                if (left.decrementAndGet() == 0) done(failure.get())
            }
        }
    }

    fun refreshRandomIds(request: TLObject) {
        when (request) {
            is TLRPC.TL_messages_sendMedia -> request.random_id = Utilities.random.nextLong()
            is TLMethod_messages_sendMultiMedia -> request.multi_media.forEach { it.random_id = Utilities.random.nextLong() }
        }
    }

    private fun collectTexts(request: TLObject): List<OptimisticText>? = when (request) {
        is TLRPC.TL_messages_sendMessage -> listOf(OptimisticText(request.message, ArrayList(request.entities)))
        is TLRPC.TL_messages_sendMedia -> listOf(OptimisticText(request.message.orEmpty(), ArrayList(request.entities)))
        is TLMethod_messages_sendMultiMedia -> request.multi_media.map { OptimisticText(it.message, ArrayList(it.entities)) }
        else -> null
    }

    fun restructureOptimisticMessages(
        optimisticMessages: OptimisticMessages,
        slots: List<MessageObject?>,
        onDrawn: (List<MessageObject?>) -> Unit,
    ) {
        val account = optimisticMessages.account
        val messages = optimisticMessages.messages
        AndroidUtilities.runOnUIThread {
            val first = messages.first()
            val mode = getChatMode(first.messageOwner, first.scheduled)
            val drawn = placeKeptMedia(messages, slots)
            val kept = drawn.filterNotNull()
            deleteOptimisticMessages(account, messages.drop(kept.size))
            if (kept.isNotEmpty()) {
                MessagesStorage.getInstance(account).putMessages(ArrayList(kept.map { it.messageOwner }), false, true, false, 0, mode, 0L)
                for (message in kept) NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.updateMessageMedia, message.messageOwner)
            }
            if (!first.scheduled) NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogsNeedReload)
            onDrawn(drawn)
        }
    }

    private fun deleteOptimisticMessages(account: Int, messages: List<MessageObject>) {
        val first = messages.firstOrNull() ?: return
        deleteLocalMessages(
            SendMessagesHelper.getInstance(account),
            account,
            first.messageOwner,
            first.scheduled,
            messages.mapTo(ArrayList(messages.size)) { it.id },
        )
    }

    private fun placeKeptMedia(messages: List<MessageObject>, slots: List<MessageObject?>): List<MessageObject?> {
        val contents = slots.filterNotNull().map { source ->
            val owner = source.messageOwner
            val media = owner.media
            val attachPath = owner.attachPath
            val params = owner.params
            val videoEditedInfo = source.videoEditedInfo
            val sentHighQuality = source.sentHighQuality
            { target: MessageObject ->
                target.messageOwner.media = media
                target.messageOwner.attachPath = attachPath
                target.messageOwner.params = params
                target.videoEditedInfo = videoEditedInfo
                target.sentHighQuality = sentHighQuality
            }
        }
        var next = 0
        return slots.map { slot ->
            slot ?: return@map null
            messages[next].also { message ->
                contents[next++](message)
                message.type = -1
                message.setType()
                message.generateThumbs(false)
                message.checkMediaExistance()
                message.resetLayout()
                message.forceUpdate = true
            }
        }
    }

    fun syncOptimisticMessages(request: TLObject, optimisticMessages: OptimisticMessages, slots: List<MessageObject?>) {
        val texts = collectTexts(request) ?: return
        val drawn = slots.zip(texts).mapNotNull { (message, text) -> message?.let { it to text } }
        AndroidUtilities.runOnUIThread {
            for ((message, text) in drawn) {
                val owner = message.messageOwner
                if (owner.message == text.text && owner.entities == text.entities) continue
                owner.message = text.text
                owner.entities = text.entities
                owner.flags = if (text.entities.isEmpty()) owner.flags and TLRPC.MESSAGE_FLAG_HAS_ENTITIES.inv() else owner.flags or TLRPC.MESSAGE_FLAG_HAS_ENTITIES
                redrawOptimisticMessage(optimisticMessages.account, message)
            }
        }
    }

    private fun redrawOptimisticMessage(account: Int, message: MessageObject) {
        message.forceUpdate = true
        message.updateMessageText()
        message.resetLayout()
        if (message.type != MessageObject.TYPE_TEXT) {
            message.caption = null
            message.generateCaption()
        }
        val mode = getChatMode(message.messageOwner, message.scheduled)
        MessagesStorage.getInstance(account).putMessages(
            arrayListOf(message.messageOwner),
            false,
            true,
            false,
            0,
            mode,
            message.messageOwner.quick_reply_shortcut_id.toLong(),
        )
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.replaceMessagesObjects, message.dialogId, arrayListOf(message))
    }
}
