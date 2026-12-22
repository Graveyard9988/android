package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.core.chat.CaptionChunks
import desu.inugram.helpers.LocalPremiumHelper
import desu.inugram.helpers.security.GhostHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.SendMessagesHelper.SendMessageParams
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.SerializedData
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ChatAttachAlert
import java.util.Collections
import java.util.WeakHashMap

object LongCaptions {
    private const val MAX = 65536
    private class Selected(val account: Int, val dialog: Long, val generation: Long) : ArrayList<TLRPC.MessageEntity>()
    class Part(val text: String, val entities: ArrayList<TLRPC.MessageEntity>)
    class Plan(val first: Part, val replies: List<Part>, val generation: Long, val dialog: Long,
               val silent: Boolean, val topic: MessageObject?)
    private val pending = Collections.synchronizedMap(WeakHashMap<TLRPC.Message, Plan>())

    private fun limit(account: Int): Int {
        val config = MessagesController.getInstance(account).config
        val premium = LocalPremiumHelper.isServerPremium(account)
        val value = if (premium) config.captionLengthLimitPremium.get() else config.captionLengthLimitDefault.get()
        return value.takeIf { it > 0 } ?: 1024
    }

    @JvmStatic
    fun editorLimit(sheet: ChatAttachAlert?, stock: Int): Int {
        if (!InuConfig.SMART_LONG_CAPTIONS.value || sheet == null || sheet.isPhotoPicker ||
            sheet.isStickerMode || sheet.isPollAttach || sheet.storyMediaPicker || sheet.editingMessageObject != null) return stock
        val chat = sheet.baseFragment as? ChatActivity ?: return stock
        val layout = sheet.currentAttachLayout ?: return stock
        if (layout !== sheet.photoLayout && layout !== sheet.photoPreviewLayout) return stock
        return if (chat.chatMode == ChatActivity.MODE_DEFAULT && !chat.isSecretChat) MAX else stock
    }

    private fun allowed(account: Int, dialog: Long): Boolean {
        if (DialogObject.isEncryptedDialog(dialog)) return false
        val controller = MessagesController.getInstance(account)
        if (controller.getSendPaidMessagesStars(dialog) > 0 ||
            DialogObject.getMessagesStarsPrice(controller.isUserContactBlocked(dialog)) > 0) return false
        if (InuConfig.GHOST_SCHEDULE_SEND.value && GhostHelper.isGhostActiveForDialog(account, dialog)) return false
        if (dialog < 0) {
            val chat = controller.getChat(-dialog) ?: return false
            if (!ChatObject.canSendMessages(chat) || (chat.slowmode_enabled && !ChatObject.hasAdminRights(chat))) return false
        }
        return true
    }

    @JvmStatic
    fun validate(sheet: ChatAttachAlert, restricted: Boolean): Boolean {
        if (!InuConfig.SMART_LONG_CAPTIONS.value) return true
        val account = sheet.currentAccount
        val max = limit(account)
        for (entry in sheet.photoLayout.getSelectedPhotos().values) {
            if (entry !is MediaController.PhotoEntry) continue
            val caption = entry.caption ?: continue
            val length = Character.codePointCount(caption, 0, caption.length)
            if (length <= max) continue
            if (length <= MAX && !restricted && entry.ttl == 0 && entry.starsAmount == 0L &&
                editorLimit(sheet, 0) == MAX && allowed(account, sheet.dialogId)) continue
            sheet.setButtonPressed(false)
            sheet.sent = false
            BulletinFactory.global().createErrorBulletin(LocaleController.getString(R.string.InuLongCaptionUnavailable)).show()
            return false
        }
        return true
    }

    // entiny: the picker passes this list through photo, video and document preparation without tagging forwarded media.
    @JvmStatic
    fun mark(account: Int, dialog: Long, info: SendMessagesHelper.SendingMediaInfo) {
        if (!InuConfig.SMART_LONG_CAPTIONS.value) return
        val text = info.caption ?: return
        if (text.codePointCount(0, text.length) <= limit(account)) return
        info.entities = Selected(account, dialog, InuHooks.slotGeneration(account)).apply {
            info.entities?.let { addAll(it) }
        }
    }

    private fun atomic(e: TLRPC.MessageEntity) = when (e) {
        is TLRPC.TL_messageEntityBold, is TLRPC.TL_messageEntityItalic, is TLRPC.TL_messageEntityStrike,
        is TLRPC.TL_messageEntityUnderline, is TLRPC.TL_messageEntitySpoiler, is TLRPC.TL_messageEntityCode,
        is TLRPC.TL_messageEntityPre, is TLRPC.TL_messageEntityBlockquote, is TLRPC.TL_messageEntityTextUrl -> false
        else -> true
    }

    private fun slice(source: TLRPC.MessageEntity, start: Int, end: Int): TLRPC.MessageEntity? {
        val left = maxOf(start, source.offset)
        val right = minOf(end, source.offset + source.length)
        if (left >= right || (atomic(source) && right - left != source.length)) return null
        val output = SerializedData(source.objectSize)
        source.serializeToStream(output)
        val input = SerializedData(output.toByteArray())
        output.cleanup()
        val copy = TLRPC.MessageEntity.TLdeserialize(input, input.readInt32(false), false)
        input.cleanup()
        return copy?.apply { offset = left - start; length = right - left }
    }

    @JvmStatic
    fun prepare(account: Int, params: SendMessageParams): Plan? {
        val selected = params.entities as? Selected ?: return null
        val text = params.caption ?: return null
        if (selected.account != account || params.peer != selected.dialog || !InuHooks.isCurrentSlot(account, selected.generation) ||
            params.scheduleDate != 0 || params.ttl != 0 || params.payStars != 0L || params.stars != 0L ||
            params.retryMessageObject != null || params.suggestionParams != null || !allowed(account, params.peer)) return null
        val max = limit(account)
        if (text.codePointCount(0, text.length) !in (max + 1)..MAX) return null
        val messageLimit = MessagesController.getInstance(account).maxMessageLength.takeIf { it > 0 } ?: 4096
        val ranges = selected.filter(::atomic).map { intArrayOf(it.offset, it.offset + it.length) }
        var start = 0
        val parts = CaptionChunks.ends(text, max, messageLimit, ranges).map { end ->
            val entities = selected.mapNotNullTo(ArrayList()) { slice(it, start, end) }
            Part(text.substring(start, end), entities).also { start = end }
        }
        return Plan(parts.first(), parts.drop(1), selected.generation, params.peer, !params.notify, params.replyToTopMsg)
    }

    @JvmStatic
    fun track(message: TLRPC.Message, plan: Plan?) {
        if (plan != null) pending[message] = plan
    }

    @JvmStatic
    fun delivered(account: Int, message: TLRPC.Message) {
        val plan = pending.remove(message) ?: return
        if (message.id <= 0 || message.dialog_id != plan.dialog) return
        AndroidUtilities.runOnUIThread({
            if (!InuHooks.isCurrentSlot(account, plan.generation) || !UserConfig.getInstance(account).isClientActivated) return@runOnUIThread
            if (!allowed(account, plan.dialog)) {
                BulletinFactory.global().createErrorBulletin(LocaleController.getString(R.string.InuLongCaptionUnavailable)).show()
                return@runOnUIThread
            }
            val reply = MessageObject(account, message, false, true)
            val sender = SendMessagesHelper.getInstance(account)
            for (part in plan.replies) {
                if (part.text.isBlank()) continue
                sender.sendMessage(SendMessageParams.of(part.text, plan.dialog, reply, plan.topic, null, false,
                    part.entities, null, null, !plan.silent, 0, 0, null, false))
            }
        }, 0L)
    }
}
