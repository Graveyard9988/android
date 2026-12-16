package desu.inugram.helpers.plugins.telegram

import desu.inugram.core.plugins.PluginRefusal
import desu.inugram.core.plugins.PluginWire
import desu.inugram.core.plugins.PluginWire.refuse
import desu.inugram.helpers.plugins.EngineDispatch
import desu.inugram.helpers.plugins.telegram.PluginWrites.Call
import desu.inugram.helpers.plugins.tl.TlJson
import desu.inugram.helpers.plugins.tl.TlReflect
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SendMessagesHelper.SendMessageParams
import org.telegram.messenger.SendMessagesHelper.SendingMediaInfo
import org.telegram.messenger.Utilities
import org.telegram.messenger.VideoEditedInfo
import org.telegram.tgnet.TLRPC

internal object PluginComposeMedia {
    private const val CREATED_TTL_MILLIS = 10 * 60_000L
    const val LOCAL_MEDIA = "localMedia"
    private val EMPTY_BYTES = ByteArray(0)

    private class Picked(val file: File, val name: String, val mime: String)

    private val created = ConcurrentHashMap<Long, PluginCompose.Media>()
    private val picked = ConcurrentHashMap<Long, Picked>()

    private val sendingMediaFields by lazy {
        SendingMediaInfo::class.java.fields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
    }

    fun trackPicked(items: List<JSONObject>, files: List<File?>) {
        items.forEachIndexed { at, json ->
            val file = files.getOrNull(at) ?: return@forEachIndexed
            val id = json.optString("id").toLongOrNull() ?: return@forEachIndexed
            picked[id] = Picked(file, json.getString("name"), json.getString("mimeType"))
        }
    }

    fun releasePicked(send: PluginCompose.Send) {
        for (json in send.items) json.optString("id").toLongOrNull()?.let(picked::remove)
    }

    fun readRefusal(e: PluginRefusal): String =
        (PluginWire.decode(e.wire) as? PluginWire.Value.PluginErr)?.message ?: e.wire

    fun readEntities(list: JSONArray?): ArrayList<TLRPC.MessageEntity> {
        val count = list?.length() ?: 0
        if (count == 0) return ArrayList(0)
        val entities = ArrayList<TLRPC.MessageEntity>(count)
        for (at in 0 until count) {
            val entity = try {
                TlJson.fromJson(list!!.getJSONObject(at))
            } catch (e: Exception) {
                refuse("invalid-argument", "entities[$at]: ${e.message}")
            }
            entities.add(entity as? TLRPC.MessageEntity ?: refuse("invalid-argument", "entities[$at]: expected a MessageEntity"))
        }
        return entities
    }

    fun encodeEntities(entities: List<TLRPC.MessageEntity>?): JSONArray {
        val out = JSONArray()
        if (entities != null) {
            for (entity in entities) out.put(TlJson.toJson(entity, PluginCompose.POLICY))
        }
        return out
    }

    fun createMessage(
        account: Int,
        dialogId: Long,
        text: String,
        entities: List<TLRPC.MessageEntity>?,
        replyTo: TLRPC.InputReplyTo?,
        notify: Boolean,
        scheduleDate: Int,
    ): JSONObject {
        val controller = MessagesController.getInstance(account)
        val reply = replyTo as? TLRPC.TL_inputReplyToMessage
        val quoted = !reply?.quote_text.isNullOrEmpty()
        val replied = reply?.takeIf { it.reply_to_msg_id != it.top_msg_id || quoted }?.let {
            val peer = it.reply_to_peer_id?.let { peer -> PeerSpecs.toMarkedPeerId(controller, PluginRpc.getDialogId(account, peer)) }
            val quote = if (quoted) JSONObject().put("text", it.quote_text).put("entities", encodeEntities(it.quote_entities)).put("offset", it.quote_offset) else null
            JSONObject()
                .put("messageId", it.reply_to_msg_id)
                .put("peer", peer ?: JSONObject.NULL)
                .put("quote", quote ?: JSONObject.NULL)
        }
        return JSONObject()
            .put("peer", PeerSpecs.toMarkedPeerId(controller, dialogId))
            .put("text", JSONObject().put("text", text).put("entities", encodeEntities(entities)))
            .put("reply", replied ?: JSONObject.NULL)
            .put("forward", JSONObject.NULL)
            .put("topicId", reply?.top_msg_id?.takeIf { it != 0 } ?: JSONObject.NULL)
            .put("scheduleDate", scheduleDate.takeIf { it != 0 } ?: JSONObject.NULL)
            .put("silent", !notify)
    }

    fun createForward(account: Int, messages: List<MessageObject>, forwardFromMyName: Boolean, hideCaption: Boolean): JSONObject {
        val source = messages.first().dialogId
        val ids = JSONArray()
        for (message in messages) {
            if (message.dialogId == source) ids.put(message.id)
        }
        return JSONObject()
            .put("peer", PeerSpecs.toMarkedPeerId(MessagesController.getInstance(account), source))
            .put("messageIds", ids)
            .put("mode", if (hideCaption) "hide-caption" else if (forwardFromMyName) "hide-sender" else "normal")
    }

    fun readParamsMedia(params: SendMessageParams): List<JSONObject>? {
        if (params.game != null || params.poll != null || params.pollSendParams != null || params.todo != null || params.invoice != null ||
            params.mediaWebPage != null || params.richMessage != null || params.sendingStory != null || params.replyToStoryItem != null
        ) {
            return null
        }
        val photo = params.photo
        val document = params.document
        val location = params.location
        val user = params.user
        val media: TLRPC.InputMedia = when {
            photo != null && (params.path != null || photo.id == 0L) ->
                return listOf(createLocal(generateId(), "photo", params.path?.let { File(it).name }.orEmpty(), "image/jpeg", params.hasMediaSpoilers))
            document != null && (params.path != null || document.id == 0L) -> return listOf(
                createLocal(
                    generateId(), PluginSends.readDocumentKind(document), FileLoader.getDocumentFileName(document).orEmpty(), document.mime_type.orEmpty(),
                    params.hasMediaSpoilers, hasEdits(params.videoEditedInfo),
                ),
            )
            photo != null -> TLRPC.TL_inputMediaPhoto().apply {
                id = TLRPC.TL_inputPhoto().apply {
                    id = photo.id
                    access_hash = photo.access_hash
                    file_reference = photo.file_reference ?: EMPTY_BYTES
                }
                spoiler = params.hasMediaSpoilers
            }
            document != null -> TLRPC.TL_inputMediaDocument().apply {
                id = TLRPC.TL_inputDocument().apply {
                    id = document.id
                    access_hash = document.access_hash
                    file_reference = document.file_reference ?: EMPTY_BYTES
                }
                spoiler = params.hasMediaSpoilers
            }
            location is TLRPC.TL_messageMediaVenue -> TLRPC.TL_inputMediaVenue().apply {
                geo_point = createGeoPoint(location.geo)
                title = location.title
                address = location.address
                provider = location.provider
                venue_id = location.venue_id
                venue_type = location.venue_type.orEmpty()
            }
            location is TLRPC.TL_messageMediaGeoLive -> TLRPC.TL_inputMediaGeoLive().apply {
                geo_point = createGeoPoint(location.geo)
                period = location.period
            }
            location != null -> TLRPC.TL_inputMediaGeoPoint().apply { geo_point = createGeoPoint(location.geo) }
            user != null -> TLRPC.TL_inputMediaContact().apply {
                phone_number = user.phone.orEmpty()
                first_name = user.first_name.orEmpty()
                last_name = user.last_name.orEmpty()
                vcard = ""
            }
            else -> return emptyList()
        }
        TlReflect.syncFlagsDeep(media)
        return listOf(TlJson.toJson(media, PluginCompose.POLICY))
    }

    private fun createGeoPoint(geo: TLRPC.GeoPoint?): TLRPC.InputGeoPoint = TLRPC.TL_inputGeoPoint().apply {
        lat = geo?.lat ?: 0.0
        _long = geo?._long ?: 0.0
    }

    fun isSameMedia(edited: JSONObject, original: JSONObject): Boolean {
        if (original.optString("_") != LOCAL_MEDIA) return isSameJson(edited, original)
        return edited.optString("_") == LOCAL_MEDIA && edited.optString("id") == original.optString("id")
    }

    fun isSameJson(a: Any?, b: Any?): Boolean {
        return when {
            a is JSONObject && b is JSONObject -> {
                if (a.length() != b.length()) return false
                val keys = a.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (!b.has(key) || !isSameJson(a.get(key), b.get(key))) return false
                }
                true
            }
            a is JSONArray && b is JSONArray -> {
                val len = a.length()
                if (len != b.length()) return false
                for (i in 0 until len) {
                    if (!isSameJson(a.get(i), b.get(i))) return false
                }
                true
            }
            a is Number && b is Number -> a.toDouble() == b.toDouble()
            else -> (a ?: JSONObject.NULL) == (b ?: JSONObject.NULL)
        }
    }

    fun createLocal(id: Long, kind: String, name: String, mime: String, spoiler: Boolean, edited: Boolean = false): JSONObject = JSONObject()
        .put("_", LOCAL_MEDIA)
        .put("id", id.toString())
        .put("kind", kind)
        .put("name", name)
        .put("mimeType", mime)
        .put("spoiler", spoiler)
        .put("edited", edited)

    fun hasEdits(info: VideoEditedInfo?): Boolean = info != null && (
        info.muted || info.paintPath != null || info.blurPath != null || info.mediaEntities != null || info.filterState != null ||
            info.cropState != null || info.mixedSoundInfos.isNotEmpty() || info.startTime > 0 ||
            info.endTime != -1L && info.endTime != info.originalDuration
        )

    fun claimUpload(send: PluginCompose.Send, media: PluginCompose.Media, claimed: MutableSet<Long>): PluginCompose.Media {
        val pickedId = media.pickedId ?: return media
        val own = send.items.any { it.optString("id").toLongOrNull() == pickedId }
        if (own && claimed.add(pickedId)) return media
        val upload = PluginMedia.copyForUpload(media.path, media.name.substringAfterLast('.', ""))
        return PluginCompose.Media(upload, media.name, media.mime, media.asDocument, media.described)
    }

    fun takeLocal(json: JSONObject): PluginCompose.Media =
        json.optString("id").toLongOrNull()?.let(created::remove)
            ?: refuse("not-found", "media: this LocalMedia was already sent, or has expired")

    fun createLocalMedia(call: Call): String? {
        val wire = call.values.firstOrNull() ?: refuse("invalid-argument", "createLocalMedia: no file")
        val source = PluginMedia.stagedFile(call, wire)
        val name = PluginMedia.getFileName(source, call.json.optString("fileName"))
        val pickedId = picked.entries.firstOrNull { it.value.file == source.path }?.key
        val upload = PluginMedia.takeForUpload(call, source.path, name, picked = true, ownedBySend = pickedId != null)
        val mime = source.mime.ifEmpty { PluginMedia.guessMimeFromName(name) }
        val asDocument = call.flag("asDocument")
        val media = PluginCompose.Media(
            upload, name, mime, asDocument,
            PluginMedia.describeLocalDocument(upload.file, mime, asDocument),
            pickedId.takeIf { !upload.owned && PluginMedia.isInCacheDir(upload.file) },
        )
        val id = generateId()
        created[id] = media
        EngineDispatch.scheduler.postRunnable({ created.remove(id)?.upload?.discard() }, CREATED_TTL_MILLIS)
        val described = PluginMedia.putLocalMetadata(
            JSONObject().put("id", id.toString()).put("kind", getKind(media)).put("name", media.name).put("mimeType", media.mime),
            upload.file,
            media.mime,
        )
        call.answer { PluginWire.encodeJson(described.toString()) }
        return null
    }

    fun readLocalMedia(call: Call): String? {
        val id = call.json.optString("id").toLongOrNull()
        val source = id?.let(created::get)?.let { Picked(it.path, it.name, it.mime) }
            ?: id?.let(picked::get)
            ?: refuse("not-found", "LocalMedia.blob: this media has no file on this device, or was already sent")
        val file = source.file
        if (!file.isFile || !file.canRead()) refuse("not-found", "LocalMedia.blob: the file behind this media is gone")
        val described = JSONObject()
            .put("path", file.absolutePath)
            .put("size", file.length())
            .put("mime", source.mime)
            .put("name", source.name.ifEmpty { file.name })
            .put("mtime", file.lastModified())
        call.answer { PluginWire.encodeJson(described.toString()) }
        return null
    }

    fun generateId(): Long {
        while (true) {
            val id = Utilities.random.nextLong()
            if (id != 0L && !created.containsKey(id)) return id
        }
    }

    private fun getKind(media: PluginCompose.Media): String = when {
        media.asDocument -> "document"
        media.mime == "image/gif" -> "gif"
        media.mime.startsWith("image/") -> "photo"
        media.mime.startsWith("video/") -> if (media.described.attributes.any { it is TLRPC.TL_documentAttributeAnimated }) "gif" else "video"
        media.mime.startsWith("audio/") -> "music"
        else -> "document"
    }

    fun createInfo(media: PluginCompose.Media): SendingMediaInfo = SendingMediaInfo().apply {
        path = media.path.absolutePath
        isVideo = media.mime.startsWith("video/") && !media.asDocument
    }

    fun copyInfo(info: SendingMediaInfo): SendingMediaInfo {
        val copy = SendingMediaInfo()
        for (field in sendingMediaFields) field.set(copy, field.get(info))
        return copy
    }

    fun getInfoName(info: SendingMediaInfo): String =
        info.path?.let { File(it).name }
            ?: info.uri?.lastPathSegment
            ?: info.searchImage?.imageUrl?.substringAfterLast('/')
            ?: info.inlineResult?.title
            ?: ""

    fun getInfoKind(info: SendingMediaInfo, forceDocument: Boolean): String = when {
        forceDocument -> "document"
        info.isVideo -> "video"
        info.searchImage?.type == 1 || info.inlineResult?.type == "gif" -> "gif"
        else -> "photo"
    }

    fun getMime(kind: String, name: String): String = when (kind) {
        "photo" -> "image/jpeg"
        "video" -> "video/mp4"
        else -> PluginMedia.guessMimeFromName(name)
    }
}
