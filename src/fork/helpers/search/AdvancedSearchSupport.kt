package desu.inugram.helpers.search

import desu.inugram.InuConfig
import desu.inugram.helpers.search.AdvancedSearchQuery.Kind
import org.telegram.messenger.ChatObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC

object AdvancedSearchSupport {
    @JvmStatic
    fun enabled(): Boolean = InuConfig.SEARCH_ADVANCED.value

    @JvmStatic
    fun options(): AdvancedSearchQuery.Options = AdvancedSearchQuery.Options(
        InuConfig.SEARCH_REGEX.value,
        InuConfig.SEARCH_EXACT_PHRASE.value,
        InuConfig.SEARCH_CASE_SENSITIVE.value,
        InuConfig.SEARCH_LINKS_AND_FILES.value,
    )

    @JvmStatic
    fun optionsKey(): Int =
        (if (InuConfig.SEARCH_REGEX.value) 1 else 0) or
            (if (InuConfig.SEARCH_EXACT_PHRASE.value) 2 else 0) or
            (if (InuConfig.SEARCH_CASE_SENSITIVE.value) 4 else 0) or
            (if (InuConfig.SEARCH_LINKS_AND_FILES.value) 8 else 0)

    @JvmStatic
    fun parse(query: String?): AdvancedSearchQuery? {
        if (query.isNullOrBlank() || !enabled()) return null
        val parsed = AdvancedSearchQuery.parse(query, options())
        return if (parsed.active) parsed else null
    }

    @JvmStatic
    fun serverFilter(kinds: Set<Kind>): TLRPC.MessagesFilter? = when (kinds) {
        setOf(Kind.PHOTO) -> TLRPC.TL_inputMessagesFilterPhotos()
        setOf(Kind.VIDEO) -> TLRPC.TL_inputMessagesFilterVideo()
        setOf(Kind.VOICE) -> TLRPC.TL_inputMessagesFilterVoice()
        setOf(Kind.FILE) -> TLRPC.TL_inputMessagesFilterDocument()
        setOf(Kind.LINK) -> TLRPC.TL_inputMessagesFilterUrl()
        setOf(Kind.GIF) -> TLRPC.TL_inputMessagesFilterGif()
        setOf(Kind.MUSIC) -> TLRPC.TL_inputMessagesFilterMusic()
        setOf(Kind.ROUND) -> TLRPC.TL_inputMessagesFilterRoundVideo()
        setOf(Kind.POLL) -> TLRPC.TL_inputMessagesFilterPoll()
        setOf(Kind.PHOTO, Kind.VIDEO) -> TLRPC.TL_inputMessagesFilterPhotoVideo()
        setOf(Kind.VOICE, Kind.ROUND) -> TLRPC.TL_inputMessagesFilterRoundVoice()
        else -> null
    }

    @JvmStatic
    fun candidate(account: Int, message: TLRPC.Message, obj: MessageObject): AdvancedSearchQuery.Candidate {
        val text = message.message ?: ""
        val urls = ArrayList<String>()
        val entities = message.entities
        if (entities != null) {
            for (entity in entities) {
                if (entity is TLRPC.TL_messageEntityTextUrl) {
                    val url = entity.url
                    if (!url.isNullOrEmpty()) urls.add(url)
                } else if (entity is TLRPC.TL_messageEntityUrl) {
                    if (entity.offset >= 0 && entity.length > 0 && entity.offset + entity.length <= text.length) {
                        urls.add(text.substring(entity.offset, entity.offset + entity.length))
                    }
                }
            }
        }
        val media = MessageObject.getMedia(message)
        if (media is TLRPC.TL_messageMediaWebPage) {
            media.webpage?.url?.takeIf { it.isNotEmpty() }?.let { urls.add(it) }
        }
        val fileNames = ArrayList<String>(1)
        obj.document?.let { document ->
            FileLoader.getDocumentFileName(document)?.takeIf { it.isNotEmpty() }?.let { fileNames.add(it) }
        }

        val kinds = HashSet<Kind>()
        if (obj.isGif) kinds.add(Kind.GIF)
        if (obj.isRoundVideo) kinds.add(Kind.ROUND)
        if (obj.isVoice) kinds.add(Kind.VOICE)
        if (obj.isMusic) kinds.add(Kind.MUSIC)
        if (obj.isVideo && !obj.isRoundVideo && !obj.isGif) kinds.add(Kind.VIDEO)
        if (obj.isPhoto) kinds.add(Kind.PHOTO)
        if (obj.isPoll) kinds.add(Kind.POLL)
        if (obj.isSticker || obj.isAnimatedSticker) kinds.add(Kind.STICKER)
        if (kinds.isEmpty() && obj.isDocument) kinds.add(Kind.FILE)
        if (urls.isNotEmpty()) kinds.add(Kind.LINK)
        if (message.fwd_from != null) kinds.add(Kind.FORWARDED)

        val fromId = MessageObject.getFromChatId(message)
        var username: String? = null
        var name: String? = null
        val controller = MessagesController.getInstance(account)
        if (fromId > 0) {
            controller.getUser(fromId)?.let { user ->
                username = UserObject.getPublicUsername(user)
                name = UserObject.getUserName(user)
            }
        } else if (fromId < 0) {
            controller.getChat(-fromId)?.let { chat ->
                username = ChatObject.getPublicUsername(chat)
                name = chat.title
            }
        }
        return AdvancedSearchQuery.Candidate(text, urls, fileNames, kinds, message.date, fromId, username, name)
    }

    @JvmStatic
    fun resolveSender(account: Int, from: String): TLObject? {
        val controller = MessagesController.getInstance(account)
        val id = from.toLongOrNull()
        if (id != null) {
            if (id < 0) return controller.getChat(-id)
            return controller.getUser(id) ?: controller.getChat(id)
        }
        return controller.getUserOrChat(from)
    }
}
