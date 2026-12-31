package desu.inugram.helpers.search

import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLRPC

internal object SearchMessageMatcher {
    fun matches(obj: MessageObject, types: Set<SearchFilterHelper.FilterItem>, advanced: AdvancedSearchQuery?): Boolean {
        val message = obj.messageOwner
        val type = when {
            obj.isSticker || obj.isAnimatedSticker -> SearchFilterHelper.FilterItem.STICKERS
            obj.isGif -> SearchFilterHelper.FilterItem.GIFS
            obj.isRoundVideo -> SearchFilterHelper.FilterItem.ROUND
            obj.isVoice -> SearchFilterHelper.FilterItem.VOICE
            obj.isMusic -> SearchFilterHelper.FilterItem.MUSIC
            obj.isVideo -> SearchFilterHelper.FilterItem.VIDEOS
            obj.isPhoto -> SearchFilterHelper.FilterItem.PHOTOS
            obj.isPoll -> SearchFilterHelper.FilterItem.POLL
            obj.isDocument -> SearchFilterHelper.FilterItem.FILES
            else -> null
        }
        if (types.isNotEmpty()) {
            val wantForwarded = SearchFilterHelper.FilterItem.FORWARDED in types
            val wantLinks = SearchFilterHelper.FilterItem.LINKS in types
            val wantStickers = SearchFilterHelper.FilterItem.STICKERS in types
            val passesType = when {
                wantForwarded && message.fwd_from != null -> true
                wantLinks && hasLink(message) -> true
                wantStickers && type == SearchFilterHelper.FilterItem.STICKERS -> true
                type != null && type in types -> true
                else -> false
            }
            if (!passesType) return false
        }
        if (advanced != null) {
            val fileName = documentFileName(message)
            if (!advanced.matchesExtension(fileName)) return false
            if (!advanced.matchesText(advanced.haystackFor(message, fileName))) return false
        }
        return true
    }

    private fun documentFileName(message: TLRPC.Message): String? {
        val media = MessageObject.getMedia(message)
        val document = (media as? TLRPC.TL_messageMediaDocument)?.document ?: return null
        for (attribute in document.attributes) {
            if (attribute is TLRPC.TL_documentAttributeFilename) return attribute.file_name
        }
        return null
    }

    private fun hasLink(message: TLRPC.Message): Boolean {
        if (MessageObject.getMedia(message) is TLRPC.TL_messageMediaWebPage) return true
        val entities = message.entities ?: return false
        return entities.any {
            it is TLRPC.TL_messageEntityUrl || it is TLRPC.TL_messageEntityTextUrl
        }
    }
}
