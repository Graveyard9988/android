package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import org.telegram.messenger.R

object AttachHideHelper {
    data class Item(val key: String, val titleRes: Int, val iconRes: Int)

    val items = listOf(
        Item("preview", R.string.InuAttachHidePreview, R.drawable.msg_camera),
        Item("record", R.string.InuAttachHideRecord, R.drawable.msg_video),
        Item("gallery", R.string.ChatGallery, R.drawable.msg_gallery),
        Item("camera", R.string.InuAttachCamera, R.drawable.entiny_camera),
        Item("document", R.string.ChatDocument, R.drawable.entiny_file),
        Item("money", R.string.WalletAttachMoney, R.drawable.entiny_wallet),
        Item("music", R.string.AttachMusic, R.drawable.entiny_music),
        Item("poll", R.string.Poll, R.drawable.entiny_poll),
        Item("contact", R.string.AttachContact, R.drawable.entiny_contacts),
        Item("quick_replies", R.string.AttachQuickReplies, R.drawable.entiny_quick_reply),
        Item("todo", R.string.Todo, R.drawable.entiny_list_todo),
        Item("sticker", R.string.ChatSticker, R.drawable.entiny_sticker),
        Item("links", R.string.ChatLink, R.drawable.entiny_link),
        Item("emoji", R.string.ChatEmoji, R.drawable.msg_emoji_smiles),
        Item("rich", R.string.AttachArticle, R.drawable.msg_instant),
        Item("location", R.string.ChatLocation, R.drawable.entiny_location),
    )

    fun setHidden(key: String, hidden: Boolean) {
        val keys = InuConfig.ATTACH_HIDDEN.value
        InuConfig.ATTACH_HIDDEN.value = if (hidden) keys + key else keys - key
    }

    @JvmStatic
    fun isHidden(key: String): Boolean = key in InuConfig.ATTACH_HIDDEN.value
}
