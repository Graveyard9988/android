package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import desu.inugram.helpers.security.GhostScheduleHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SendMessageChatArguments
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.SerializedData
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*

// entiny: behavior follows gettele/android "merge consecutive messages" (GPL-2)
object MergeMessagesHelper {
    private const val WINDOW_SECONDS = 120
    private const val SEPARATOR = "\n"
    private const val MAX_ENTITIES = 100

    private data class ThreadKey(
        val account: Int,
        val dialogId: Long,
        val topicId: Long,
        val userId: Long = UserConfig.getInstance(account).clientUserId,
    )

    private class Part(val text: String, val entities: List<TLRPC.MessageEntity>)

    private class Chain(
        val key: ThreadKey,
        val messageId: Int,
        val baseText: String,
        val baseEntities: List<TLRPC.MessageEntity>,
        val topicRoot: MessageObject?,
        val chatArguments: SendMessageChatArguments?,
    ) {
        val parts = ArrayList<Part>()
        var delivered = 0
        var included = 0

        val length get() = baseText.length + parts.sumOf { SEPARATOR.length + it.text.length }
        val entityCount get() = baseEntities.size + parts.sumOf { it.entities.size }
    }

    private val chains = HashMap<ThreadKey, Chain>()
    private val mergedAt = HashMap<Pair<ThreadKey, Int>, Int>()
    private var skip = false

    @JvmStatic
    fun sendAsNew(send: Runnable) {
        val previous = skip
        skip = true
        try {
            send.run()
        } finally {
            skip = previous
        }
    }

    fun preserveSendAsNew(send: Runnable): Runnable = if (skip) Runnable { sendAsNew(send) } else send

    @JvmStatic
    fun canSendAsNew(account: Int, dialogId: Long, topicId: Long): Boolean {
        if (!InuConfig.MERGE_MESSAGES.value || !isPeerAllowed(account, dialogId)) return false
        return findTarget(ThreadKey(account, dialogId, topicId)) != null
    }

    @JvmStatic
    fun intercept(account: Int, params: SendMessagesHelper.SendMessageParams): Boolean {
        if (!params.inu_mergeTyped) return false
        params.inu_mergeTyped = false
        if (skip || !InuConfig.MERGE_MESSAGES.value) return false
        if (!isPlainText(params) || !isPeerAllowed(account, params.peer)) return false
        if (params.entities.isNullOrEmpty() && MessagesController.getInstance(account).diceEmojies.contains(params.message.replace("\uFE0F", ""))) return false
        if (GhostScheduleHelper.paramsDate(account, params) != 0) return false

        val key = ThreadKey(account, params.peer, params.inu_mergeTopic)
        val part = Part(params.message, copyEntities(params.entities))
        val active = chains[key]
        val chain = active ?: run {
            // entiny: a merge has no pending bubble, offline the typed text would just vanish
            if (!isOnline(account)) return false
            val target = findTarget(key) ?: return false
            Chain(
                key, target.id, target.messageOwner.message, copyEntities(target.messageOwner.entities),
                params.replyToTopMsg, params.sendMessageChatArguments,
            )
        }
        val maxLength = MessagesController.getInstance(account).maxMessageLength
        if (chain.length + SEPARATOR.length + part.text.length > maxLength) return false
        if (chain.entityCount + part.entities.size > MAX_ENTITIES) return false

        chain.parts.add(part)
        mergedAt[key to chain.messageId] = ConnectionsManager.getInstance(account).currentTime
        if (active == null) {
            chains[key] = chain
            sendEdit(chain)
        }
        // entiny: stock clears the draft inside the send this one skips
        MediaDataController.getInstance(account).cleanDraft(params.peer, (params.replyToTopMsg?.id ?: 0).toLong(), false)
        return true
    }

    private fun isPlainText(params: SendMessagesHelper.SendMessageParams): Boolean {
        val text = params.message?.trim()
        if (text.isNullOrEmpty() || text.startsWith("/") || params.caption != null) return false
        if (params.photo != null || params.document != null || params.game != null || params.poll != null) return false
        if (params.todo != null || params.invoice != null || params.location != null || params.user != null) return false
        if (params.mediaWebPage != null || params.webPage != null || params.richMessage != null) return false
        if (params.replyMarkup != null || params.replyQuote != null || params.replyToStoryItem != null) return false
        if (params.sendingStory != null || params.retryMessageObject != null || params.suggestionParams != null) return false
        if (params.scheduleDate != 0 || params.ttl != 0 || !params.notify) return false
        if (params.effect_id != 0L || params.stars != 0L || params.payStars != 0L || params.monoForumPeer != 0L) return false
        if (params.quick_reply_shortcut != null || params.quick_reply_shortcut_id != 0) return false
        if (params.replyToTopMsg != null && params.replyToTopMsg.id.toLong() != params.inu_mergeTopic) return false
        val reply = params.replyToMsg
        return reply == null || (params.inu_mergeTopic != 0L && reply.id.toLong() == params.inu_mergeTopic)
    }

    private fun isPeerAllowed(account: Int, dialogId: Long): Boolean {
        if (dialogId == 0L || DialogObject.isEncryptedDialog(dialogId)) return false
        if (dialogId == UserConfig.getInstance(account).clientUserId) return true
        val controller = MessagesController.getInstance(account)
        if (controller.getSendPaidMessagesStars(dialogId) > 0) return false
        if (dialogId > 0) {
            val user = controller.getUser(dialogId) ?: return false
            return !user.bot && !user.support && !user.deleted
        }
        val chat = controller.getChat(-dialogId) ?: return false
        if (chat.left || chat.kicked || ChatObject.isMonoForum(chat)) return false
        return !ChatObject.isChannel(chat) || chat.megagroup
    }

    private fun isOnline(account: Int): Boolean {
        val state = ConnectionsManager.getInstance(account).connectionState
        return state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating
    }

    private fun lastMessage(key: ThreadKey): MessageObject? =
        MessagesController.getInstance(key.account).dialogMessage.get(key.dialogId)?.filterNotNull()?.maxByOrNull { it.id }

    // entiny: only the newest message of the chat, ours, plain and recent can take the next text
    private fun findTarget(key: ThreadKey): MessageObject? {
        val message = lastMessage(key) ?: return null
        val owner = message.messageOwner ?: return null
        if (!owner.out || owner.id <= 0 || message.scheduled || message.isEphemeral) return null
        if (owner.send_state != MessageObject.MESSAGE_SEND_STATE_SENT || owner.action != null) return null
        if (owner.message.isNullOrEmpty() || owner.fwd_from != null || owner.via_bot_id != 0L || owner.reply_markup != null) return null
        val media = owner.media
        if (media != null && media !is TLRPC.TL_messageMediaEmpty && media !is TLRPC.TL_messageMediaWebPage) return null

        val controller = MessagesController.getInstance(key.account)
        val chat = if (key.dialogId < 0) controller.getChat(-key.dialogId) else null
        val topic = if (chat != null && ChatObject.isForum(chat)) key.topicId.coerceAtLeast(1) else 0L
        if (topic == 0L && key.topicId != 0L) return null
        if (topic != 0L && message.topicId != topic) return null

        val selfId = UserConfig.getInstance(key.account).clientUserId
        if (key.dialogId != selfId) {
            val author = if (chat != null) ChatObject.getSendAsPeerId(chat, controller.getChatFull(-key.dialogId), true) else selfId
            if (MessageObject.getPeerId(owner.from_id) != author) return null
        }

        val since = maxOf(owner.date, mergedAt[key to message.id] ?: 0)
        if (ConnectionsManager.getInstance(key.account).currentTime - since > WINDOW_SECONDS) return null
        return if (message.canEditMessage(chat)) message else null
    }

    private fun copyEntities(source: List<TLRPC.MessageEntity>?): List<TLRPC.MessageEntity> =
        source?.map { copyEntity(it) } ?: emptyList()

    private fun copyEntity(entity: TLRPC.MessageEntity): TLRPC.MessageEntity {
        val out = SerializedData(entity.objectSize)
        entity.serializeToStream(out)
        val input = SerializedData(out.toByteArray())
        val copy = TLRPC.MessageEntity.TLdeserialize(input, input.readInt32(false), false)
        out.cleanup()
        input.cleanup()
        return copy
    }

    private fun sendEdit(chain: Chain) {
        chain.included = chain.parts.size
        val text = StringBuilder(chain.baseText)
        val entities = ArrayList(chain.baseEntities)
        for (part in chain.parts) {
            text.append(SEPARATOR)
            for (entity in part.entities) {
                entities.add(copyEntity(entity).apply { offset += text.length })
            }
            text.append(part.text)
        }

        val account = chain.key.account
        val controller = MessagesController.getInstance(account)
        val request = TLMethod_messages_editMessage()
        request.peer = controller.getInputPeer(chain.key.dialogId)
        request.id = chain.messageId
        request.message = text.toString()
        request.flags = request.flags or 2048
        request.entities = entities
        request.flags = request.flags or 8
        val media = lastMessage(chain.key)?.takeIf { it.id == chain.messageId }?.messageOwner?.media
        val preview = media as? TLRPC.TL_messageMediaWebPage
        val link = preview?.webpage?.url
        if (preview == null || link.isNullOrEmpty()) {
            request.no_webpage = true
        } else {
            request.media = TLRPC.TL_inputMediaWebPage().apply {
                url = link
                force_large_media = preview.force_large_media
                force_small_media = preview.force_small_media
            }
            request.flags = request.flags or 16384
        }

        ConnectionsManager.getInstance(account).sendRequest(request) { response, _ ->
            val updates = response as? TLGen_Updates
            if (updates != null && UserConfig.getInstance(account).clientUserId == chain.key.userId) controller.processUpdates(updates, false)
            AndroidUtilities.runOnUIThread { onEdited(chain, updates != null, text.toString(), entities) }
        }
    }

    private fun onEdited(chain: Chain, success: Boolean, text: String, entities: ArrayList<TLRPC.MessageEntity>) {
        if (chains[chain.key] !== chain) return
        if (UserConfig.getInstance(chain.key.account).clientUserId != chain.key.userId) {
            chains.remove(chain.key)
            return
        }
        if (!success) {
            chains.remove(chain.key)
            sendSeparately(chain)
            return
        }
        chain.delivered = chain.included
        // entiny: the update lands later, the next merge must not start from the old text
        lastMessage(chain.key)?.takeIf { it.id == chain.messageId }?.messageOwner?.let {
            it.message = text
            it.entities = entities
        }
        if (chain.delivered == chain.parts.size) {
            chains.remove(chain.key)
        } else if (lastMessage(chain.key)?.id == chain.messageId) {
            sendEdit(chain)
        } else {
            // entiny: someone wrote meanwhile, appending now would put the text above their message
            chains.remove(chain.key)
            sendSeparately(chain)
        }
    }

    private fun sendSeparately(chain: Chain) {
        val helper = SendMessagesHelper.getInstance(chain.key.account)
        for (part in chain.parts.drop(chain.delivered)) {
            val params = SendMessagesHelper.SendMessageParams()
            params.message = part.text
            params.peer = chain.key.dialogId
            params.entities = if (part.entities.isEmpty()) null else ArrayList(part.entities)
            params.notify = true
            params.searchLinks = true
            params.replyToMsg = chain.topicRoot
            params.replyToTopMsg = chain.topicRoot
            params.sendMessageChatArguments = chain.chatArguments
            helper.sendMessage(params)
        }
    }
}
