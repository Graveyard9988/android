package desu.inugram.helpers.chat

import android.util.LruCache
import androidx.core.content.edit
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment

object ForumTopicsVisibility {
    private val prefs by lazy { InuPrefs.of("inu_hidden_forum_topics") }
    private val cache = object : LruCache<String, Set<Int>>(64) {
        override fun create(key: String): Set<Int> =
            prefs.getStringSet(key, null)?.mapNotNullTo(HashSet()) { it.toIntOrNull() } ?: emptySet()
    }

    private fun key(account: Int, forumId: Long): String? {
        if (forumId <= 0) return null
        val userId = UserConfig.getInstance(account).clientUserId
        return if (userId == 0L) null else "$userId:$forumId"
    }

    @JvmStatic
    fun hidden(account: Int, forumId: Long): Set<Int> = key(account, forumId)?.let { cache.get(it) }.orEmpty()

    @JvmStatic
    fun hide(account: Int, forumId: Long, ids: Set<Int>) {
        val key = key(account, forumId) ?: return
        save(account, forumId, key, cache.get(key).orEmpty() + ids)
    }

    private fun save(account: Int, forumId: Long, key: String, ids: Set<Int>) {
        if (cache.get(key) == ids) return
        cache.put(key, ids)
        prefs.edit {
            if (ids.isEmpty()) remove(key) else putStringSet(key, ids.mapTo(HashSet()) { it.toString() })
        }
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.topicsDidLoaded, forumId, true)
    }

    @JvmStatic
    fun showHidden(fragment: BaseFragment, forumId: Long): Boolean {
        val account = fragment.currentAccount
        val scope = key(account, forumId) ?: return false
        val ids = cache.get(scope).orEmpty().sorted()
        val activity = fragment.parentActivity ?: return false
        if (ids.isEmpty()) return false
        val controller = fragment.messagesController.topicsController
        val titles = Array<CharSequence>(ids.size) { i ->
            controller.findTopic(forumId, ids[i].toLong())?.title ?: LocaleController.formatString(R.string.InuForumTopicNumber, ids[i])
        }
        fun restore(id: Int?) {
            if (key(account, forumId) != scope) return
            save(account, forumId, scope, if (id == null) emptySet() else cache.get(scope).orEmpty() - id)
        }
        fragment.showDialog(AlertDialog.Builder(activity, fragment.resourceProvider)
            .setTitle(getString(R.string.InuHiddenForumTopics))
            .setItems(titles) { _, which -> restore(ids[which]) }
            .setPositiveButton(getString(R.string.InuShowAllHiddenForumTopics)) { _, _ -> restore(null) }
            .setNegativeButton(getString(R.string.Cancel), null)
            .create())
        return true
    }

    @JvmStatic
    fun includeHiddenPins(account: Int, forumId: Long, order: ArrayList<Int>) {
        val hidden = hidden(account, forumId)
        if (hidden.isEmpty()) return
        val topics = MessagesController.getInstance(account).topicsController.getTopics(forumId) ?: return
        var index = 0
        for (topic in topics) {
            if (!topic.pinned) continue
            if (topic.id in hidden && topic.id !in order) order.add(index.coerceAtMost(order.size), topic.id)
            index++
        }
    }
}
