package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import org.telegram.messenger.R

object AttachHideHelper {
    val items = listOf(
        "preview" to R.string.InuAttachHidePreview,
        "record" to R.string.InuAttachHideRecord,
        "gallery" to R.string.ChatGallery,
        "camera" to R.string.InuAttachCamera,
        "document" to R.string.ChatDocument,
        "money" to R.string.WalletAttachMoney,
        "music" to R.string.AttachMusic,
        "poll" to R.string.Poll,
        "contact" to R.string.AttachContact,
        "quick_replies" to R.string.AttachQuickReplies,
        "todo" to R.string.Todo,
        "sticker" to R.string.ChatSticker,
        "links" to R.string.ChatLink,
        "emoji" to R.string.ChatEmoji,
        "rich" to R.string.AttachArticle,
        "location" to R.string.ChatLocation,
    )

    fun setHidden(key: String, hidden: Boolean) {
        val keys = InuConfig.ATTACH_HIDDEN.value
        InuConfig.ATTACH_HIDDEN.value = if (hidden) keys + key else keys - key
    }

    @JvmStatic
    fun isHidden(key: String): Boolean = key in InuConfig.ATTACH_HIDDEN.value
}
