package desu.inugram.helpers.feed

import android.content.Context
import android.widget.Toast
import desu.inugram.InuConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LanguageDetector
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import java.util.Date
import java.util.Locale
import java.util.WeakHashMap
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

class NewsReader(account: Int, page: Int, private val redraw: Runnable) {
    private val preferences = prefs(account)
    private val prefix = if (enabled()) key(account) else "inu_news_off_"
    private val latest = page == 1 && chronological(account)
    private val seen = if (preferences.getBoolean(prefix + "unique", false)) HashMap<String, String>() else null
    private val words = tokens(value("words"))
    private val channels = tokens(value("channels"))
    private val languages = tokens(value("languages")).map(::code).filter { it.isNotEmpty() }.toSet()
    private val pattern = value("regex").takeIf { it.isNotEmpty() }?.let(::compile)

    private fun value(name: String) = preferences.getString(prefix + name, "").orEmpty()

    fun order(items: ArrayList<Any>): ArrayList<Any> {
        if (!latest) return items
        return ArrayList(items).apply { sortByDescending { (it as? MessageObject)?.messageOwner?.date ?: Int.MIN_VALUE } }
    }

    fun accept(message: MessageObject): Boolean {
        if (channels.isNotEmpty() && channel(message) !in channels) return false
        if (words.isEmpty() && pattern == null && languages.isEmpty() && seen == null) return true
        val text = body(message)
        val folded = text.lowercase(Locale.ROOT)
        if (words.any { folded.contains(it) } || pattern?.matcher(text)?.find() == true) return false
        if (languages.isNotEmpty()) {
            val original = code(message.messageOwner.originalLanguage)
            val language = if (original.isEmpty() || original == "und") detect(message, text) else original
            if (language !in languages) return false
        }
        if (seen == null || folded.isEmpty()) return true
        return seen.getOrPut(folded.replace(spaces, " ")) { channel(message) } == channel(message)
    }

    private fun detect(message: MessageObject, text: String): String {
        detected[message]?.let { return it }
        if (text.isNotEmpty() && LanguageDetector.hasSupport()) {
            detected[message] = ""
            LanguageDetector.detectLanguage(text, { result ->
                AndroidUtilities.runOnUIThread {
                    val language = code(result)
                    detected[message] = language
                    redraw.run()
                }
            }, { AndroidUtilities.runOnUIThread { detected.remove(message) } })
        }
        return ""
    }

    companion object {
        private val detected = WeakHashMap<MessageObject, String>()
        private val spaces = Regex("\\s+")
        internal fun prefs(account: Int) = MessagesController.getMainSettings(account)
        internal fun key(account: Int) = "inu_news_${UserConfig.getInstance(account).clientUserId}_"
        private fun enabled() = InuConfig.NEWS_READING.value
        private fun channel(message: MessageObject) = (-message.dialogId).toString()
        private fun body(message: MessageObject) = message.messageOwner.message.orEmpty().trim()
        private fun code(lang: String?) = lang.orEmpty().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')

        internal fun tokens(value: String) = value.lowercase(Locale.ROOT).split(',', '،', '\n')
            .map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()

        internal fun compile(expression: String): Pattern {
            if (expression.length > 120 || expression.any { it in "(){}*+?" } || Regex("""\\[1-9]""").containsMatchIn(expression)) {
                throw PatternSyntaxException("Unsupported repetition", expression, -1)
            }
            return Pattern.compile(expression, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
        }

        @JvmStatic
        fun manual(account: Int) = enabled() && prefs(account).getBoolean(key(account) + "manual", false)

        @JvmStatic
        fun chronological(account: Int) = enabled() && prefs(account).getBoolean(key(account) + "latest", false)

        @JvmStatic
        fun canSave(account: Int, message: MessageObject) = enabled() && body(message).isNotEmpty() &&
            !message.messageOwner.noforwards && !MessagesController.getInstance(account).isPeerNoForwards(message.dialogId)

        internal fun saved(account: Int) = try {
            JSONArray(prefs(account).getString(key(account) + "saved", "[]"))
        } catch (_: JSONException) {
            JSONArray()
        }

        internal fun write(account: Int, posts: JSONArray) {
            prefs(account).edit().putString(key(account) + "saved", posts.toString()).apply()
        }

        @JvmStatic
        fun save(context: Context?, account: Int, message: MessageObject) {
            if (context == null || !canSave(account, message)) return
            val posts = saved(account)
            val id = channel(message) + "/" + message.id
            try {
                for (i in posts.length() - 1 downTo 0) {
                    if (posts.getJSONObject(i).getString("id") == id) posts.remove(i)
                }
                if (posts.length() >= 100) {
                    Toast.makeText(context, getString(R.string.InuNewsFull), Toast.LENGTH_LONG).show()
                    return
                }
                val chat = MessagesController.getInstance(account).getChat(-message.dialogId)
                val title = (chat?.title ?: channel(message)) + " · " + Date(1000L * message.messageOwner.date)
                posts.put(JSONObject().put("id", id).put("title", title).put("body", body(message)))
                write(account, posts)
                Toast.makeText(context, getString(R.string.InuNewsSaved), Toast.LENGTH_SHORT).show()
            } catch (e: JSONException) {
                FileLog.e(e)
            }
        }

        @JvmStatic
        fun select(context: Context, account: Int, message: MessageObject, changed: Runnable) {
            val name = key(account) + "channels"
            val selected = tokens(prefs(account).getString(name, "").orEmpty())
            val id = channel(message)
            if (!selected.remove(id)) selected.add(id)
            prefs(account).edit().putString(name, selected.joinToString()).apply()
            Toast.makeText(context, getString(R.string.InuNewsSelect) + " · " + id, Toast.LENGTH_SHORT).show()
            changed.run()
        }
    }
}
