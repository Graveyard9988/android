package desu.inugram.helpers.archive

import desu.inugram.InuConfig
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.ContactsController
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC

object ArchiveScope {
    const val MODE_ALL = 0
    const val MODE_ONLY = 1

    const val FLAG_SECRET = 1 shl 20
    const val FLAG_BOT_IN_GROUP = 1 shl 21

    enum class Kind { DELETED, EDITED }

    enum class Override { DEFAULT, NEVER, ALWAYS }

    class Entry(val flags: Int, val ids: List<Long>) {
        val isEmpty: Boolean get() = flags == 0 && ids.isEmpty()
        val count: Int get() = Integer.bitCount(flags) + ids.size
    }

    private class Config(val mode: Int, val never: Entry, val only: Entry)

    private val EMPTY = Entry(0, emptyList())
    private val DEFAULT = Config(MODE_ALL, EMPTY, EMPTY)

    private val cachedRaw = arrayOfNulls<String>(Kind.values().size)
    private val cachedConfig = Array(Kind.values().size) { DEFAULT }

    private val MEDIA_LIMITS_MB = intArrayOf(1, 5, 16, 64, 256, 1024, 0)

    private fun item(kind: Kind) = when (kind) {
        Kind.DELETED -> InuConfig.ARCHIVE_SCOPE_DELETED
        Kind.EDITED -> InuConfig.ARCHIVE_SCOPE_EDITED
    }

    // entiny: must run at startup, a lazy migration reads the legacy defaults as exclusions once the master toggle is on
    @JvmStatic
    @Synchronized
    fun init() = migrateIfNeeded()

    @Synchronized
    private fun config(kind: Kind): Config {
        migrateIfNeeded()
        val raw = item(kind).value
        val slot = kind.ordinal
        if (cachedRaw[slot] != raw) {
            cachedConfig[slot] = parse(raw)
            cachedRaw[slot] = raw
        }
        return cachedConfig[slot]
    }

    private fun store(kind: Kind, config: Config) {
        item(kind).value = JSONObject()
            .put("mode", config.mode)
            .put("never", entryJson(config.never))
            .put("only", entryJson(config.only))
            .toString()
    }

    fun mode(kind: Kind): Int = config(kind).mode

    @Synchronized
    fun setMode(kind: Kind, mode: Int) {
        val current = config(kind)
        store(kind, Config(mode, current.never, current.only))
        if (InuConfig.ULTRA_LITE.value) desu.inugram.helpers.media.UltraLite.restore()
    }

    fun entry(kind: Kind, never: Boolean): Entry = config(kind).let { if (never) it.never else it.only }

    @Synchronized
    fun save(kind: Kind, never: Boolean, entry: Entry) {
        val current = config(kind)
        val ids = entry.ids.distinct()
        val idSet = ids.toHashSet()
        val clean = Entry(entry.flags, ids)
        val next = if (never) {
            Config(current.mode, clean, Entry(current.only.flags, current.only.ids.filter { it !in idSet }))
        } else {
            Config(current.mode, Entry(current.never.flags, current.never.ids.filter { it !in idSet }), clean)
        }
        store(kind, next)
        if (InuConfig.ULTRA_LITE.value) desu.inugram.helpers.media.UltraLite.restore()
    }

    fun overrideOf(kind: Kind, dialogId: Long): Override {
        val config = config(kind)
        return when {
            dialogId in config.never.ids -> Override.NEVER
            dialogId in config.only.ids -> Override.ALWAYS
            else -> Override.DEFAULT
        }
    }

    @Synchronized
    fun setOverride(kind: Kind, dialogId: Long, override: Override) {
        if (dialogId == 0L || DialogObject.isEncryptedDialog(dialogId)) return
        val current = config(kind)
        val neverIds = current.never.ids.filter { it != dialogId }
        val onlyIds = current.only.ids.filter { it != dialogId }
        val nextNever = Entry(current.never.flags, if (override == Override.NEVER) neverIds + dialogId else neverIds)
        val nextOnly = Entry(current.only.flags, if (override == Override.ALWAYS) onlyIds + dialogId else onlyIds)
        store(kind, Config(current.mode, nextNever, nextOnly))
        if (InuConfig.ULTRA_LITE.value) desu.inugram.helpers.media.UltraLite.restore()
    }

    fun defaultAllows(account: Int, dialogId: Long, kind: Kind): Boolean {
        val config = config(kind)
        return if (config.mode == MODE_ONLY) matchesFlags(config.only.flags, account, dialogId, null)
        else !matchesFlags(config.never.flags, account, dialogId, null)
    }

    @JvmStatic
    @JvmOverloads
    fun allows(account: Int, dialogId: Long, message: TLRPC.Message? = null, kind: Kind = Kind.DELETED): Boolean {
        val config = config(kind)
        val senderId = senderUserId(account, dialogId, message)
        if (dialogId in config.never.ids || (senderId != 0L && senderId in config.never.ids)) return false
        if (dialogId in config.only.ids) return true
        return if (config.mode == MODE_ONLY) matchesFlags(config.only.flags, account, dialogId, message)
        else !matchesFlags(config.never.flags, account, dialogId, message)
    }

    // A difference can include bot messages and may arrive before the chat is cached.
    internal fun needsChannelUpdates(account: Int, channel: Long): Boolean {
        fun includes(kind: Kind): Boolean {
            val scope = config(kind)
            if (-channel in scope.never.ids) return false
            if (-channel in scope.only.ids) return true
            val groups = MessagesController.DIALOG_FILTER_FLAG_GROUPS
            val broadcasts = MessagesController.DIALOG_FILTER_FLAG_CHANNELS
            val chat = MessagesController.getInstance(account).getChat(channel)
            val possible = when {
                chat == null -> groups or broadcasts
                ChatObject.isChannel(chat) && !chat.megagroup -> broadcasts
                else -> groups
            }
            if (scope.mode != MODE_ONLY) return scope.never.flags and possible != possible
            val flags = scope.only.flags
            return flags and possible != 0 || (possible and groups != 0 && flags and FLAG_BOT_IN_GROUP != 0)
        }
        return (InuConfig.SAVE_DELETED_MESSAGES.value && includes(Kind.DELETED)) ||
            (InuConfig.SAVE_EDITED_MESSAGES.value && includes(Kind.EDITED))
    }

    fun summary(kind: Kind): Pair<Int, Int> {
        val config = config(kind)
        return if (config.mode == MODE_ONLY) MODE_ONLY to config.only.count else MODE_ALL to config.never.count
    }

    private fun senderUserId(account: Int, dialogId: Long, message: TLRPC.Message?): Long {
        if (!DialogObject.isChatDialog(dialogId)) return 0L
        val id = message?.from_id?.user_id?.takeIf { it > 0L } ?: return 0L
        return if (id == UserConfig.getInstance(account).clientUserId) 0L else id
    }

    private fun matchesFlags(flags: Int, account: Int, dialogId: Long, message: TLRPC.Message?): Boolean {
        if (flags == 0) return false
        return when {
            DialogObject.isEncryptedDialog(dialogId) -> flags and FLAG_SECRET != 0
            dialogId > 0 -> {
                val user = user(account, dialogId)
                when {
                    user?.bot == true -> flags and MessagesController.DIALOG_FILTER_FLAG_BOTS != 0
                    user != null && (user.self || user.contact || ContactsController.getInstance(account).isContact(dialogId)) ->
                        flags and MessagesController.DIALOG_FILTER_FLAG_CONTACTS != 0
                    else -> flags and MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS != 0
                }
            }
            dialogId < 0 -> {
                val chat = chat(account, -dialogId)
                when {
                    chat != null && ChatObject.isChannel(chat) && !chat.megagroup ->
                        flags and MessagesController.DIALOG_FILTER_FLAG_CHANNELS != 0
                    flags and MessagesController.DIALOG_FILTER_FLAG_GROUPS != 0 -> true
                    flags and FLAG_BOT_IN_GROUP != 0 -> isBotMessage(account, message)
                    else -> false
                }
            }
            else -> false
        }
    }

    private fun isBotMessage(account: Int, message: TLRPC.Message?): Boolean {
        val id = message?.from_id?.user_id?.takeIf { it != 0L } ?: return false
        return user(account, id)?.bot == true
    }

    private fun user(account: Int, id: Long): org.telegram.tlgen.TLGen_User? {
        val controller = MessagesController.getInstance(account)
        return controller.getUser(id) ?: stored(account) { it.getUser(id) }?.also { controller.putUser(it, true) }
    }

    internal fun chat(account: Int, id: Long): org.telegram.tlgen.TLGen_Chat? {
        val controller = MessagesController.getInstance(account)
        return controller.getChat(id) ?: stored(account) { it.getChat(id) }?.also { controller.putChat(it, true) }
    }

    // entiny: a push-woken process has no users or chats in memory; only read on the storage queue, the *Sync getters deadlock there
    private fun <T> stored(account: Int, load: (MessagesStorage) -> T?): T? {
        val storage = MessagesStorage.getInstance(account)
        return if (Thread.currentThread() === storage.storageQueue) load(storage) else null
    }

    fun mediaLimitOptions(): IntArray = MEDIA_LIMITS_MB

    // entiny: 0 is the default: 50 MB for a file already on disk, 64 MB on Wi-Fi and 16 MB on mobile data for a download
    fun mediaLimitBytes(download: Boolean): Long {
        val wifi = ApplicationLoader.isConnectedToWiFi()
        val mb = (if (wifi) InuConfig.ARCHIVE_MEDIA_LIMIT_WIFI else InuConfig.ARCHIVE_MEDIA_LIMIT_MOBILE).value
        return (if (mb > 0) mb else if (!download) 50 else if (wifi) 64 else 16) * 1024L * 1024L
    }

    private fun entryJson(entry: Entry): JSONObject = JSONObject().put("flags", entry.flags).put("ids", JSONArray(entry.ids))

    private fun parseEntry(json: JSONObject?): Entry {
        if (json == null) return EMPTY
        val ids = json.optJSONArray("ids")
        return Entry(json.optInt("flags"), List(ids?.length() ?: 0) { ids!!.getLong(it) })
    }

    private fun parse(raw: String): Config {
        if (raw.isEmpty()) return DEFAULT
        return try {
            val json = JSONObject(raw)
            Config(json.optInt("mode"), parseEntry(json.optJSONObject("never")), parseEntry(json.optJSONObject("only")))
        } catch (e: Throwable) {
            DEFAULT
        }
    }

    // entiny: the first exclusion list came from the six per-category toggles, then from one shared list; each archive now has its own
    private fun migrateIfNeeded() {
        if (InuConfig.ARCHIVE_SCOPE_KINDS_MIGRATED.value) return
        InuConfig.ARCHIVE_SCOPE_KINDS_MIGRATED.value = true
        var never = parseLegacyEntry(InuConfig.ARCHIVE_SCOPE_NEVER.value)
        if (!InuConfig.ARCHIVE_SCOPE_MIGRATED.value && InuConfig.SAVE_DELETED_MESSAGES.value) {
            var flags = never.flags
            if (!InuConfig.SAVE_DELETED_PRIVATE.value) {
                flags = flags or MessagesController.DIALOG_FILTER_FLAG_CONTACTS or MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS
            }
            if (!InuConfig.SAVE_DELETED_GROUPS.value) flags = flags or MessagesController.DIALOG_FILTER_FLAG_GROUPS
            if (!InuConfig.SAVE_DELETED_CHANNELS.value) flags = flags or MessagesController.DIALOG_FILTER_FLAG_CHANNELS
            if (!InuConfig.SAVE_DELETED_BOTS.value) flags = flags or MessagesController.DIALOG_FILTER_FLAG_BOTS
            if (!InuConfig.SAVE_DELETED_SECRET.value) flags = flags or FLAG_SECRET
            never = Entry(flags, never.ids)
        }
        InuConfig.ARCHIVE_SCOPE_MIGRATED.value = true
        val legacy = Config(InuConfig.ARCHIVE_SCOPE_MODE.value, never, parseLegacyEntry(InuConfig.ARCHIVE_SCOPE_ONLY.value))
        if (legacy.never.isEmpty && legacy.only.isEmpty && legacy.mode == MODE_ALL) return
        for (kind in Kind.values()) store(kind, legacy)
    }

    private fun parseLegacyEntry(raw: String): Entry = try {
        if (raw.isEmpty()) EMPTY else parseEntry(JSONObject(raw))
    } catch (e: Throwable) {
        EMPTY
    }
}
