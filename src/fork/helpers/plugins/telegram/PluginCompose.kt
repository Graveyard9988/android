package desu.inugram.helpers.plugins.telegram

import android.net.Uri
import android.os.Looper
import desu.inugram.InuHooks
import desu.inugram.core.plugins.PluginRefusal
import desu.inugram.helpers.plugins.PluginLog
import desu.inugram.helpers.plugins.PluginManager
import desu.inugram.helpers.plugins.telegram.PluginWrites.Call
import desu.inugram.helpers.plugins.tl.TlFilter
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessageSuggestionParams
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.SendMessageChatArguments
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.SendMessagesHelper.SendMessageParams
import org.telegram.messenger.SendMessagesHelper.SendingMediaInfo
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.LaunchActivity

object PluginCompose {
    private const val BOUND_KEY = "inu_plugin_compose"
    private const val EARLY_KEY = "inu_plugin_early"
    private const val SCHEDULED_KEY = "inu_plugin_scheduled"
    private const val EARLY_DRAW_DELAY_MS = 100L
    internal val POLICY = TlFilter.Policy(takeover = true, drafts = false)
    internal val COMPOSED = SendMessageChatArguments.Builder().apply { inu_setComposed(true) }.build()

    fun interface MediaResume {
        fun send(
            media: ArrayList<SendingMediaInfo>,
            dialogId: Long,
            replyToMsg: MessageObject?,
            replyToTopMsg: MessageObject?,
            quote: ChatActivity.ReplyQuote?,
            notify: Boolean,
            scheduleDate: Int,
            arguments: SendMessageChatArguments,
        )
    }

    fun interface DocumentsResume {
        fun send(
            paths: ArrayList<String>?,
            originalPaths: ArrayList<String>?,
            uris: ArrayList<Uri>?,
            caption: String?,
            captionEntities: ArrayList<TLRPC.MessageEntity>?,
            dialogId: Long,
            replyToMsg: MessageObject?,
            replyToTopMsg: MessageObject?,
            quote: ChatActivity.ReplyQuote?,
            notify: Boolean,
            scheduleDate: Int,
            arguments: SendMessageChatArguments,
        )
    }

    internal class Media(
        val upload: PluginMedia.Upload,
        val name: String,
        val mime: String,
        val asDocument: Boolean,
        val described: PluginMedia.LocalDescription,
        val pickedId: Long? = null,
    ) {
        val path: File get() = upload.file
    }

    internal class Document(val path: String?, val originalPath: String?, val uri: Uri?)

    internal class Target(
        val dialogId: Long,
        val replyToMsg: MessageObject?,
        val replyToTopMsg: MessageObject?,
        val quote: ChatActivity.ReplyQuote?,
        val notify: Boolean,
        val scheduleDate: Int,
    ) {
        var scheduledByPlugin = false
    }

    internal class ForwardCall(
        val messages: List<MessageObject>,
        val scheduleRepeatPeriod: Int,
        val videoTimestamp: Int,
        val payStars: Long,
        val monoForumPeerId: Long,
        val suggestionParams: MessageSuggestionParams?,
    )

    internal sealed interface Origin {
        class Params(val params: SendMessageParams) : Origin
        class Media(val infos: List<SendingMediaInfo>, val resume: MediaResume) : Origin
        class Documents(val documents: List<Document>, val resume: DocumentsResume) : Origin
        object Forward : Origin
    }

    internal class Queued(val account: Int, val dialogId: Long, var run: (() -> Unit)?) {
        val generation = InuHooks.slotGeneration(account)
        var draw: (() -> Unit)? = null
        var discard: (() -> Unit)? = null
        var drawn = false
        var early: Early? = null
    }

    internal class Early(val message: MessageObject, val resume: Runnable) {
        var taker: SendMessageParams? = null
    }

    internal class Send(
        val account: Int,
        val target: Target,
        val message: JSONObject,
        val items: List<JSONObject>,
        val kinds: List<String?>,
        val files: List<File?>,
        val origin: Origin,
        val queued: Queued,
    ) {
        var forward: ForwardCall? = null
    }

    internal class Plan(val taken: List<Media>, val run: (Target) -> Unit)

    internal class Bound(val account: Int, val media: Media?, val splice: List<JSONObject?>?, val then: Runnable) {
        val generation = InuHooks.slotGeneration(account)
    }

    private class Batch(val token: String, var left: Int, val scheduledByPlugin: Boolean)

    private val queue = ArrayList<Queued>()
    private val tick = ArrayList<Send>()
    private var resuming = false
    private var forwardingScheduled = false

    private val bound = ConcurrentHashMap<String, Bound>()
    private var nextBound = 0L

    private val sending = java.util.IdentityHashMap<TLObject, Bound>()
    @Volatile private var hasSending = false

    private val batches = ConcurrentHashMap<SendMessageChatArguments, Batch>()
    private var morphing: Send? = null
    private var drawing: Queued? = null
    private val awaitingDraw = HashMap<Int, HashSet<Int>>()

    internal fun resetSlot(account: Int) {
        if (awaitingDraw.remove(account) != null) {
            NotificationCenter.getInstance(account).removeObserver(drawObserver, NotificationCenter.didReceiveNewMessages)
        }
        tick.removeAll { send ->
            if (send.account != account) false else {
                PluginComposeMedia.releasePicked(send)
                true
            }
        }
        if (tick.isEmpty()) AndroidUtilities.cancelRunOnUIThread(sealTick)
        queue.removeAll { entry ->
            if (entry.account != account) false else {
                entry.discard?.invoke()
                entry.discard = null
                true
            }
        }
    }

    private val drawObserver = object : NotificationCenter.NotificationCenterDelegate {
        override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
            val ids = awaitingDraw[account] ?: return
            @Suppress("UNCHECKED_CAST")
            val drawn = (args[1] as ArrayList<MessageObject>).filter { it.id in ids }
            if (drawn.isEmpty()) return
            val generation = InuHooks.slotGeneration(account)
            AndroidUtilities.runOnUIThread {
                if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.replaceMessagesObjects, args[0], ArrayList(drawn))
            }
            for (message in drawn) stopAwaitingDraw(account, message.id)
        }
    }

    private fun stopAwaitingDraw(account: Int, id: Int) {
        val ids = awaitingDraw[account] ?: return
        ids.remove(id)
        if (ids.isNotEmpty()) return
        awaitingDraw.remove(account)
        NotificationCenter.getInstance(account).removeObserver(drawObserver, NotificationCenter.didReceiveNewMessages)
    }

    private val sealTick = Runnable {
        val sends = tick.toList()
        tick.clear()
        for (send in sends) start(send)
    }

    @JvmStatic
    fun interceptParams(helper: SendMessagesHelper, account: Int, params: SendMessageParams): Boolean {
        if (morphing != null && Looper.myLooper() == Looper.getMainLooper()) takeEarly(account, params)
        params.sendMessageChatArguments?.let(batches::get)?.let { batch -> markBatchItem(params, batch) }
        val retried = params.retryMessageObject
        if (retried != null && Looper.myLooper() == Looper.getMainLooper()) {
            if (queue.any { it.account == account && it.early?.message?.id == retried.id }) return true
            if (retried.messageOwner?.params?.containsKey(EARLY_KEY) == true) {
                PluginLog.HOST.w("compose", "a send the stages never answered for was not sent")
                PluginRpc.removeDroppedMessage(helper, account, retried.messageOwner, retried.scheduled)
                return true
            }
        }
        if (!PluginManager.anyRunning || resuming || params.retryMessageObject != null || isExempt(params.sendMessageChatArguments)) return false
        if (params.params?.get("groupId").let { it != null && it != "0" }) return false
        if (DialogObject.isEncryptedDialog(params.peer)) return false
        val items = PluginComposeMedia.readParamsMedia(params) ?: return false
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread { helper.sendMessage(params) }
            return true
        }
        val target = Target(params.peer, params.replyToMsg, params.replyToTopMsg, params.replyQuote, params.notify, params.scheduleDate)
        val text = params.message ?: params.caption.orEmpty()
        val kinds = listOf(params.document?.let(PluginSends::readDocumentKind))
        val files = listOf(params.path?.let(::File))
        return hold(account, target, text, params.entities, items, kinds, files, Origin.Params(params), text, null) {
            resending { helper.sendMessage(params) }
        }
    }

    @JvmStatic
    fun interceptForward(
        helper: SendMessagesHelper,
        account: Int,
        messages: ArrayList<MessageObject>?,
        peer: Long,
        forwardFromMyName: Boolean,
        hideCaption: Boolean,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        replyToTopMsg: MessageObject?,
        videoTimestamp: Int,
        payStars: Long,
        monoForumPeerId: Long,
        suggestionParams: MessageSuggestionParams?,
    ): Boolean {
        if (!PluginManager.anyRunning || resuming || messages.isNullOrEmpty() || DialogObject.isEncryptedDialog(peer)) return false
        if (messages is desu.inugram.helpers.chat.ForwardProHelper.CopyList) return false
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        val call = ForwardCall(ArrayList(messages), scheduleRepeatPeriod, videoTimestamp, payStars, monoForumPeerId, suggestionParams)
        val forward = PluginComposeMedia.createForward(account, messages, forwardFromMyName, hideCaption)
        val comment = tick.lastOrNull { it.account == account && it.target.dialogId == peer && it.forward == null }
        if (comment != null) {
            comment.forward = call
            comment.message.put("forward", forward)
            return true
        }
        val target = Target(peer, null, replyToTopMsg, null, notify, scheduleDate)
        return hold(account, target, "", null, emptyList(), emptyList(), emptyList(), Origin.Forward, null, forward to call) {
            resending {
                helper.sendMessage(messages, peer, forwardFromMyName, hideCaption, notify, scheduleDate, scheduleRepeatPeriod, replyToTopMsg, videoTimestamp, payStars, monoForumPeerId, suggestionParams)
            }
        }
    }

    @JvmStatic
    fun composeMedia(
        accountInstance: AccountInstance,
        media: ArrayList<SendingMediaInfo>,
        dialogId: Long,
        replyToMsg: MessageObject?,
        replyToTopMsg: MessageObject?,
        quote: ChatActivity.ReplyQuote?,
        forceDocument: Boolean,
        notify: Boolean,
        scheduleDate: Int,
        arguments: SendMessageChatArguments?,
        unsupported: Boolean,
        resume: MediaResume,
    ): Boolean {
        if (unsupported || !PluginManager.anyRunning || resuming || isExempt(arguments) || DialogObject.isEncryptedDialog(dialogId)) return false
        val again = { resume.send(media, dialogId, replyToMsg, replyToTopMsg, quote, notify, scheduleDate, arguments ?: SendMessageChatArguments.EMPTY) }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(again)
            return true
        }
        val items = media.map { info ->
            val name = PluginComposeMedia.getInfoName(info)
            val kind = PluginComposeMedia.getInfoKind(info, forceDocument)
            PluginComposeMedia.createLocal(PluginComposeMedia.generateId(), kind, name, PluginComposeMedia.getMime(kind, name), info.hasMediaSpoilers, PluginComposeMedia.hasEdits(info.videoEditedInfo))
        }
        val target = Target(dialogId, replyToMsg, replyToTopMsg, quote, notify, scheduleDate)
        val first = media.first()
        val text = first.caption?.toString().orEmpty()
        val files = media.map { info -> info.path?.let(::File) }
        return hold(accountInstance.currentAccount, target, text, first.entities, items, emptyList(), files, Origin.Media(media.toList(), resume), text, null) {
            resending(again)
        }
    }

    @JvmStatic
    fun composeDocuments(
        accountInstance: AccountInstance,
        paths: ArrayList<String>?,
        originalPaths: ArrayList<String>?,
        uris: ArrayList<Uri>?,
        caption: CharSequence?,
        captionEntities: ArrayList<TLRPC.MessageEntity>?,
        dialogId: Long,
        replyToMsg: MessageObject?,
        replyToTopMsg: MessageObject?,
        quote: ChatActivity.ReplyQuote?,
        notify: Boolean,
        scheduleDate: Int,
        arguments: SendMessageChatArguments?,
        unsupported: Boolean,
        resume: DocumentsResume,
    ): Boolean {
        if (unsupported || !PluginManager.anyRunning || resuming || isExempt(arguments) || DialogObject.isEncryptedDialog(dialogId)) return false
        val pathCount = paths?.size ?: 0
        val uriCount = uris?.size ?: 0
        if (pathCount + uriCount == 0) return false
        val documents = ArrayList<Document>(pathCount + uriCount)
        if (paths != null) {
            for (i in paths.indices) documents.add(Document(paths[i], originalPaths?.getOrNull(i), null))
        }
        if (uris != null) {
            for (uri in uris) documents.add(Document(null, null, uri))
        }
        val text = caption?.toString().orEmpty()
        val again = {
            resume.send(paths, originalPaths, uris, text, captionEntities, dialogId, replyToMsg, replyToTopMsg, quote, notify, scheduleDate, arguments ?: SendMessageChatArguments.EMPTY)
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(again)
            return true
        }
        val items = documents.map { document ->
            val name = document.path?.let { File(it).name } ?: document.uri?.lastPathSegment.orEmpty()
            PluginComposeMedia.createLocal(PluginComposeMedia.generateId(), "document", name, PluginMedia.guessMimeFromName(name), false)
        }
        val target = Target(dialogId, replyToMsg, replyToTopMsg, quote, notify, scheduleDate)
        val files = documents.map { document -> document.path?.let(::File) }
        return hold(accountInstance.currentAccount, target, text, captionEntities, items, emptyList(), files, Origin.Documents(documents, resume), text, null) {
            resending(again)
        }
    }

    private fun putParam(params: SendMessageParams, key: String, value: String) {
        (params.params ?: HashMap<String, String>().also { params.params = it })[key] = value
    }

    private fun markBatchItem(params: SendMessageParams, batch: Batch) {
        if (batch.scheduledByPlugin) markScheduled(params)
        val last = synchronized(batch) { --batch.left == 0 }
        if (!last) return
        batches.remove(params.sendMessageChatArguments)
        putParam(params, BOUND_KEY, batch.token)
    }

    internal fun markScheduled(params: SendMessageParams) {
        putParam(params, SCHEDULED_KEY, "1")
    }

    internal fun bindArguments(entry: Bound, count: Int, target: Target): SendMessageChatArguments {
        val arguments = SendMessageChatArguments.Builder().apply { inu_setComposed(true) }.build()
        val token = "f${nextBound++}"
        bound[token] = entry
        batches[arguments] = Batch(token, count, target.scheduledByPlugin)
        return arguments
    }

    internal fun withForwardingScheduled(scheduled: Boolean, block: () -> Unit) {
        forwardingScheduled = scheduled
        try {
            block()
        } finally {
            forwardingScheduled = false
        }
    }

    @JvmStatic
    fun markForward(message: TLRPC.Message) {
        if (forwardingScheduled) message.params[SCHEDULED_KEY] = "1"
    }

    @JvmStatic
    fun isScheduledByPlugin(message: MessageObject): Boolean {
        val params = message.messageOwner?.params ?: return false
        return params.containsKey(SCHEDULED_KEY) || PluginOptimisticSend.readSendToken(message.messageOwner) != null
    }

    private fun isExempt(arguments: SendMessageChatArguments?): Boolean =
        arguments != null && (arguments.inu_composed || arguments.quickReplyShortcut != null || arguments.quickReplyShortcutId != 0 || arguments.welcomeMessageChatId != 0L)

    internal fun onBound(request: TLObject, account: Int, messages: List<MessageObject>): List<JSONObject?>? {
        val message = messages.firstOrNull { it.messageOwner?.params?.containsKey(BOUND_KEY) == true } ?: return null
        val entry = bound.remove(message.messageOwner.params[BOUND_KEY]) ?: return null
        if (entry.account != account || !InuHooks.isCurrentSlot(account, entry.generation)) return null
        entry.media?.takeIf { it.upload.owned }?.let {
            AndroidUtilities.runOnUIThread { PluginSentFiles.track(account, message.id, it.path, entry.generation) }
        }
        synchronized(sending) {
            sending[request] = entry
            hasSending = true
        }
        return entry.splice
    }

    internal fun onSent(request: TLObject) {
        if (!hasSending) return
        val entry = synchronized(sending) {
            sending.remove(request).also { hasSending = sending.isNotEmpty() }
        } ?: return
        AndroidUtilities.runOnUIThread {
            if (InuHooks.isCurrentSlot(entry.account, entry.generation)) entry.then.run()
        }
    }

    private fun hold(
        account: Int,
        target: Target,
        text: String,
        entities: List<TLRPC.MessageEntity>?,
        items: List<JSONObject>,
        kinds: List<String?>,
        files: List<File?>,
        origin: Origin,
        filterText: String?,
        forward: Pair<JSONObject, ForwardCall>?,
        resend: () -> Unit,
    ): Boolean {
        val peer = PeerSpecs.toMarkedPeerId(MessagesController.getInstance(account), target.dialogId)
        val drawable = (origin as? Origin.Params)?.params?.takeIf { items.isEmpty() && text.isNotEmpty() && forward == null && it.payStars == 0L }
        if (!PluginSends.mayIntercept(false, PluginSends.Probe(account, peer, filterText, items.isNotEmpty(), PluginSends.readMediaKinds(items, kinds), forward != null))) {
            if (queue.none { it.account == account && it.dialogId == target.dialogId }) return false
            val queued = Queued(account, target.dialogId, null)
            queued.run = { if (queued.drawn) release(queued) else resend() }
            if (drawable != null) queued.draw = resend
            queue.add(queued)
            drawEarly()
            return true
        }
        val message = PluginComposeMedia.createMessage(account, target.dialogId, text, entities, PluginComposePlan.createReplyTo(account, target), target.notify, target.scheduleDate)
        PluginComposeMedia.trackPicked(items, files)
        val send = Send(account, target, message, items, kinds, files, origin, Queued(account, target.dialogId, null))
        forward?.let { (json, call) ->
            message.put("forward", json)
            send.forward = call
        }
        queue.add(send.queued)
        if (tick.isEmpty()) AndroidUtilities.runOnUIThread(sealTick)
        tick.add(send)
        if (drawable != null) {
            AndroidUtilities.runOnUIThread({
                if (send.queued !in queue) return@runOnUIThread
                send.queued.draw = {
                    val kept = drawable.params
                    drawable.params = HashMap(kept.orEmpty()).apply { put(EARLY_KEY, "1") }
                    try {
                        resend()
                    } finally {
                        drawable.params = kept
                    }
                }
                drawEarly()
            }, EARLY_DRAW_DELAY_MS)
        }
        return true
    }

    private fun drawEarly() {
        if (queue.isEmpty()) return
        val blocked = HashSet<Pair<Int, Long>>()
        for (entry in queue.toList()) {
            val dialog = entry.account to entry.dialogId
            if (dialog in blocked || entry.drawn) continue
            val draw = entry.draw
            if (draw == null) {
                blocked.add(dialog)
                continue
            }
            entry.drawn = true
            drawing = entry
            try {
                draw()
            } finally {
                drawing = null
            }
        }
    }

    @JvmStatic
    fun parkRequest(message: MessageObject, send: Runnable): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        val entry = drawing ?: return false
        if (message.currentAccount != entry.account || message.dialogId != entry.dialogId) return false
        drawing = null
        entry.early = Early(message, send)
        return true
    }

    private fun isEarlyKept(entry: Queued, early: Early): Boolean =
        SendMessagesHelper.getInstance(entry.account).isSendingMessage(early.message.id)

    private fun release(entry: Queued) {
        val early = entry.early ?: return
        if (isEarlyKept(entry, early)) early.resume.run()
    }

    private fun removeEarly(entry: Queued) {
        val early = entry.early ?: return
        if (!isEarlyKept(entry, early)) return
        PluginRpc.removeDroppedMessage(SendMessagesHelper.getInstance(entry.account), entry.account, early.message.messageOwner, early.message.scheduled)
    }

    private fun morphEarly(send: Send, plan: Plan, target: Target) {
        val early = send.queued.early ?: return plan.run(target)
        if (!isEarlyKept(send.queued, early)) {
            for (media in plan.taken) media.upload.discard()
            return
        }
        val message = early.message
        val helper = SendMessagesHelper.getInstance(send.account)
        helper.processSentMessage(message.id)
        helper.removeFromSendingMessages(message.id, message.scheduled)
        morphing = send
        try {
            plan.run(target)
        } finally {
            morphing = null
            val taker = early.taker
            if (taker == null || taker.inu_messageId != 0) {
                taker?.inu_messageId = 0
                stopAwaitingDraw(send.account, message.id)
                PluginRpc.removeDroppedMessage(helper, send.account, message.messageOwner, message.scheduled)
            }
        }
    }

    private fun takeEarly(account: Int, params: SendMessageParams) {
        val send = morphing ?: return
        val early = send.queued.early ?: return
        if (!InuHooks.isCurrentSlot(send.account, send.queued.generation)) return
        if (account != send.account || params.peer != send.target.dialogId || params.replyToTopMsg?.id != send.target.replyToTopMsg?.id) return
        if ((params.scheduleDate != 0) != early.message.scheduled || params.retryMessageObject != null) return
        morphing = null
        early.taker = params
        params.inu_messageId = early.message.id
        val ids = awaitingDraw.getOrPut(account) { HashSet() }
        if (ids.isEmpty()) NotificationCenter.getInstance(account).addObserver(drawObserver, NotificationCenter.didReceiveNewMessages)
        ids.add(early.message.id)
    }

    internal fun resending(block: () -> Unit) {
        resuming = true
        try {
            block()
        } finally {
            resuming = false
        }
    }

    private fun start(send: Send) {
        if (send.files.all { it == null }) return dispatch(send)
        Utilities.globalQueue.postRunnable {
            for ((at, file) in send.files.withIndex()) {
                val json = send.items.getOrNull(at)?.takeIf { it.optString("_") == PluginComposeMedia.LOCAL_MEDIA } ?: continue
                PluginMedia.putLocalMetadata(json, file ?: continue, json.getString("mimeType"))
            }
            AndroidUtilities.runOnUIThread { dispatch(send) }
        }
    }

    private fun dispatch(send: Send) {
        if (!InuHooks.isCurrentSlot(send.account, send.queued.generation)) {
            PluginComposeMedia.releasePicked(send)
            return
        }
        val started = PluginSends.run(send.account, false, send.message, send.items, send.kinds) { outcome ->
            AndroidUtilities.runOnUIThread { decide(send, outcome) }
        }
        if (!started) decide(send, PluginSends.Outcome.Send(send.message, send.items.mapIndexed { at, json -> PluginSends.Item(json, at) }))
    }

    private fun decide(send: Send, outcome: PluginSends.Outcome) {
        PluginComposeMedia.releasePicked(send)
        if (!InuHooks.isCurrentSlot(send.account, send.queued.generation)) return
        when (outcome) {
            PluginSends.Outcome.Dropped -> settle(send) {
                removeEarly(send.queued)
                finishSendTransition(send.account, send.target.dialogId)
            }
            is PluginSends.Outcome.Failed -> fail(send, outcome.reason)
            is PluginSends.Outcome.Send -> {
                val plan = try {
                    PluginComposePlan.plan(send, outcome.message, outcome.items)
                } catch (e: PluginRefusal) {
                    return fail(send, readRefusal(e))
                }
                send.queued.discard = { for (media in plan.taken) media.upload.discard() }
                PluginComposePlan.resolveTarget(send, outcome.message, { reason ->
                    send.queued.discard?.invoke()
                    send.queued.discard = null
                    fail(send, reason)
                }) { target ->
                    if (InuHooks.isCurrentSlot(send.account, send.queued.generation)) {
                        settle(send) {
                            send.queued.discard = null
                            morphEarly(send, plan, target)
                        }
                    }
                }
            }
        }
    }

    private fun fail(send: Send, reason: String) {
        if (!InuHooks.isCurrentSlot(send.account, send.queued.generation)) return
        PluginLog.HOST.w("compose", "a send was not sent: $reason")
        settle(send) {
            removeEarly(send.queued)
            finishSendTransition(send.account, send.target.dialogId)
            LaunchActivity.getSafeLastFragment()?.let { BulletinFactory.of(it).createErrorBulletin(reason).show() }
        }
    }

    private fun settle(send: Send, run: () -> Unit) {
        send.queued.run = run
        flush()
    }

    private fun flush() {
        if (queue.isEmpty()) return
        val blocked = HashSet<Pair<Int, Long>>()
        val ready = ArrayList<Queued>()
        queue.removeAll { entry ->
            val dialog = entry.account to entry.dialogId
            when {
                dialog in blocked -> false
                entry.run == null -> {
                    blocked.add(dialog)
                    false
                }
                else -> {
                    ready.add(entry)
                    true
                }
            }
        }
        for (entry in ready) entry.run!!()
        drawEarly()
    }

    internal fun readRefusal(e: PluginRefusal): String = PluginComposeMedia.readRefusal(e)

    internal fun sendText(account: Int, message: JSONObject) = PluginComposePlan.sendText(account, message)

    internal fun readEntities(list: JSONArray?): ArrayList<TLRPC.MessageEntity> = PluginComposeMedia.readEntities(list)

    internal fun encodeEntities(entities: List<TLRPC.MessageEntity>?): JSONArray = PluginComposeMedia.encodeEntities(entities)

    internal fun createMessage(
        account: Int,
        dialogId: Long,
        text: String,
        entities: List<TLRPC.MessageEntity>?,
        replyTo: TLGen_InputReplyTo?,
        notify: Boolean,
        scheduleDate: Int,
    ): JSONObject = PluginComposeMedia.createMessage(account, dialogId, text, entities, replyTo, notify, scheduleDate)

    internal fun isSameJson(a: Any?, b: Any?): Boolean = PluginComposeMedia.isSameJson(a, b)

    internal fun createLocalMedia(call: Call): String? = PluginComposeMedia.createLocalMedia(call)

    internal fun readLocalMedia(call: Call): String? = PluginComposeMedia.readLocalMedia(call)

    internal fun finishSendTransition(account: Int, peer: Long) {
        val chat = LaunchActivity.getSafeLastFragment() as? ChatActivity ?: return
        if (chat.currentAccount != account || chat.dialogId != peer) return
        chat.chatActivityEnterView?.startMessageTransition()
        if (!chat.waitingForSendingMessageLoad) return
        chat.waitingForSendingMessageLoad = false
        chat.chatActivityEnterView?.hideTopView(true)
        chat.changeBoundAnimator?.start()
    }
}
