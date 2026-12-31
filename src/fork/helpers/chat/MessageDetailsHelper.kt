package desu.inugram.helpers.chat

import desu.inugram.helpers.archive.DeletedMessagesHelper
import desu.inugram.helpers.archive.EditHistoryHelper
import android.media.MediaExtractor
import android.media.MediaFormat
import desu.inugram.ui.MessageDetailsActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.ContactsController
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import java.io.File
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import org.telegram.tlgen.*

object MessageDetailsHelper {

    const val ITEM_CREATOR = 0
    const val ITEM_FILE = 1
    const val ITEM_PEER = 2

    data class DetailItem(
        val title: CharSequence,
        var subtitle: CharSequence? = null,
        val iconRes: Int,
        var realValue: String? = null,
        val itemId: Int = -1,
        val ownerId: Long = 0L,
        val mimeType: String? = null,
        val inputStickerSet: TLGen_InputStickerSet? = null,
    )

    private class FileProbe(
        val file: File,
        val insights: MediaInsights?,
        val audioSampleRate: Int = 0,
        val audioChannels: Int = 0,
        val audioBitDepth: Int = 0,
        val audioBitrate: Long = 0L,
        val videoFrameRate: Float = 0f,
        val videoBitrate: Long = 0L,
        val videoCodec: String? = null,
    )

    private fun resolveLocalFile(account: Int, owner: TLRPC.Message): File? =
        FileLoader.getInstance(account).getPathToMessage(owner)?.takeIf { it.isFile }
            ?: owner.attachPath?.takeIf { it.isNotEmpty() }?.let { File(it) }?.takeIf { it.isFile }

    private fun probeFile(file: File, mime: String, audio: Boolean, video: Boolean): FileProbe {
        val insights = MediaInsights(file, mime, audio, video)
        var sampleRate = insights.sampleRate
        var audioChannels = 0
        var bitDepth = insights.bitDepth
        var audioBitrate = insights.audioBitrate
        var frameRate = 0f
        var videoBitrate = 0L
        var videoCodec: String? = null
        if (audio || video) {
            try {
                withExtractor(file.absolutePath) { extractor ->
                    for (i in 0 until extractor.trackCount) {
                        val format = extractor.getTrackFormat(i)
                        val trkMime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (audio && trkMime.startsWith("audio/")) {
                            if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) audioChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            if (format.containsKey(MediaFormat.KEY_BIT_RATE)) audioBitrate = format.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                            if (format.containsKey("bits-per-sample")) bitDepth = format.getInteger("bits-per-sample")
                            break
                        } else if (video) {
                            if (trkMime.startsWith("video/")) {
                                if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                                    frameRate = try { format.getFloat(MediaFormat.KEY_FRAME_RATE) } catch (_: Exception) { format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
                                }
                                if (format.containsKey(MediaFormat.KEY_BIT_RATE)) videoBitrate = format.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                                if (videoCodec.isNullOrEmpty()) videoCodec = trkMime.removePrefix("video/")
                            } else if (trkMime.startsWith("audio/")) {
                                if (format.containsKey(MediaFormat.KEY_BIT_RATE)) audioBitrate = format.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                                if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) audioChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        return FileProbe(file, insights, sampleRate, audioChannels, bitDepth, audioBitrate, frameRate, videoBitrate, videoCodec)
    }

    class Source(val account: Int, private val message: MessageObject) {
        private val owner = message.messageOwner
        private val media = owner?.let { MessageObject.getMedia(it) }
        private val doc = message.document ?: media?.document
        private val mime = (message.mimeType?.takeIf { it.isNotBlank() } ?: doc?.mime_type).orEmpty().lowercase(Locale.US)
        private val localFile = owner?.let { resolveLocalFile(account, it) }

        val json: TLObject? = message.currentEvent ?: owner

        fun load(onReady: (List<List<DetailItem>>) -> Unit) {
            onReady(buildOrderedDetailItems(account, message, localFile, null))
            val audio = message.isVoice || message.isMusic
            val video = message.isVideo || message.isRoundVideo || message.isGif
            val attachment = media?.document != null || media?.photo != null
            val file = localFile ?: return
            if (!attachment && !audio && !video) return
            Utilities.globalQueue.postRunnable {
                val probe = probeFile(file, mime, audio, video)
                AndroidUtilities.runOnUIThread { onReady(buildOrderedDetailItems(account, message, file, probe)) }
            }
        }
    }

    @JvmStatic
    fun open(fragment: BaseFragment, message: MessageObject) {
        fragment.presentFragment(MessageDetailsActivity(Source(fragment.currentAccount, message)))
    }

    private fun peerText(name: String?, username: String?, id: Long): String =
        listOfNotNull(name?.takeIf { it.isNotBlank() }, username?.let { "@$it" }, id.toString()).joinToString("\n")

    private fun peerItem(account: Int, peerId: Long, title: CharSequence): DetailItem? {
        if (peerId == 0L) return null
        val controller = MessagesController.getInstance(account)
        val text = if (peerId > 0) {
            val user = controller.getUser(peerId)
            peerText(user?.let { UserObject.getUserName(it) }, user?.let { UserObject.getPublicUsername(it) }, peerId)
        } else {
            val chat = controller.getChat(-peerId)
            peerText(chat?.title, chat?.let { ChatObject.getPublicUsername(it) }, -peerId)
        }
        val icon = if (peerId > 0) R.drawable.msg_contacts else R.drawable.msg_groups
        return DetailItem(title, text, icon, itemId = ITEM_PEER, ownerId = peerId)
    }

    private fun chatTitle(account: Int, dialogId: Long): String {
        val chat = if (dialogId < 0) MessagesController.getInstance(account).getChat(-dialogId) else null
        return LocaleController.getString(
            when {
                chat == null -> R.string.InuMsgDetailChat
                ChatObject.isChannelAndNotMegaGroup(chat) -> R.string.AccDescrChannel
                else -> R.string.AccDescrGroup
            }
        )
    }

    private fun stickerPackLabel(
        account: Int,
        inputStickerSet: TLGen_InputStickerSet,
        doc: TLRPC.Document?,
    ): String? {
        val pack = MediaDataController.getInstance(account).getStickerSet(inputStickerSet, null, false) ?: return null
        val name = pack.set?.short_name.orEmpty()
        val index = pack.documents?.indexOfFirst { it.id == doc?.id } ?: -1
        return when {
            name.isNotEmpty() && index >= 0 -> "$name/$index"
            name.isNotEmpty() -> name
            index >= 0 -> index.toString()
            else -> null
        }
    }

    private fun buildOrderedDetailItems(
        account: Int,
        messageObject: MessageObject,
        preResolvedFile: File? = null,
        probe: FileProbe? = null,
    ): List<List<DetailItem>> {
        val owner = messageObject.messageOwner ?: return emptyList()
        val headerItems = mutableListOf<DetailItem>()
        val datesItems = mutableListOf<DetailItem>()
        val middleItems = mutableListOf<DetailItem>()

        val idVal = if (messageObject.currentEvent != null) messageObject.currentEvent.id.toString() else owner.id.toString()
        headerItems.add(DetailItem("ID", idVal, R.drawable.msg_info))
        val text = (messageObject.caption?.takeIf { it.isNotEmpty() } ?: messageObject.messageText)?.toString().orEmpty()
        if (text.isNotEmpty()) {
            headerItems.add(DetailItem(LocaleController.getString(R.string.Message), text, R.drawable.msg_msgbubble3))
        }
        peerItem(account, messageObject.dialogId, chatTitle(account, messageObject.dialogId))?.let { headerItems.add(it) }
        peerItem(account, messageObject.fromChatId, LocaleController.getString(R.string.From))?.let { headerItems.add(it) }

        if (owner.views > 0) {
            datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailViews), owner.views.toString(), R.drawable.msg_view_file))
        }
        if (owner.forwards > 0) {
            datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailForwards), owner.forwards.toString(), R.drawable.msg_forward))
        }

        val media = MessageObject.getMedia(owner)
        val doc = media?.webpage?.document ?: media?.document
        var inputStickerSet: TLGen_InputStickerSet? = null
        var associatedEmoji: String? = null
        var isAdaptiveTextColor = false
        var isCustomEmoji = false
        var hasSticker = false

        if (doc != null) {
            for (attr in doc.attributes) {
                when (attr) {
                    is TLRPC.TL_documentAttributeSticker -> {
                        hasSticker = true
                        associatedEmoji = attr.alt
                        attr.stickerset?.let { inputStickerSet = it }
                    }
                    is TLRPC.TL_documentAttributeCustomEmoji -> {
                        hasSticker = true
                        isCustomEmoji = true
                        associatedEmoji = attr.alt
                        isAdaptiveTextColor = attr.text_color
                        attr.stickerset?.let { inputStickerSet = it }
                    }
                    else -> {}
                }
            }
        }

        inputStickerSet?.takeIf { it.id > 0 }?.let { set ->
            val id = set.id.toString()
            val label = stickerPackLabel(account, set, doc)
            if (label != null && label != id) {
                datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailStickerSetId), id, R.drawable.msg_sticker))
            }
            val ownerId = extractStickerSetOwnerId(set.id)
            if (ownerId > 0) {
                val ownerTitleRes = if (isCustomEmoji) R.string.InuMsgDetailEmojiPackCreators else R.string.InuMsgDetailStickerPackCreator
                datesItems.add(DetailItem(LocaleController.getString(ownerTitleRes), ownerId.toString(), R.drawable.msg_contacts_name, itemId = ITEM_CREATOR, ownerId = ownerId))
            }
            datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailStickerPack), label ?: id, R.drawable.msg_sticker, inputStickerSet = set))
        }

        if (owner.date > 0) {
            val dateStr = if (owner.date == 0x7ffffffe) {
                LocaleController.getString(R.string.InuMsgDetailWhenOnline)
            } else {
                formatDate(owner.date)
            }
            datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailDate), dateStr, R.drawable.msg_calendar2))
        }

        val deleteTs = DeletedMessagesHelper.getDeletedDate(account, messageObject.dialogId, messageObject.id).toInt()
        if (deleteTs > 0) {
            datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailDeleteDate), formatDate(deleteTs), R.drawable.msg_delete))
        }

        val readDateField = readField(owner, "read_date") as? Int ?: 0
        if (readDateField > 0) {
            datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailReadDate), formatDate(readDateField), R.drawable.msg_seen))
        }

        val fwd = owner.fwd_from
        if (fwd != null && fwd.date > 0 && fwd.date != owner.date) {
            datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailForwardDate), formatDate(fwd.date), R.drawable.msg_recent))
        }

        val isEdited = messageObject.isEdited || EditHistoryHelper.hasEditHistory(account, messageObject.dialogId, messageObject.id)
        if (isEdited && owner.edit_date > 0) {
            datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailEdited), formatDate(owner.edit_date), R.drawable.msg_edit))
        }

        val autoDeleteAt = if (owner.destroyTime != 0) owner.destroyTime else if (owner.ttl_period != 0 && owner.date != 0) owner.date + owner.ttl_period else 0
        if (autoDeleteAt > 0 && autoDeleteAt != deleteTs) {
            datesItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailAutoDelete), formatDate(autoDeleteAt), R.drawable.msg_autodelete))
        }

        val localFile = preResolvedFile ?: resolveLocalFile(account, owner)
        val filePath = localFile?.absolutePath
        val streamSize = localFile?.length() ?: 0L
        val docSize = (doc?.size ?: messageObject.size).takeIf { it > 0 } ?: streamSize

        if (docSize > 0) {
            middleItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailFileSize), AndroidUtilities.formatFileSize(docSize), R.drawable.msg_sendfile))
        }

        val mime = (messageObject.mimeType?.takeIf { it.isNotBlank() } ?: doc?.mime_type).orEmpty().lowercase(Locale.US)
        val photo = media?.webpage?.photo ?: media?.photo
        val action = owner.action
        val audio = messageObject.isVoice || messageObject.isMusic
        val video = messageObject.isVideo || messageObject.isRoundVideo || messageObject.isGif
        val attachment = media?.document != null || media?.photo != null
        val tags = probe?.insights

        doc?.attributes?.filterIsInstance<TLRPC.TL_documentAttributeFilename>()?.firstOrNull()?.file_name
            ?.takeIf { it.isNotEmpty() }
            ?.let { middleItems.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailFileName), it, R.drawable.msg_log)) }

        when {
            audio -> {
                extractAudioMiddleItems(middleItems, messageObject, doc, filePath, streamSize, docSize, mime, probe)
            }
            video -> {
                extractVideoMiddleItems(middleItems, messageObject, doc, filePath, mime, probe)
            }
            messageObject.isSticker || hasSticker -> {
                extractStickerMiddleItems(middleItems, messageObject, doc, isCustomEmoji, associatedEmoji, isAdaptiveTextColor, filePath, mime)
            }
            messageObject.isPhoto || photo != null -> {
                extractPhotoMiddleItems(middleItems, photo, filePath, mime)
            }
            media is TLRPC.TL_messageMediaPoll -> {
                extractPollMiddleItems(middleItems, media)
            }
            action != null -> {
                extractServiceMiddleItems(account, middleItems, action)
            }
            else -> addMimeAndPath(middleItems, mime, filePath)
        }

        if (tags != null) {
            for ((label, value) in tags.rows) {
                middleItems.add(DetailItem(label, value.lineSequence().first(), R.drawable.msg_info, realValue = value))
            }
        }
        val metaHint = when {
            localFile == null && attachment && (audio || video || MediaInsights.supports(mime)) -> R.string.InuInsDownloadForMeta
            tags != null && tags.rows.isEmpty() && media?.photo != null && media.document == null -> R.string.InuInsCompressedNoMeta
            else -> 0
        }
        if (metaHint != 0) {
            middleItems.add(DetailItem(LocaleController.getString(R.string.InuInsFileMeta), LocaleController.getString(metaHint), R.drawable.msg_info))
        }

        val messageItems = MessageInsights.items(account, messageObject, media)
        val mediaDc = photo?.dc_id?.takeIf { it > 0 } ?: doc?.dc_id ?: 0
        val dcItems = dataCenters(account, messageObject.fromChatId, mediaDc)

        return listOf(headerItems, datesItems, middleItems, messageItems, dcItems).filter { it.isNotEmpty() }
    }

    private fun addMimeAndPath(items: MutableList<DetailItem>, mime: String, filePath: String?) {
        if (mime.isNotEmpty()) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailMimeType), mime, R.drawable.msg_media))
        }
        if (!filePath.isNullOrEmpty()) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailFilePath), filePath, R.drawable.msg_map, realValue = filePath, itemId = ITEM_FILE, mimeType = mime))
        }
    }

    private fun addResolution(items: MutableList<DetailItem>, width: Int, height: Int) {
        if (width > 0 && height > 0) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailResolution), "${width}x${height}", R.drawable.media_crop))
        }
    }

    private fun addDuration(items: MutableList<DetailItem>, duration: Int) {
        if (duration > 0) {
            formatDuration(duration)?.let { items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailDuration), it, R.drawable.msg2_animations)) }
        }
    }

    private fun addBitrate(items: MutableList<DetailItem>, bitrate: Long, titleRes: Int = R.string.InuMsgDetailBitrate, iconRes: Int = R.drawable.msg_noise_on) {
        if (bitrate > 0) {
            items.add(DetailItem(LocaleController.getString(titleRes), "${(bitrate / 1000.0).roundToInt()} Kbps", iconRes))
        }
    }

    private fun addAudioChannels(items: MutableList<DetailItem>, channels: Int) {
        if (channels <= 0) return
        val chStr = when (channels) {
            1 -> LocaleController.getString(R.string.InuMsgDetailMono)
            2 -> LocaleController.getString(R.string.InuMsgDetailStereo)
            else -> "$channels ch"
        }
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailChannels), chStr, R.drawable.msg_call_speaker))
    }

    private fun extractAudioMiddleItems(
        items: MutableList<DetailItem>,
        msgObj: MessageObject,
        doc: TLRPC.Document?,
        filePath: String?,
        streamSize: Long,
        totalSize: Long,
        mime: String,
        probe: FileProbe?,
    ) {
        val tags = probe?.insights
        val typeStr = LocaleController.getString(if (msgObj.isVoice) R.string.InuMsgDetailVoiceNote else R.string.InuMsgDetailMusicTrack)
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailAudioType), typeStr, R.drawable.msg_tone_on))
        addMimeAndPath(items, mime, filePath)

        var attrTitle: String? = null
        var attrPerformer: String? = null
        var waveformLen = 0

        if (doc != null) {
            for (attr in doc.attributes) {
                if (attr is TLRPC.TL_documentAttributeAudio) {
                    attrTitle = attr.title
                    attrPerformer = attr.performer
                    if (attr.waveform != null) waveformLen = attr.waveform.size
                    break
                }
            }
        }

        val sampleRate = probe?.audioSampleRate ?: 0
        val audioChannels = probe?.audioChannels ?: 0
        val bitDepth = probe?.audioBitDepth ?: 0
        var audioBitrate = probe?.audioBitrate ?: 0L

        fun trackField(label: Int, fileLabel: Int, icon: Int, attribute: String?, tag: String?) {
            val value = attribute?.trim()?.takeIf { it.isNotEmpty() } ?: tag ?: return
            items.add(DetailItem(LocaleController.getString(label), value, icon))
            if (tag != null && tag != value) items.add(DetailItem(LocaleController.getString(fileLabel), tag, icon))
        }
        trackField(R.string.InuMsgDetailArtists, R.string.InuMsgDetailFileArtist, R.drawable.msg_contacts, attrPerformer, tags?.artist)
        trackField(R.string.InuMsgDetailTrackTitle, R.string.InuMsgDetailFileTitle, R.drawable.msg_contacts_name, attrTitle, tags?.title)

        val duration = msgObj.duration.toInt()
        addDuration(items, duration)

        if (audioBitrate <= 0L && totalSize > 0 && duration > 0) {
            audioBitrate = totalSize * 8 / duration
        }
        addBitrate(items, audioBitrate)

        if (sampleRate > 0) {
            val srStr = if (sampleRate % 1000 == 0) "${sampleRate / 1000} kHz" else String.format(Locale.US, "%.1f kHz", sampleRate / 1000.0)
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailSampleRate), srStr, R.drawable.msg_photo_curve))
        }

        if (bitDepth > 0) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailBitDepth), "$bitDepth bit", R.drawable.msg_customize))
        }

        val isLossless = LOSSLESS_MIMES.any { mime.contains(it) }
        val compStr = LocaleController.getString(if (isLossless) R.string.InuMsgDetailLossless else R.string.InuMsgDetailLossy)
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailCompression), compStr, R.drawable.msg_archive))

        if (streamSize > 0 && totalSize > 0 && streamSize != totalSize) {
            val percent = ((streamSize.toDouble() / totalSize.toDouble()) * 100.0).toInt().coerceIn(0, 100)
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailStreamSize), "${AndroidUtilities.formatFileSize(streamSize)} ($percent%)", R.drawable.msg_filehq))
        }

        addAudioChannels(items, audioChannels)

        if (waveformLen > 0) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailWaveformLength), waveformLen.toString(), R.drawable.filled_chatlist_poll))
        }
    }

    private fun extractVideoMiddleItems(
        items: MutableList<DetailItem>,
        msgObj: MessageObject,
        doc: TLRPC.Document?,
        filePath: String?,
        mime: String,
        probe: FileProbe?,
    ) {
        val tags = probe?.insights
        val vtype = LocaleController.getString(
            when {
                msgObj.isRoundVideo -> R.string.InuMsgDetailVideoRound
                msgObj.isGif -> R.string.InuMsgDetailVideoGif
                else -> R.string.InuMsgDetailVideoStandard
            }
        )
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailVideoType), vtype, R.drawable.msg_video))
        addMimeAndPath(items, mime, filePath)

        var width = 0
        var height = 0
        var videoCodec: String? = null
        var supportsStreaming = false

        if (doc != null) {
            for (attr in doc.attributes) {
                if (attr is TLRPC.TL_documentAttributeVideo) {
                    width = attr.w
                    height = attr.h
                    videoCodec = attr.video_codec
                    supportsStreaming = attr.supports_streaming
                    break
                }
            }
        }

        val frameRate = probe?.videoFrameRate ?: 0f
        var videoBitrate = probe?.videoBitrate ?: 0L
        val audioBitrate = probe?.audioBitrate ?: 0L
        val audioChannels = probe?.audioChannels ?: 0
        if (videoCodec.isNullOrEmpty()) videoCodec = probe?.videoCodec

        addResolution(items, width, height)

        val duration = msgObj.duration.toInt()
        addDuration(items, duration)

        val totalSize = if (doc != null) doc.size else msgObj.size
        if (videoBitrate <= 0L && totalSize > 0 && duration > 0) {
            val totalBr = totalSize * 8 / duration
            videoBitrate = if (audioBitrate in 1 until totalBr) totalBr - audioBitrate else totalBr
        }

        addBitrate(items, videoBitrate)
        addBitrate(items, audioBitrate, R.string.InuMsgDetailAudioBitrate, R.drawable.msg_tone_on)
        fun fps(value: Float) = value.takeIf { it.isFinite() && it > 0 }?.roundToInt()
        val playback = fps(tags?.frameRate ?: 0f) ?: fps(frameRate)
        val capture = fps(tags?.captureRate ?: 0f)
        if (playback != null) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailFps), "$playback FPS", R.drawable.msg_stats))
        }
        if (capture != null && capture != playback) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailCaptureFps), "$capture FPS", R.drawable.msg_stats))
        }
        if (!videoCodec.isNullOrEmpty()) {
            val codec = videoCodec!!
            val displayCodec = when {
                codec.contains("avc", true) || codec.contains("h264", true) -> "H.264 (AVC)"
                codec.contains("hevc", true) || codec.contains("h265", true) -> "H.265 (HEVC)"
                codec.contains("vp9", true) -> "VP9"
                codec.contains("av01", true) || codec.contains("av1", true) -> "AV1"
                else -> codec
            }
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailVideoCodec), displayCodec, R.drawable.msg_video))
        }
        addAudioChannels(items, audioChannels)
        if (supportsStreaming) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailSupportsStreaming), LocaleController.getString(R.string.InuYes), R.drawable.msg_media))
        }
    }

    private fun extractStickerMiddleItems(
        items: MutableList<DetailItem>,
        msgObj: MessageObject,
        doc: TLRPC.Document?,
        isCustomEmoji: Boolean,
        associatedEmoji: String?,
        isAdaptiveTextColor: Boolean,
        filePath: String?,
        mime: String
    ) {
        val stkType = LocaleController.getString(
            when {
                isCustomEmoji -> R.string.InuMsgDetailCustomEmoji
                mime.contains("webm") || msgObj.isVideoSticker -> R.string.InuMsgDetailStickerVideo
                mime.contains("tgsticker") || mime.contains("tgs") || msgObj.isAnimatedSticker -> R.string.InuMsgDetailStickerAnimated
                else -> R.string.InuMsgDetailStickerStatic
            }
        )
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailStickerType), stkType, R.drawable.msg_sticker))

        var width = 0
        var height = 0
        var videoCodec: String? = null

        if (doc != null) {
            for (attr in doc.attributes) {
                when (attr) {
                    is TLRPC.TL_documentAttributeImageSize -> { width = attr.w; height = attr.h }
                    is TLRPC.TL_documentAttributeVideo -> { width = attr.w; height = attr.h; videoCodec = attr.video_codec }
                    else -> {}
                }
            }
        }

        addMimeAndPath(items, mime, filePath)

        if (!associatedEmoji.isNullOrEmpty()) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailAssociatedEmoji), associatedEmoji, R.drawable.msg_emoji_smiles))
        }

        if (isAdaptiveTextColor) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailAdaptiveTextColor), LocaleController.getString(R.string.InuYes), R.drawable.msg_palette))
        }

        addResolution(items, width, height)

        val duration = msgObj.duration.toInt()
        addDuration(items, duration)

        val totalSize = if (doc != null) doc.size else msgObj.size
        if (totalSize > 0 && duration > 0) {
            addBitrate(items, totalSize * 8 / duration)
        }

        if (!videoCodec.isNullOrEmpty()) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailVideoCodec), videoCodec, R.drawable.msg_video))
        }
    }

    private fun extractPhotoMiddleItems(
        items: MutableList<DetailItem>,
        photo: TLRPC.Photo?,
        filePath: String?,
        mime: String
    ) {
        addMimeAndPath(items, mime, filePath)
        val sz = photo?.let { FileLoader.getClosestPhotoSizeWithSize(it.sizes, Int.MAX_VALUE) }
        if (sz != null) addResolution(items, sz.w, sz.h)
    }

    private fun extractPollMiddleItems(items: MutableList<DetailItem>, media: TLRPC.TL_messageMediaPoll) {
        val poll = media.poll ?: return
        val question = poll.question?.text ?: ""
        if (question.isNotEmpty()) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPoll), question, R.drawable.msg_emoji_question))
        }

        val desc = media.results?.solution ?: ""
        if (desc.isNotEmpty()) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollDescription), desc, R.drawable.msg_log))
        }

        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollVoterNames), boolStr(poll.public_voters), R.drawable.msg_view_file))
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollMultipleChoice), boolStr(poll.multiple_choice), R.drawable.msg_select))
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollAddOptions), boolStr(poll.open_answers), R.drawable.msg_addbot))
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollAllowRevoting), boolStr(!poll.revoting_disabled), R.drawable.msg_replace))
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollShuffle), boolStr(poll.shuffle_answers), R.drawable.msg_forward_replace))
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollQuiz), boolStr(poll.quiz), R.drawable.floating_check))

        if (poll.close_period > 0) {
            val dur = formatDuration(poll.close_period) ?: "${poll.close_period}s"
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollDuration), dur, R.drawable.msg_stories_timer))
        }

        if (poll.close_date > 0) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollAutoCloseDate), formatDate(poll.close_date), R.drawable.msg_autodelete))
        }

        if (poll.hide_results_until_close) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollHideResults), LocaleController.getString(R.string.InuYes), R.drawable.msg_stories_stealth))
        }

        val statusStr = if (poll.closed) LocaleController.getString(R.string.InuMsgDetailPollClosed) else LocaleController.getString(R.string.InuMsgDetailPollOpen)
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollStatus), statusStr, R.drawable.filled_chatlist_poll))

        val results = media.results
        if (results != null && results.total_voters > 0) {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailPollTotalVoters), results.total_voters.toString(), R.drawable.msg_stats))
        }
    }

    private fun extractServiceMiddleItems(account: Int, items: MutableList<DetailItem>, action: TLGen_MessageAction) {
        items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailServiceAction), action.javaClass.simpleName, R.drawable.msg_settings))
        readField(action, "title")?.toString()?.takeIf { it.isNotEmpty() }?.let {
            items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailServiceTitle), it, R.drawable.msg_edit))
        }
        val users = readField(action, "users") ?: readField(action, "user_id")
        if (users != null) {
            val mc = MessagesController.getInstance(account)
            val userStr = when (users) {
                is List<*> -> users.filterNotNull().joinToString(", ") { formatUserRef(mc, it) }
                else -> formatUserRef(mc, users)
            }
            if (userStr.isNotEmpty()) {
                items.add(DetailItem(LocaleController.getString(R.string.InuMsgDetailTargetUsers), userStr, R.drawable.msg_groups))
            }
        }
    }

    private fun formatUserRef(mc: MessagesController, userObj: Any): String {
        val id = when (userObj) {
            is Long -> userObj
            is Int -> userObj.toLong()
            else -> userObj.toString().toLongOrNull() ?: return userObj.toString()
        }
        val user = mc.getUser(id) ?: return id.toString()
        return ContactsController.formatName(user.first_name, user.last_name) + (user.username?.let { " (@$it)" } ?: "")
    }

    private val LOSSLESS_MIMES = arrayOf("flac", "wav", "alac", "ape", "pcm", "aiff")

    private fun dataCenters(account: Int, senderId: Long, mediaDc: Int): List<DetailItem> {
        val avatarDc = if (senderId > 0) MessagesController.getInstance(account).getUser(senderId)?.photo?.dc_id ?: 0 else 0
        return buildList {
            if (mediaDc > 0) {
                val title = if (mediaDc == avatarDc) "DC" else LocaleController.getString(R.string.InuMsgDetailMediaDc)
                add(DetailItem(title, getDcLocation(mediaDc), R.drawable.msg_satellite))
            }
            if (avatarDc > 0 && avatarDc != mediaDc) {
                add(DetailItem(LocaleController.getString(R.string.InuMsgDetailAvatarDc), getDcLocation(avatarDc), R.drawable.msg_satellite))
            }
        }
    }

    private fun getDcLocation(dcId: Int): String {
        return when (dcId) {
            1 -> "DC1, Miami (US)"
            2 -> "DC2, Amsterdam (NL)"
            3 -> "DC3, Miami (US)"
            4 -> "DC4, Amsterdam (NL)"
            5 -> "DC5, Singapore (SG)"
            else -> "DC$dcId"
        }
    }

    private fun formatDate(timestamp: Int): String {
        val date = Date(timestamp.toLong() * 1000L)
        val locale = LocaleController.getInstance()
        return LocaleController.formatString(
            R.string.formatDateAtTime,
            ChatCalendar.format(timestamp.toLong()) ?: locale.formatterYear.format(date),
            locale.formatterDay.format(date)
        )
    }

    private fun formatDuration(seconds: Int): String? {
        if (seconds <= 0) return null
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainder = seconds % 60
        return when {
            hours > 0 -> "%d:%02d:%02d".format(Locale.US, hours, minutes, remainder)
            minutes > 0 -> "%d:%02d".format(Locale.US, minutes, remainder)
            else -> "0:%02d".format(Locale.US, remainder)
        }
    }

    private fun boolStr(value: Boolean): String =
        LocaleController.getString(if (value) R.string.InuYes else R.string.InuNo)

    private fun extractStickerSetOwnerId(setId: Long): Long {
        var ownerId = setId ushr 32
        val extByte = (setId shr 24) and 0xff
        val sepByte = (setId shr 16) and 0xff
        if (sepByte == 0x3fL) ownerId = ownerId or 0x80000000L
        if (extByte != 0L) ownerId += 0x100000000L
        return ownerId
    }

    private fun readField(value: Any?, name: String): Any? = try {
        value?.javaClass?.getField(name)?.get(value)
    } catch (_: Exception) {
        null
    }
}

private inline fun <T> withExtractor(filePath: String, block: (MediaExtractor) -> T): T {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(filePath)
        return block(extractor)
    } finally {
        extractor.release()
    }
}
