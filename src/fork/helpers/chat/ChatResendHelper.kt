package desu.inugram.helpers.chat

import android.util.Log
import android.widget.Toast
import desu.inugram.InuConfig
import desu.inugram.helpers.StickerDownloadHelper
import desu.inugram.helpers.restrictions.RestrictedFeaturesHelper
import desu.inugram.helpers.restrictions.RestrictedReferenceSender
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessageSuggestionParams
import org.telegram.messenger.R
import org.telegram.messenger.SendMessageChatArguments
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.secretmedia.EncryptedFileInputStream
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import java.io.File

internal object ChatResendHelper {
    // entiny: runs when the viewer closes, just before local media is emptied, so the file is copied out first
    fun autoSaveOneTime(activity: ChatActivity, message: MessageObject) {
        if (!InuConfig.AUTO_SAVE_ONE_TIME.value) return
        saveOneTimeMedia(activity, message, copyFirst = true, silent = true)
    }

    fun saveOneTimeMedia(activity: ChatActivity, message: MessageObject, copyFirst: Boolean = false, silent: Boolean = false) {
        val parent = activity.parentActivity ?: return
        if (!StickerDownloadHelper.ensureStoragePermission(parent)) return

        val owner = message.messageOwner ?: return
        val attach = owner.attachPath?.takeIf { it.isNotEmpty() }?.let { File(it) }?.takeIf { it.exists() }
        val source = attach
            ?: FileLoader.getInstance(activity.currentAccount).getPathToMessage(owner)?.takeIf { it.exists() }
            ?: return

        val document = message.document
        val isRound = message.isRoundVideo
        val type = when {
            message.isVoice -> 2
            message.isMusic -> 3
            isRound || message.isVideo -> 1
            else -> 0
        }
        val bulletinType = when {
            message.isVoice -> BulletinFactory.FileType.UNKNOWN
            message.isMusic -> BulletinFactory.FileType.AUDIO
            isRound || message.isVideo -> BulletinFactory.FileType.VIDEO
            else -> BulletinFactory.FileType.PHOTO
        }

        // entiny: preserve stripped .enc extension on scratch file so saveFileInternal infers correct mime type
        var plainName = source.name.removeSuffix(".enc").takeIf { it.isNotEmpty() } ?: "media"
        if (!plainName.contains('.')) {
            val ext = FileLoader.getExtensionByMimeType(document?.mime_type)
            if (!ext.isNullOrEmpty()) plainName += ext
        }
        val name = FileLoader.getDocumentFileName(document)?.takeIf { it.isNotEmpty() } ?: plainName

        val scratch = if (source.name.endsWith(".enc")) {
            val keyFile = File(FileLoader.getInternalCacheDir(), source.name + ".key")
            if (!keyFile.exists()) return
            val out = File(
                FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE) ?: return,
                "inu_save_${message.dialogId}_${message.id}_$plainName",
            )
            if (!decryptOneTimeFile(source, keyFile, out)) {
                out.delete()
                return
            }
            out
        } else if (copyFirst) {
            val out = File(
                FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE) ?: return,
                "inu_save_${message.dialogId}_${message.id}_$plainName",
            )
            try {
                source.copyTo(out, overwrite = true)
            } catch (_: Throwable) {
                out.delete()
                return
            }
            out
        } else {
            null
        }

        MediaController.saveFile((scratch ?: source).absolutePath, parent, type, name, document?.mime_type) { _ ->
            scratch?.delete()
            if (!silent) BulletinFactory.of(activity).createDownloadBulletin(bulletinType, 1, activity.themeDelegate).show()
        }
    }

    // entiny: size reads to remaining bytes because EncryptedFileInputStream advances keystream by requested length
    fun decryptOneTimeFile(source: File, keyFile: File, target: File): Boolean {
        return try {
            var complete = true
            EncryptedFileInputStream(source, keyFile).use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var remaining = source.length()
                    while (remaining > 0) {
                        val want = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = input.read(buffer, 0, want)
                        if (read <= 0) {
                            complete = false
                            break
                        }
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                }
            }
            val valid = complete && target.length() == source.length()
            if (!valid) target.delete()
            valid
        } catch (e: Throwable) {
            Log.e("ChatHelper", "one-time media decrypt failed", e)
            target.delete()
            false
        }
    }

    fun showOneTimeMediaError() {
        Toast.makeText(
            ApplicationLoader.applicationContext,
            R.string.ErrorOccurred,
            Toast.LENGTH_SHORT,
        ).show()
    }

    fun canRepeatMessage(
        activity: ChatActivity,
        selected: MessageObject,
        group: MessageObject.GroupedMessages?,
    ): Boolean {
        if (activity.chatMode != ChatActivity.MODE_DEFAULT) return false
        if (activity.currentEncryptedChat != null) return false
        val chat = activity.currentChat
        if (chat != null && !ChatObject.canSendMessages(chat)) return false
        if (selected.id <= 0 || selected.isSponsored || selected.isExpiredStory) return false
        return availableRepeatModes(activity, selected, group).isNotEmpty()
    }

    fun availableRepeatModes(
        activity: ChatActivity,
        selected: MessageObject,
        group: MessageObject.GroupedMessages?,
    ): List<Int> {
        val canForward = canForwardRepeat(activity, selected)
        val hasReply = getPendingReply(activity) != null
        val hasCopyTarget = repeatCopyTarget(activity, selected, group) != null
        val modes = ArrayList<Int>(2)
        if (hasCopyTarget || (canForward && !(hasReply && group != null && !group.isDocuments))) {
            modes.add(InuConfig.RepeatModeItem.COPY)
        }
        if (canForward) modes.add(InuConfig.RepeatModeItem.FORWARD)
        return modes
    }

    private fun canForwardRepeat(activity: ChatActivity, selected: MessageObject): Boolean {
        val noforwards = activity.isPeerNoForwards || RestrictedFeaturesHelper.noforwards(selected.messageOwner)
        return !noforwards && selected.canForwardMessage()
    }

    private fun repeatCopyTarget(
        activity: ChatActivity,
        selected: MessageObject,
        group: MessageObject.GroupedMessages?,
    ): MessageObject? {
        val target = if (group != null && !group.isDocuments) {
            group.messages.singleOrNull { !it.messageOwner?.message.isNullOrEmpty() }
        } else {
            selected.takeIf { !it.messageOwner?.message.isNullOrEmpty() || it.isAnyKindOfSticker }
        } ?: return null
        if (target.isAnyKindOfSticker) {
            if (target.document == null) return null
            val chat = activity.currentChat
            if (chat != null && !ChatObject.canSendStickers(chat)) return null
        }
        return target
    }

    fun repeatMessage(
        activity: ChatActivity,
        selected: MessageObject,
        group: MessageObject.GroupedMessages?,
        copy: Boolean,
    ) {
        val replyTo = if (copy) getPendingReply(activity) else null
        val quote = if (replyTo != null) activity.replyingQuote else null
        if (quote != null && quote.outdated) {
            activity.showQuoteMessageUpdate()
            return
        }
        if (copy && (replyTo != null || !canForwardRepeat(activity, selected))) {
            val target = repeatCopyTarget(activity, selected, group)
                ?: selected.takeIf { replyTo != null }
                ?: return
            sendAsCopy(activity, target, replyTo, quote)
            if (replyTo != null) activity.afterMessageSend()
            return
        }
        val messages = group?.messages?.let { ArrayList<MessageObject>(it) } ?: arrayListOf(selected)
        activity.forwardMessages(messages, copy, false, true, 0, 0L)
    }

    private fun sendAsCopy(
        activity: ChatActivity,
        target: MessageObject,
        replyTo: MessageObject?,
        quote: ChatActivity.ReplyQuote?,
    ) {
        val helper = SendMessagesHelper.getInstance(activity.currentAccount)
        val handled = sendMessageAsNew(
            helper, activity.currentAccount, target, activity.dialogId, replyTo, activity.threadMessage, quote,
            true, 0, 0, activity.sendMonoForumPeerId, activity.sendMessageSuggestionParams,
            activity.messageChatSendParams,
        )
        if (!handled) {
            activity.forwardMessages(arrayListOf(target), true, false, true, 0, 0L)
        }
    }

    private fun sendMessageAsNew(
        helper: SendMessagesHelper,
        account: Int,
        target: MessageObject,
        did: Long,
        replyTo: MessageObject?,
        threadMsg: MessageObject?,
        quote: ChatActivity.ReplyQuote?,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        mono: Long,
        suggest: MessageSuggestionParams?,
        sendMessageChatArguments: SendMessageChatArguments? = null,
        hideCaption: Boolean = false,
        payStars: Long = 0L,
    ): Boolean {
        val action = buildResendAction(
            helper, account, target, did, replyTo, threadMsg, quote, notify, scheduleDate,
            scheduleRepeatPeriod, mono, suggest, sendMessageChatArguments, hideCaption, payStars, null,
        ) ?: return false
        action.run()
        return true
    }

    fun buildResendAction(
        helper: SendMessagesHelper,
        account: Int,
        target: MessageObject,
        did: Long,
        replyTo: MessageObject?,
        threadMsg: MessageObject?,
        quote: ChatActivity.ReplyQuote?,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        mono: Long,
        suggest: MessageSuggestionParams?,
        sendMessageChatArguments: SendMessageChatArguments?,
        hideCaption: Boolean,
        payStars: Long,
        localFile: File?,
        requireLocalMedia: Boolean = false,
        allowRich: Boolean = false,
        preserveMediaSpoilers: Boolean = false,
        onPrepared: ((SendMessagesHelper.SendMessageParams) -> Unit)? = null,
        stickerScheduleDate: (() -> Int)? = null,
    ): Runnable? {
        if (target.isAnyKindOfSticker) {
            // entiny: stickers in public sets can be referenced by ID even in protected chats without re-upload
            return Runnable {
                helper.sendSticker(
                    target.document, null, did, replyTo, threadMsg, null, quote, null,
                    notify, stickerScheduleDate?.invoke() ?: scheduleDate, scheduleRepeatPeriod, false, target, sendMessageChatArguments, payStars, mono, suggest,
                )
            }
        }

        val params = buildResendParams(
            account, target, did, replyTo, threadMsg, notify, scheduleDate, scheduleRepeatPeriod, hideCaption, localFile, requireLocalMedia, allowRich,
        ) ?: return null
        params.replyQuote = quote
        params.monoForumPeer = mono
        params.suggestionParams = suggest
        params.payStars = payStars
        if (preserveMediaSpoilers) params.hasMediaSpoilers = target.messageOwner.media?.spoiler == true
        onPrepared?.invoke(params)
        return Runnable { helper.sendMessage(params) }
    }

    fun buildResendParams(
        account: Int,
        target: MessageObject,
        did: Long,
        replyTo: MessageObject?,
        threadMsg: MessageObject?,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        hideCaption: Boolean,
        localFile: File?,
        requireLocalMedia: Boolean = false,
        allowRich: Boolean = false,
    ): SendMessagesHelper.SendMessageParams? {
        val msg = target.messageOwner ?: return null
        val media = msg.media
        val hasMedia = media != null &&
            media !is TLRPC.TL_messageMediaEmpty &&
            media !is TLRPC.TL_messageMediaWebPage
        if (requireLocalMedia && (media?.ttl_seconds ?: 0) != 0 && localFile == null) return null

        val caption = if (hideCaption && hasMedia) null else msg.message
        val entities = if (hideCaption && hasMedia) null else msg.entities
        // entiny: re-uploaded media clears parent to skip unnecessary stock FileRefController refresh
        val parent = if (localFile == null) target else null

        if (hasMedia) {
            return when {
                media.photo is TLRPC.TL_photo -> {
                    val photo = when {
                        localFile == null -> media.photo as TLRPC.TL_photo
                        else -> freshPhoto(account, localFile) ?: return null
                    }
                    SendMessagesHelper.SendMessageParams.of(
                        photo, localFile?.absolutePath, did, replyTo, threadMsg,
                        caption, entities, null, null, notify, scheduleDate, scheduleRepeatPeriod,
                        media.ttl_seconds, parent, false,
                    ).also {
                        if (localFile == null) return@also
                        val key = rememberSentCopy(it, target)
                        // entiny: stock does not remember scheduled files, so there is no copy to wait for
                        if (key != null && scheduleDate == 0) RestrictedReferenceSender.onPhotoUploadStarted(account, key)
                    }
                }
                media.document is TLRPC.TL_document -> {
                    val source = media.document as TLRPC.TL_document
                    val document = if (localFile == null) source else freshDocument(account, source, localFile)
                    val path = localFile?.absolutePath ?: msg.attachPath
                    SendMessagesHelper.SendMessageParams.of(
                        document, null, path, did, replyTo, threadMsg,
                        caption, entities, null, null, notify, scheduleDate, scheduleRepeatPeriod,
                        media.ttl_seconds, parent, null, false,
                    ).also {
                        // entiny: params on a non-video mp4 change nosound_video in the upload request
                        val plainMp4 = localFile?.name?.endsWith("mp4", ignoreCase = true) == true && !MessageObject.isVideoDocument(source)
                        if (localFile != null && !plainMp4) rememberSentCopy(it, target)
                    }
                }
                media is TLRPC.TL_messageMediaVenue || media is TLRPC.TL_messageMediaGeo ->
                    SendMessagesHelper.SendMessageParams.of(media, did, replyTo, threadMsg, null, null, notify, scheduleDate, scheduleRepeatPeriod)
                media.phone_number != null -> {
                    val user = TLRPC.TL_userContact_old2()
                    user.phone = media.phone_number
                    user.first_name = media.first_name
                    user.last_name = media.last_name
                    user.id = media.user_id
                    SendMessagesHelper.SendMessageParams.of(user, did, replyTo, threadMsg, null, null, notify, scheduleDate, scheduleRepeatPeriod)
                }
                else -> null
            }
        }

        val rich = msg.rich_message
        if (allowRich && rich != null && rich.photos.isNullOrEmpty() && rich.documents.isNullOrEmpty()) {
            return SendMessagesHelper.SendMessageParams.ofRichMessage(rich, did, replyTo, threadMsg, null, null, notify, scheduleDate, scheduleRepeatPeriod)
        }

        val text = msg.message
        if (text.isNullOrEmpty()) return null
        val webPage = (media as? TLRPC.TL_messageMediaWebPage)?.webpage
        return SendMessagesHelper.SendMessageParams.of(
            text, did, replyTo, threadMsg,
            webPage, webPage != null, msg.entities, null, null, notify, scheduleDate, scheduleRepeatPeriod, null, false,
        )
    }

    private fun rememberSentCopy(params: SendMessagesHelper.SendMessageParams, source: MessageObject): String? {
        val key = RestrictedReferenceSender.sentCopyKey(source) ?: return null
        params.params = hashMapOf("originalPath" to key)
        return key
    }

    private fun freshPhoto(account: Int, file: File): TLRPC.TL_photo? =
        SendMessagesHelper.getInstance(account).generatePhotoSizes(file.absolutePath, null)

    private fun freshDocument(account: Int, source: TLRPC.TL_document, file: File): TLRPC.TL_document {
        val document = TLRPC.TL_document()
        document.id = 0
        document.access_hash = 0
        document.dc_id = 0
        document.file_reference = ByteArray(0)
        document.date = ConnectionsManager.getInstance(account).currentTime
        document.mime_type = source.mime_type ?: "application/octet-stream"
        document.file_name = source.file_name
        document.file_name_fixed = source.file_name_fixed
        document.size = file.length()
        document.localPath = file.absolutePath
        document.attributes = ArrayList(source.attributes)
        // entiny: only attach cached or stripped thumbs so missing server thumbs don't fail upload
        for (thumb in source.thumbs) {
            if (thumb is TLRPC.TL_photoStrippedSize || thumbCacheFile(thumb)?.exists() == true) {
                document.thumbs.add(thumb)
            }
        }
        if (document.thumbs.isNotEmpty()) {
            document.flags = document.flags or 1
        }
        return document
    }

    private fun thumbCacheFile(size: TLRPC.PhotoSize): File? {
        val location = size.location ?: return null
        return File(
            FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE),
            "${location.volume_id}_${location.local_id}.jpg",
        )
    }

    private fun getPendingReply(activity: ChatActivity): MessageObject? {
        val reply = activity.replyingMessageObject ?: return null
        if (reply === activity.threadMessage || reply.isTopicMainMessage) return null
        return reply
    }
}
