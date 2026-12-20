package desu.inugram.helpers.feed

import desu.inugram.helpers.chat.ChatHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.tgnet.NativeByteBuffer
import org.telegram.tgnet.RequestDelegate
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.PhotoViewer
import java.util.Calendar
import java.util.LinkedHashMap

object FeedMessageUtils {

    const val SEARCH_TYPE_FEED = 4

    private const val CONTENT_TYPE_ACTION = 1
    private const val CONTENT_TYPE_UNREAD_DIVIDER = 2
    private const val PRIVATE_CHANNEL_LINK_MARKER = "/c/"

    @JvmStatic
    fun copyFeedPostLink(chatActivity: ChatActivity?, message: MessageObject?) {
        if (chatActivity == null || message == null) return
        val chat = chatActivity.getMessagesController().getChat(-message.dialogId)
        if (!ChatObject.isChannel(chat)) return
        val request = TLRPC.TL_channels_exportMessageLink()
        request.id = message.realId
        request.channel = MessagesController.getInputChannel(chat)
        chatActivity.getConnectionsManager().sendRequest(request, RequestDelegate { response, _ ->
            AndroidUtilities.runOnUIThread { onPostLinkExported(response, chatActivity) }
        })
    }

    @JvmStatic
    fun copyTranslationState(from: MessageObject?, to: MessageObject?) {
        if (from == null || to == null || from === to) return
        val source = from.messageOwner ?: return
        val target = to.messageOwner ?: return
        target.translatedText = source.translatedText
        target.translatedToLanguage = source.translatedToLanguage
        target.translatedVoiceTranscription = source.translatedVoiceTranscription
        target.translatedPoll = source.translatedPoll
        target.summaryText = source.summaryText
        target.summarizedOpen = source.summarizedOpen
        target.translatedSummaryText = source.translatedSummaryText
        target.translatedSummaryLanguage = source.translatedSummaryLanguage
    }

    private val dateCalendar = object : ThreadLocal<Calendar>() {
        override fun initialValue(): Calendar = Calendar.getInstance()
    }

    @JvmStatic
    fun createDateHeader(currentAccount: Int, message: MessageObject, stableId: Int): MessageObject {
        val header = TLRPC.TL_message()
        header.message = LocaleController.formatDateChat(message.messageOwner.date.toLong())
        header.id = 0

        val calendar = dateCalendar.get()!!
        calendar.timeInMillis = message.messageOwner.date * 1000L
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        header.date = (calendar.timeInMillis / 1000L).toInt()

        val result = MessageObject(currentAccount, header, false, false)
        result.type = MessageObject.TYPE_DATE
        result.contentType = CONTENT_TYPE_ACTION
        result.isDateObject = true
        result.stableId = stableId
        return result
    }

    @JvmStatic
    fun createUnreadDivider(currentAccount: Int, stableId: Int): MessageObject {
        val divider = TLRPC.TL_message()
        divider.message = ""
        divider.id = 0

        val result = MessageObject(currentAccount, divider, false, false)
        result.type = MessageObject.TYPE_LOADING
        result.contentType = CONTENT_TYPE_UNREAD_DIVIDER
        result.stableId = stableId
        return result
    }

    @JvmStatic
    fun filterAllowedOptions(items: ArrayList<CharSequence>, options: ArrayList<Int>, icons: ArrayList<Int>) {
        for (i in options.size - 1 downTo 0) {
            if (!isAllowedFeedOption(options[i])) {
                icons.removeAt(i)
                items.removeAt(i)
                options.removeAt(i)
            }
        }
    }

    @JvmStatic
    fun getForwardingMessageObject(currentAccount: Int, isFeedSearch: Boolean, message: MessageObject?): MessageObject? {
        if (!isFeedSearch || message == null || message.id == message.realId) {
            return message
        }
        val copy = copyMessage(message.messageOwner)
        copy.id = message.realId
        copy.realId = 0
        copy.dialog_id = message.dialogId

        val result = MessageObject(
            currentAccount, copy, message.replyMessageObject,
            null, null, null, null, false, true, 0L, false, false, false
        )
        result.isPrimaryGroupMessage = message.isPrimaryGroupMessage
        result.localGroupId = message.localGroupId
        result.copyStableParams(message)
        return result
    }

    @JvmStatic
    fun resolveForForward(currentAccount: Int, messages: ArrayList<MessageObject>?) {
        if (messages == null) return
        for (i in 0 until messages.size) {
            val resolved = getForwardingMessageObject(currentAccount, true, messages[i])
            if (resolved != null) messages[i] = resolved
        }
    }

    @JvmStatic
    fun groupForForward(currentAccount: Int, messages: ArrayList<MessageObject>?): ArrayList<ArrayList<MessageObject>> {
        val grouped = LinkedHashMap<Long, ArrayList<MessageObject>>()
        if (messages == null) return ArrayList()
        for (message in messages) {
            val resolved = getForwardingMessageObject(currentAccount, true, message) ?: continue
            grouped.getOrPut(resolved.dialogId) { ArrayList() }.add(resolved)
        }
        return ArrayList(grouped.values)
    }

    @JvmStatic
    fun sendForwarded(
        chat: ChatActivity,
        messages: ArrayList<MessageObject>?,
        dialogId: Long,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        payStars: Long,
    ) {
        val helper = chat.getSendMessagesHelper()
        val monoForumPeer = chat.getSendMonoForumPeerId()
        val suggestionParams = chat.getSendMessageSuggestionParams()
        for (batch in groupForForward(chat.getCurrentAccount(), messages)) {
            helper.sendMessage(
                batch,
                dialogId,
                ChatHelper.pendingHideAuthor,
                ChatHelper.pendingHideCaption,
                notify,
                scheduleDate,
                scheduleRepeatPeriod,
                null,
                -1,
                payStars,
                monoForumPeer,
                suggestionParams,
            )
        }
    }

    // entiny: returns null when not a feed media album so stock single-media path handles it
    @JvmStatic
    fun openAlbumPhotoViewer(
        chat: ChatActivity,
        message: MessageObject,
        provider: PhotoViewer.PhotoViewerProvider?,
    ): Boolean? {
        val feedGroup = chat.getValidGroupedMessage(message) ?: return null
        if (!message.isVideo && message.type != MessageObject.TYPE_PHOTO) return null
        PhotoViewer.getInstance().setParentChatActivity(chat)
        val album = ArrayList<MessageObject>()
        for (m in feedGroup.messages) {
            if (m.isVideo || m.type == MessageObject.TYPE_PHOTO) {
                album.add(m)
            }
        }
        val index = album.indexOf(message)
        return PhotoViewer.getInstance().openPhoto(album, if (index < 0) 0 else index, 0L, 0L, 0L, provider)
    }

    @JvmStatic
    fun getPlaybackScrollMessageId(isFeedSearch: Boolean, dialogId: Long, playingMessage: MessageObject?): Int {
        if (playingMessage == null) return 0
        if (!isFeedSearch && playingMessage.searchType == SEARCH_TYPE_FEED && playingMessage.dialogId == dialogId) {
            return playingMessage.realId
        }
        return playingMessage.id
    }

    @JvmStatic
    fun isAllowedFeedOption(option: Int): Boolean = when (option) {
        ChatActivity.OPTION_FORWARD,
        ChatActivity.OPTION_COPY,
        ChatActivity.OPTION_SAVE_TO_GALLERY,
        ChatActivity.OPTION_SHARE,
        ChatActivity.OPTION_SAVE_TO_GALLERY2,
        ChatActivity.OPTION_SAVE_TO_DOWNLOADS_OR_MUSIC,
        ChatActivity.OPTION_COPY_PHONE_NUMBER,
        ChatActivity.OPTION_COPY_LINK,
        ChatActivity.OPTION_TRANSLATE,
        ChatHelper.OPTION_SAVE,
        ChatHelper.OPTION_DETAILS,
        ChatHelper.OPTION_SHOW_IN_CHAT,
        ChatHelper.OPTION_TRANSLATE_REVERT,
        ChatHelper.OPTION_FORWARD_NO_QUOTE,
        ChatHelper.OPTION_SUMMARIZE,
        ChatHelper.OPTION_REMOVE_FROM_CACHE,
        ChatHelper.OPTION_COPY_MEDIA,
        ChatHelper.OPTION_SHOW_JSON,
        ChatHelper.OPTION_SAVE_STICKER_TO_DOWNLOADS,
        ChatHelper.OPTION_MARK_AS_READ,
        ChatHelper.OPTION_AI_SUMMARIZE,
        ChatHelper.OPTION_ADD_FILTER,
        ChatHelper.OPTION_MARK_VIEWED,
        ChatHelper.OPTION_SAVE_ONE_TIME,
        ChatHelper.OPTION_SHARE_ONE_TIME,
        ChatHelper.OPTION_FORWARD_ONE_TIME,
        ChatHelper.OPTION_SET_REMINDER,
        ChatHelper.OPTION_HIDE_MESSAGE,
        ChatHelper.OPTION_PLUGIN_ACTIONS,
        ChatHelper.OPTION_SAVE_VOICE_TO_DOWNLOADS,
        ChatHelper.OPTION_BOOKMARK,
        ChatHelper.OPTION_SELECT,
        ChatHelper.OPTION_CONVERT_PRICES,
        ChatHelper.OPTION_POLL_PREVIEW,
        ChatHelper.OPTION_HIDE_SENDER -> true
        else -> false
    }

    @JvmStatic
    fun isPostRow(message: MessageObject?): Boolean =
        message != null &&
            !message.isDateObject &&
            message.type != MessageObject.TYPE_LOADING &&
            !message.isSponsored

    private fun onPostLinkExported(response: TLObject?, chatActivity: ChatActivity) {
        if (response !is TLRPC.TL_exportedMessageLink) return
        val link = response.link
        if (AndroidUtilities.addToClipboard(link) && BulletinFactory.canShowBulletin(chatActivity)) {
            BulletinFactory.of(chatActivity).createCopyLinkBulletin(link.contains(PRIVATE_CHANNEL_LINK_MARKER)).show()
        }
    }

    internal fun copyMessage(message: TLRPC.Message): TLRPC.Message {
        val copy: TLRPC.Message = try {
            val size = message.objectSize
            val buffer = NativeByteBuffer(size)
            try {
                message.serializeToStream(buffer)
                buffer.rewind()
                TLRPC.Message.TLdeserialize(buffer, buffer.readInt32(false), false) ?: fallbackCopy(message)
            } finally {
                buffer.reuse()
            }
        } catch (e: Exception) {
            FileLog.e(e)
            fallbackCopy(message)
        }
        copyTransientFields(message, copy)
        return copy
    }

    private fun copyTransientFields(src: TLRPC.Message, dst: TLRPC.Message) {
        dst.send_state = src.send_state
        dst.fwd_msg_id = src.fwd_msg_id
        dst.params = src.params
        dst.random_id = src.random_id
        dst.local_id = src.local_id
        dst.attachPath = src.attachPath
        dst.dialog_id = src.dialog_id
        dst.ttl = src.ttl
        dst.destroyTime = src.destroyTime
        dst.destroyTimeMillis = src.destroyTimeMillis
        dst.layer = src.layer
        dst.seq_in = src.seq_in
        dst.seq_out = src.seq_out
        dst.with_my_score = src.with_my_score
        dst.replyMessage = src.replyMessage
        dst.replyStory = src.replyStory
        dst.reqId = src.reqId
        dst.realId = src.realId
        dst.stickerVerified = src.stickerVerified
        dst.isThreadMessage = src.isThreadMessage
        dst.voiceTranscription = src.voiceTranscription
        dst.voiceTranscriptionOpen = src.voiceTranscriptionOpen
        dst.voiceTranscriptionRated = src.voiceTranscriptionRated
        dst.voiceTranscriptionFinal = src.voiceTranscriptionFinal
        dst.voiceTranscriptionForce = src.voiceTranscriptionForce
        dst.voiceTranscriptionId = src.voiceTranscriptionId
        dst.premiumEffectWasPlayed = src.premiumEffectWasPlayed
        dst.originalLanguage = src.originalLanguage
        dst.translatedToLanguage = src.translatedToLanguage
        dst.translatedText = src.translatedText
        dst.translatedVoiceTranscription = src.translatedVoiceTranscription
        dst.translatedPoll = src.translatedPoll
        dst.summaryText = src.summaryText
        dst.summarizedOpen = src.summarizedOpen
        dst.translatedSummaryText = src.translatedSummaryText
        dst.translatedSummaryLanguage = src.translatedSummaryLanguage
        dst.quick_reply_shortcut = src.quick_reply_shortcut
    }

    private fun fallbackCopy(message: TLRPC.Message): TLRPC.TL_message = TLRPC.TL_message().apply {
        id = message.id
        from_id = message.from_id
        from_boosts_applied = message.from_boosts_applied
        peer_id = message.peer_id
        saved_peer_id = message.saved_peer_id
        date = message.date
        expire_date = message.expire_date
        action = message.action
        this.message = message.message
        media = message.media
        flags = message.flags
        flags2 = message.flags2
        mentioned = message.mentioned
        media_unread = message.media_unread
        out = message.out
        unread = message.unread
        entities = message.entities
        via_bot_name = message.via_bot_name
        reply_markup = message.reply_markup
        views = message.views
        forwards = message.forwards
        replies = message.replies
        edit_date = message.edit_date
        silent = message.silent
        post = message.post
        from_scheduled = message.from_scheduled
        legacy = message.legacy
        edit_hide = message.edit_hide
        pinned = message.pinned
        fwd_from = message.fwd_from
        via_bot_id = message.via_bot_id
        via_business_bot_id = message.via_business_bot_id
        reply_to = message.reply_to
        post_author = message.post_author
        grouped_id = message.grouped_id
        reactions = message.reactions
        restriction_reason = message.restriction_reason
        ttl_period = message.ttl_period
        quick_reply_shortcut_id = message.quick_reply_shortcut_id
        effect = message.effect
        noforwards = message.noforwards
        invert_media = message.invert_media
        offline = message.offline
        factcheck = message.factcheck
    }
}
