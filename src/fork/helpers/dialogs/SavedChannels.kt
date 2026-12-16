package desu.inugram.helpers.dialogs

import desu.inugram.InuConfig
import desu.inugram.helpers.security.ParanoiaHelper
import org.telegram.messenger.ChatObject
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity

object SavedChannels {
    data class Entry(val id: Long, val username: String, val pinned: Boolean)

    private val usernamePattern = Regex("[A-Za-z][A-Za-z0-9_]{0,31}")

    fun username(input: String): String? = input.trim().removeSuffix("/").removePrefix("https://")
        .removePrefix("t.me/").removePrefix("@").takeIf(usernamePattern::matches)

    fun owner(account: Int): Long = if (ParanoiaHelper.isParanoia()) 0L else UserConfig.getInstance(account).clientUserId

    private fun prefs(account: Int) = UserConfig.getInstance(account).preferences

    fun entries(account: Int): List<Entry> {
        val owner = owner(account)
        if (owner <= 0L) return emptyList()
        return prefs(account).getStringSet("inu_channels_$owner", null).orEmpty().mapNotNull { raw ->
            val id = raw.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
            val value = raw.substringAfter(':', "")
            val name = username(value.removePrefix("*")) ?: return@mapNotNull null
            Entry(id, name, value.startsWith("*"))
        }
    }

    fun entry(chat: TLRPC.Chat?): Entry? {
        if (chat == null || !ChatObject.isChannel(chat) || !chat.broadcast || chat.megagroup) return null
        val name = username(ChatObject.getPublicUsername(chat) ?: return null) ?: return null
        return Entry(chat.id, name, false)
    }

    fun update(account: Int, id: Long, replacement: Entry?) {
        val owner = owner(account)
        if (owner <= 0L) return
        val key = "inu_channels_$owner"
        val storage = prefs(account)
        val values = storage.getStringSet(key, null).orEmpty().filterNot { it.startsWith("$id:") }.toMutableSet()
        if (replacement != null) {
            val prefix = if (replacement.pinned) "*" else ""
            values.add("$id:$prefix${replacement.username}")
        }
        storage.edit().putStringSet(key, values).apply()
    }

    fun save(account: Int, entry: Entry) {
        val pinned = entries(account).any { it.id == entry.id && it.pinned }
        update(account, entry.id, entry.copy(pinned = pinned))
    }

    @JvmStatic
    fun canShow(page: ChatActivity) = InuConfig.SAVED_CHANNEL_SHORTCUT.value &&
        owner(page.currentAccount) > 0L && entry(page.currentChat) != null
}
