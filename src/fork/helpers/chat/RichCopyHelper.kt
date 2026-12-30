package desu.inugram.helpers.chat

import android.content.Context
import android.content.DialogInterface
import android.widget.Toast
import desu.inugram.InuHooks
import desu.inugram.helpers.security.GhostScheduleHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.FileRefController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagePreviewParams
import org.telegram.messenger.MessageSuggestionParams
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.RequestDelegate
import org.telegram.tgnet.TLMethod
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_iv
import org.telegram.tlgen.*
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.ActionBarPopupWindow
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.MessagePreviewView
import org.telegram.ui.Components.Premium.PremiumFeatureBottomSheet
import org.telegram.ui.LaunchActivity
import org.telegram.ui.PremiumPreviewFragment
import org.telegram.ui.iv.RichEditor
import org.telegram.ui.iv.RichMessageConvert

// entiny: rich posts ignore drop_author on the server, so hide-sender, hide-caption and edits send a copy through the native rich transport, idea from NagramXTurbo (@temporaryna)
object RichCopyHelper {
    private const val REFRESH_TIMEOUT_MS = 30_000L

    private class Prompt(val actions: ArrayList<Runnable>)

    private val prompts = java.util.IdentityHashMap<Any, Prompt>()

    private fun isRich(message: MessageObject?) = message?.messageOwner?.rich_message != null

    @JvmStatic
    fun hasRichMedia(message: MessageObject?): Boolean =
        isRich(message) && collectRichMedia(message!!.messageOwner.rich_message).isNotEmpty()

    // entiny: paid, suggested, repeating and secret sends keep the stock forward
    private fun eligible(peer: Long, scheduleRepeatPeriod: Int, payStars: Long, suggestion: MessageSuggestionParams?) =
        !DialogObject.isEncryptedDialog(peer) && scheduleRepeatPeriod == 0 && payStars <= 0 && suggestion == null

    /** free accounts cannot send rich blocks, so ask once before the post goes out as text */
    @JvmStatic
    fun interceptForward(
        account: Int,
        messages: ArrayList<MessageObject>,
        peer: Long,
        hideAuthor: Boolean,
        hideCaption: Boolean,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        replyTop: MessageObject?,
        videoTimestamp: Int,
        payStars: Long,
        mono: Long,
        suggestion: MessageSuggestionParams?,
    ): Boolean {
        if (!hideAuthor || hideCaption || !eligible(peer, scheduleRepeatPeriod, payStars, suggestion)) return false
        if (MessagesController.getInstance(account).richEditorAllowed() || messages.none { isRich(it) }) return false
        val sender = SendMessagesHelper.getInstance(account)
        val convert = Runnable {
            val plain = ArrayList<MessageObject>()
            for (message in messages) {
                if (isRich(message)) {
                    sendRichAsText(account, message.messageOwner.rich_message, message, peer, replyTop, notify, scheduleDate, mono)
                } else {
                    plain.add(message)
                }
            }
            if (plain.isNotEmpty()) {
                sender.sendMessage(plain, peer, hideAuthor, hideCaption, notify, scheduleDate, scheduleRepeatPeriod, replyTop, videoTimestamp, payStars, mono, suggestion)
            }
        }
        return askToConvert(messages, convert)
    }

    /** returns true when the post was sent here, so the stock forward must skip it */
    @JvmStatic
    fun forwardRich(
        account: Int,
        message: MessageObject,
        peer: Long,
        hideAuthor: Boolean,
        hideCaption: Boolean,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        replyTop: MessageObject?,
        payStars: Long,
        mono: Long,
        suggestion: MessageSuggestionParams?,
    ): Boolean {
        if (!isRich(message) || !eligible(peer, scheduleRepeatPeriod, payStars, suggestion)) return false
        if (hideCaption && sendRichMediaOnly(account, message, peer, replyTop, notify, scheduleDate, mono)) return true
        if (!hideAuthor) return false
        return sendRichCopy(account, message.messageOwner.rich_message, message, peer, replyTop, notify, scheduleDate, mono)
    }

    /** sends an edited rich post, asking first on accounts that cannot send rich blocks */
    @JvmStatic
    fun sendEdited(
        account: Int,
        edited: TLGen_RichMessage,
        source: MessageObject,
        peer: Long,
        replyTop: MessageObject?,
        notify: Boolean,
        scheduleDate: Int,
        mono: Long,
    ) {
        if (MessagesController.getInstance(account).richEditorAllowed()) {
            sendRichCopy(account, edited, source, peer, replyTop, notify, scheduleDate, mono)
        } else {
            askToConvert(edited) { sendRichAsText(account, edited, source, peer, replyTop, notify, scheduleDate, mono) }
        }
    }

    internal fun askToConvert(key: Any, convert: Runnable): Boolean {
        val activity = LaunchActivity.instance
        if (activity == null || activity.isFinishing) return false
        val waiting = prompts[key]
        if (waiting != null) {
            waiting.actions.add(convert)
            return true
        }
        val actions = arrayListOf(convert)
        prompts[key] = Prompt(actions)
        val sheet = RichEditor.openConversionSheet(
            activity,
            { actions.forEach(Runnable::run) },
            { PremiumFeatureBottomSheet(activity, PremiumPreviewFragment.PREMIUM_FEATURE_RICH_EDITOR, true, null).show() },
            null,
        )
        sheet.setOnDismissListener(DialogInterface.OnDismissListener { prompts.remove(key) })
        return true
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

    @JvmStatic
    fun sendRichCopy(
        account: Int,
        rich: TLGen_RichMessage?,
        source: MessageObject,
        peer: Long,
        replyTop: MessageObject?,
        notify: Boolean,
        scheduleDate: Int,
        mono: Long,
    ): Boolean {
        val action = prepareRichCopy(account, rich, source, peer, replyTop, notify, scheduleDate, mono, 0, 0L) ?: return false
        action.run()
        return true
    }

    internal fun prepareRichCopy(
        account: Int, rich: TLGen_RichMessage?, source: MessageObject, peer: Long, replyTop: MessageObject?,
        notify: Boolean, scheduleDate: Int, mono: Long, repeat: Int, stars: Long,
    ): Runnable? {
        if (rich == null) return null
        val inputPeer = MessagesController.getInstance(account).getInputPeer(peer) ?: return null
        val request = try {
            TLRPC.TL_messages_sendMessage().also {
                it.message = ""
                if (repeat > 0) {
                    it.schedule_repeat_period = repeat
                    it.flags = it.flags or (1 shl 24)
                }
                if (stars > 0) {
                    it.allow_paid_stars = stars
                    it.flags = it.flags or (1 shl 21)
                }
                it.no_webpage = true
                it.peer = inputPeer
                it.random_id = SendMessagesHelper.getInstance(account).nextRandomId
                it.silent = !notify
                it.rich_message = SendMessagesHelper.richMessageToInputRichMessage(rich, null)
                it.invert_media = source.messageOwner?.invert_media == true
                replyTo(account, replyTop, mono)?.let { reply ->
                    it.reply_to = reply
                    it.flags = it.flags or 1
                }
                if (scheduleDate != 0) {
                    it.schedule_date = scheduleDate
                    it.flags = it.flags or 1024
                }
            }
        } catch (e: Exception) {
            FileLog.e(e)
            return null
        }
        val asText: () -> Unit = {
            prepareText(account, rich, source, peer, replyTop, notify, scheduleDate, mono, repeat, stars)?.run()
        }
        val inputs = {
            ArrayList<TLObject>().apply {
                val message = request.rich_message as? TLGen_InputRichMessage_inputRichMessage
                message?.photos?.let { addAll(it) }
                message?.documents?.let { addAll(it) }
            }
        }
        return Runnable { send(account, source, request, inputs, asText) }
    }

    @JvmStatic
    fun sendRichAsText(
        account: Int,
        rich: TLGen_RichMessage?,
        mediaSource: MessageObject,
        peer: Long,
        replyTop: MessageObject?,
        notify: Boolean,
        scheduleDate: Int,
        mono: Long,
    ) {
        prepareText(account, rich, mediaSource, peer, replyTop, notify, scheduleDate, mono, 0, 0L)?.run()
    }

    internal fun prepareText(
        account: Int, rich: TLGen_RichMessage?, mediaSource: MessageObject, peer: Long, replyTop: MessageObject?,
        notify: Boolean, scheduleDate: Int, mono: Long, repeat: Int, stars: Long,
    ): Runnable? {
        val text = RichMessageConvert.toCharSequence(rich)
        if (text.isNullOrEmpty()) {
            return prepareMedia(account, rich, mediaSource, peer, replyTop, notify, scheduleDate, mono, repeat, stars)
        }
        val entities = MediaDataController.getInstance(account).getEntities(arrayOf<CharSequence>(text), true, false)
        val params = SendMessagesHelper.SendMessageParams.of(
            text.toString(), peer, null, replyTop, null, false, entities, null, null, notify, scheduleDate, repeat, null, false,
        )
        params.monoForumPeer = mono
        params.payStars = stars
        return Runnable { SendMessagesHelper.getInstance(account).sendMessage(params) }
    }

    @JvmStatic
    fun sendRichMediaOnly(
        account: Int,
        source: MessageObject,
        peer: Long,
        replyTop: MessageObject?,
        notify: Boolean,
        scheduleDate: Int,
        mono: Long,
    ): Boolean {
        val rich = source.messageOwner?.rich_message ?: return false
        val action = prepareMedia(account, rich, source, peer, replyTop, notify, scheduleDate, mono, 0, 0L) ?: return false
        action.run()
        return true
    }

    private fun prepareMedia(
        account: Int, rich: TLGen_RichMessage?, source: MessageObject, peer: Long, replyTop: MessageObject?,
        notify: Boolean, scheduleDate: Int, mono: Long, repeat: Int, stars: Long,
    ): Runnable? {
        val media = collectRichMedia(rich)
        if (media.isEmpty() || media.size > 1 && (repeat != 0 || stars != 0L)) return null
        val inputPeer = MessagesController.getInstance(account).getInputPeer(peer) ?: return null
        val helper = SendMessagesHelper.getInstance(account)
        val refresh = ArrayList<TLObject>()
        val reply = replyTo(account, replyTop, mono)
        val request: TLMethod<*> = if (media.size == 1) {
            TLRPC.TL_messages_sendMedia().also {
                it.peer = inputPeer
                if (repeat > 0) {
                    it.schedule_repeat_period = repeat
                    it.flags = it.flags or (1 shl 24)
                }
                if (stars > 0) {
                    it.allow_paid_stars = stars
                    it.flags = it.flags or (1 shl 21)
                }
                it.media = toInputMedia(media[0], refresh)
                it.random_id = helper.nextRandomId
                it.silent = !notify
                it.message = ""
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
                it.peer = inputPeer
                it.silent = !notify
                for (item in media) {
                    it.multi_media.add(TLGen_InputSingleMedia().also { single ->
                        single.media = toInputMedia(item, refresh)
                        single.random_id = helper.nextRandomId
                        single.message = ""
                    })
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
        val fallback: () -> Unit = {
            AndroidUtilities.runOnUIThread {
                LaunchActivity.instance?.let { Toast.makeText(it, getString(R.string.ErrorOccurred), Toast.LENGTH_SHORT).show() }
            }
        }
        return Runnable { send(account, source, request, { refresh }, fallback) }
    }

    /** sends the request, refreshes stale file references once and calls [fallback] when it still fails */
    private fun send(account: Int, parent: MessageObject, request: TLMethod<*>, inputs: () -> List<TLObject>, fallback: () -> Unit) {
        val generation = InuHooks.slotGeneration(account)
        var fallbackDone = false
        var retried = false
        val runFallback = Runnable {
            AndroidUtilities.runOnUIThread {
                if (fallbackDone || !InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                fallbackDone = true
                fallback()
            }
        }
        post(account, request) { error ->
            if (error == null) return@post
            if (!FileRefController.isFileRefError(error.text)) {
                FileLog.d("rich copy refused: ${error.text}")
                runFallback.run()
                return@post
            }
            val refresh = inputs()
            if (refresh.isEmpty()) {
                runFallback.run()
                return@post
            }
            var pending = refresh.size
            val retry = Runnable {
                AndroidUtilities.runOnUIThread {
                    if (fallbackDone || retried || --pending > 0) return@runOnUIThread
                    retried = true
                    AndroidUtilities.cancelRunOnUIThread(runFallback)
                    post(account, request) { second ->
                        if (second != null) {
                            FileLog.d("rich copy retry refused: ${second.text}")
                            runFallback.run()
                        }
                    }
                }
            }
            for (input in refresh) FileRefController.getInstance(account).requestReference(parent, input, retry)
            AndroidUtilities.runOnUIThread(runFallback, REFRESH_TIMEOUT_MS)
        }
    }

    private fun post(account: Int, request: TLMethod<*>, onError: (TLRPC.TL_error?) -> Unit) {
        GhostScheduleHelper.prepareRichRequest(account, request)
        ConnectionsManager.getInstance(account).sendRequest(request, RequestDelegate { response, error ->
            if (error == null && response is TLGen_Updates) {
                AndroidUtilities.runOnUIThread {
                    try {
                        MessagesController.getInstance(account).processUpdates(response, false)
                    } catch (e: Exception) {
                        FileLog.e(e)
                    }
                }
            } else {
                onError(error ?: TLRPC.TL_error().also { it.text = "NO_RESPONSE" })
            }
        })
    }

    private fun toInputMedia(media: Any, refresh: ArrayList<TLObject>): TLRPC.InputMedia {
        if (media is TLRPC.Photo) {
            val input = TLGen_InputPhoto_inputPhoto().also {
                it.id = media.id
                it.access_hash = media.access_hash
                it.file_reference = media.file_reference ?: ByteArray(0)
            }
            refresh.add(input)
            return TLRPC.TL_inputMediaPhoto().also { it.id = input }
        }
        val document = media as TLRPC.Document
        val input = TLGen_InputDocument_inputDocument().also {
            it.id = document.id
            it.access_hash = document.access_hash
            it.file_reference = document.file_reference ?: ByteArray(0)
        }
        refresh.add(input)
        return TLRPC.TL_inputMediaDocument().also { it.id = input }
    }

    @JvmStatic
    fun collectRichMedia(rich: TLGen_RichMessage?): ArrayList<Any> {
        val out = ArrayList<Any>()
        if (rich != null) collectBlocks(rich.blocks, rich, out)
        return out
    }

    private fun collectBlocks(blocks: ArrayList<TL_iv.PageBlock>?, rich: TLGen_RichMessage, out: ArrayList<Any>) {
        if (blocks == null) return
        for (block in blocks) {
            var photo = false
            val id = when (block) {
                is TL_iv.pageBlockVideo -> block.video_id
                is TL_iv.pageBlockPhoto -> block.photo_id.also { photo = true }
                is TL_iv.pageBlockDocument -> block.document_id
                is TL_iv.pageBlockAudio -> block.audio_id
                is TL_iv.pageBlockCollage -> {
                    collectBlocks(block.items, rich, out)
                    continue
                }
                is TL_iv.pageBlockSlideshow -> {
                    collectBlocks(block.items, rich, out)
                    continue
                }
                else -> continue
            }
            if (id == 0L) continue
            val resolved: Any? = if (photo) {
                rich.photos?.firstOrNull { it != null && it.id == id }
            } else {
                rich.documents?.firstOrNull { it != null && it.id == id }
            }
            if (resolved != null) out.add(resolved)
        }
    }

    /** adds the rich edit entry to the forward preview menu for a single rich post */
    @JvmStatic
    fun addEditItem(
        context: Context,
        menu: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        chat: ChatActivity,
        params: MessagePreviewParams,
        preview: MessagePreviewView,
        provider: Theme.ResourcesProvider?,
    ) {
        val selected = ArrayList<MessageObject>()
        params.forwardMessages?.getSelectedMessages(selected)
        val source = selected.singleOrNull()?.takeIf { isRich(it) } ?: return
        if (chat.isInScheduleMode) return
        val item = ActionBarMenuSubItem(context, true, false, provider)
        item.setTextAndIcon(getString(R.string.Edit), R.drawable.msg_edit)
        item.setOnClickListener {
            preview.dismiss(false)
            chat.presentFragment(
                RichEditor(source.messageOwner.rich_message)
                    .setChatActivity(chat)
                    .setForwardCopyResult { edited ->
                        sendEdited(chat.currentAccount, edited, source, chat.dialogId, chat.threadMessage, true, 0, chat.sendMonoForumPeerId)
                        chat.hideFieldPanel(true)
                    }
            )
        }
        menu.addView(item, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48))
    }
}
