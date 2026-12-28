package desu.inugram.helpers.badges

import android.text.TextUtils
import desu.inugram.InuConfig
import desu.inugram.helpers.InuDatabaseHelper
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL

object BadgeRegistry {

    private val LOCALES = listOf("en", "uk", "ru", "tr", "ja", "zh", "ar", "fa")

    data class Badge(
        val slug: String,
        val titles: Map<String, String>,
        val descriptions: Map<String, String>,
        val icon: String,
        val emojiId: Long,
    )

    data class Ticket(val number: Int, val since: Long)

    private class Manifest(val holders: Map<Long, Badge>, val tickets: Map<Long, Ticket>)

    private const val ENDPOINT = "https://entiny-api.pages.dev/api/entinygram/badges"

    private const val KV_MANIFEST = "badges:manifest"
    private const val KV_ETAG = "badges:etag"
    private const val KV_CHECKED_AT = "badges:checked_at"
    private const val REFRESH_INTERVAL_MS = 60 * 60 * 1000L

    // entiny: retain all historical badge emoji ids so revoked badges can still be recognized and cleared
    private const val KV_OWNED_IDS = "badges:owned_ids"

    @Volatile
    private var holders: Map<Long, Badge> = emptyMap()

    @Volatile
    private var tickets: Map<Long, Ticket> = emptyMap()

    @Volatile
    private var ownedEmojiIds: Set<Long> = emptySet()

    private var loaded = false

    // entiny: fold users, chats, and channel offsets to bare ids before manifest lookup
    private fun normalizeId(rawId: Long): Long {
        var id = kotlin.math.abs(rawId)
        if (id > 1_000_000_000_000L) {
            id -= 1_000_000_000_000L
        }
        return id
    }

    @JvmStatic
    fun badgeFor(rawId: Long): Badge? {
        if (rawId == 0L) return null
        return holders[normalizeId(rawId)]
    }

    fun ticketFor(rawId: Long): Ticket? = tickets[normalizeId(rawId)]

    @JvmStatic
    fun hasBadge(rawId: Long): Boolean = badgeFor(rawId) != null

    @JvmStatic
    fun isBadgeEmoji(documentId: Long): Boolean = ownedEmojiIds.contains(documentId)

    @JvmStatic
    fun localizedTitle(badge: Badge): String = pickLocalized(badge.titles)

    @JvmStatic
    fun localizedDescription(badge: Badge): String = pickLocalized(badge.descriptions)

    private fun pickLocalized(strings: Map<String, String>): String {
        val lang = LocaleController.getInstance().currentLocale?.language
        return strings[lang] ?: strings["en"] ?: strings.values.firstOrNull { it.isNotEmpty() }.orEmpty()
    }

    @JvmStatic
    fun showInfoBulletin(fragment: org.telegram.ui.ActionBar.BaseFragment?, rawId: Long) {
        if (fragment == null) return
        val badge = badgeFor(rawId) ?: return
        if (rawId > 0 && (badge.slug == "supporter" || badge.slug == "supporter-$rawId")) {
            desu.inugram.ui.settings.SupporterSheet.show(fragment, badge, rawId)
            return
        }
        val title = localizedTitle(badge).ifBlank { LocaleController.getString(org.telegram.messenger.R.string.InuDevBadge) }
        val description = localizedDescription(badge).ifBlank { LocaleController.getString(org.telegram.messenger.R.string.InuDevBadgeInfo) }
        org.telegram.ui.Components.BulletinFactory.of(fragment)
            .createSimpleBulletin(title, description)
            .show()
    }

    @JvmStatic
    fun applyTo(user: TLRPC.User?) {
        if (user == null) return
        user.bot_verification_icon = resolveIcon(user.id, user.bot_verification_icon)
    }

    @JvmStatic
    fun applyTo(chat: TLRPC.Chat?) {
        if (chat == null) return
        chat.bot_verification_icon = resolveIcon(-chat.id, chat.bot_verification_icon)
    }

    private fun resolveIcon(rawId: Long, current: Long): Long {
        if (current != 0L && !ownedEmojiIds.contains(current)) {
            return current
        }
        // entiny: hide dev badges must clear existing ids, not just stop writing new ones
        if (InuConfig.HIDE_DEV_BADGES.value) return 0L
        return badgeFor(rawId)?.emojiId ?: 0L
    }

    @JvmStatic
    fun refreshCached() {
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (!UserConfig.getInstance(account).isClientActivated) continue
            val controller = MessagesController.getInstance(account)
            for (user in controller.users.values) applyTo(user)
            for (chat in controller.chats.values) applyTo(chat)
        }
        // entiny: reloadInterface avoids desynced animation clocks across chat header, pill, and dialog row
        AndroidUtilities.runOnUIThread {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
        }
    }

    @JvmStatic
    @Synchronized
    fun init(account: Int) {
        if (loaded) return
        val storage = MessagesStorage.getInstance(account) ?: return
        // entiny: flip only after storage exists, else a null during startup would kill badge loading for the whole process
        loaded = true
        storage.storageQueue.postRunnable {
            val db = storage.database
            val cachedBody = db?.let { runCatching { InuDatabaseHelper.readKv(it, KV_MANIFEST) }.getOrNull() }
            val cached = cachedBody?.let(::parse)
            val etag = db?.takeIf { cached != null }?.let {
                runCatching { InuDatabaseHelper.readKv(it, KV_ETAG) }.getOrNull()?.takeIf(String::isNotEmpty)
            }
            val owned = db?.let { runCatching { InuDatabaseHelper.readKv(it, KV_OWNED_IDS) }.getOrNull() }
            val cachedOwned = buildSet {
                owned?.split(',')?.mapNotNullTo(this) { it.trim().toLongOrNull() }
                addAll(emojiIds(cached?.holders.orEmpty()))
            }
            publish(cached, cachedOwned)
            val checkedAt = db?.let { runCatching { InuDatabaseHelper.readKv(it, KV_CHECKED_AT) }.getOrNull() }?.toLongOrNull() ?: 0L
            // entiny: every process start lands here, and a negative age means the clock moved back
            if (cached != null && System.currentTimeMillis() - checkedAt in 0 until REFRESH_INTERVAL_MS) return@postRunnable
            Utilities.globalQueue.postRunnable {
                refresh(storage, cachedBody, etag, cachedOwned)
            }
        }
    }

    private fun refresh(storage: MessagesStorage, cachedBody: String?, etag: String?, cachedOwned: Set<Long>) {
        val response = runCatching { fetch(etag) }.getOrNull()
        // entiny: stamp 304s and failures too, or they would be retried on every start
        storage.storageQueue.postRunnable {
            val db = storage.database ?: return@postRunnable
            runCatching { InuDatabaseHelper.writeKv(db, KV_CHECKED_AT, System.currentTimeMillis().toString()) }
        }
        val (body, newEtag) = response ?: return
        if (body == cachedBody && newEtag == etag) return
        val parsed = parse(body) ?: return
        val owned = cachedOwned + emojiIds(parsed.holders)

        publish(parsed, owned)
        storage.storageQueue.postRunnable {
            val db = storage.database ?: return@postRunnable
            runCatching {
                InuDatabaseHelper.writeKv(db, KV_ETAG, "")
                InuDatabaseHelper.writeKv(db, KV_OWNED_IDS, owned.joinToString(","))
                InuDatabaseHelper.writeKv(db, KV_MANIFEST, body)
                if (!newEtag.isNullOrEmpty()) InuDatabaseHelper.writeKv(db, KV_ETAG, newEtag)
            }
        }
    }

    private fun publish(parsed: Manifest?, owned: Set<Long>) {
        AndroidUtilities.runOnUIThread {
            val newHolders = parsed?.holders.orEmpty()
            val newTickets = parsed?.tickets.orEmpty()
            if (holders == newHolders && tickets == newTickets && ownedEmojiIds == owned) return@runOnUIThread
            ownedEmojiIds = owned
            holders = newHolders
            tickets = newTickets
            refreshCached()
        }
    }

    private fun emojiIds(badges: Map<Long, Badge>): List<Long> =
        badges.values.mapNotNull { badge -> badge.emojiId.takeIf { it != 0L } }

    private fun fetch(etag: String?): Pair<String, String?>? {
        val connection = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/json")
            if (!etag.isNullOrEmpty()) connection.setRequestProperty("If-None-Match", etag)

            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null

            val body = connection.inputStream.bufferedReader().use(BufferedReader::readText)
            return body to connection.getHeaderField("ETag")
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(body: String): Manifest? = runCatching {
        val root = JSONObject(body)
        val badgesJson = root.getJSONArray("badges")
        val bySlug = HashMap<String, Badge>(badgesJson.length())
        for (i in 0 until badgesJson.length()) {
            val o = badgesJson.getJSONObject(i)
            val slug = o.optString("slug")
            if (TextUtils.isEmpty(slug)) continue
            bySlug[slug] = Badge(
                slug = slug,
                titles = localeStrings(o.optJSONObject("title")),
                descriptions = localeStrings(o.optJSONObject("description")),
                icon = o.optString("icon"),
                // entiny: parse as string because a 64-bit document id does not survive a JSON double intact
                emojiId = o.optString("emojiId").toLongOrNull() ?: 0L,
            )
        }

        val holdersJson = root.getJSONArray("holders")
        val result = HashMap<Long, Badge>(holdersJson.length())
        val numbered = HashMap<Long, Ticket>()
        for (i in 0 until holdersJson.length()) {
            val o = holdersJson.getJSONObject(i)
            val id = o.optString("id").toLongOrNull() ?: continue
            val badge = bySlug[o.optString("badge")] ?: continue
            result[normalizeId(id)] = badge
            val number = o.optInt("number")
            if (number > 0) numbered[normalizeId(id)] = Ticket(number, o.optLong("since"))
        }
        if (holdersJson.length() == 0 || result.isNotEmpty()) Manifest(result, numbered) else null
    }.getOrNull()

    private fun localeStrings(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = HashMap<String, String>(LOCALES.size)
        for (locale in LOCALES) {
            val value = obj.optString(locale)
            if (value.isNotEmpty()) map[locale] = value
        }
        return map
    }
}
