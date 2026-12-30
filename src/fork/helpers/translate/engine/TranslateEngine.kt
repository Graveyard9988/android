package desu.inugram.helpers.translate.engine

import android.os.SystemClock
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.translate.engine.TranslationQueue.Route
import desu.inugram.helpers.translate.engine.TranslationQueue.Scope
import desu.inugram.helpers.translate.engine.TranslationQueue.Slot
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.TranslateController
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.LaunchActivity

internal object TranslateEngine {
    const val TEXT = 0
    const val TRANSCRIPTION = 1
    const val DRAFT = 2
    private const val POLL = 3
    private const val WEB = 4
    private val lastError = android.util.LruCache<Scope, Long>(64)

    fun notify(scope: Scope, reason: String?) {
        if (reason == null) return
        val now = SystemClock.elapsedRealtime()
        if (now - (lastError.get(scope) ?: -60000L) < 60000) return
        lastError.put(scope, now)
        NotificationCenter.getGlobalInstance().postNotificationName(
            NotificationCenter.showBulletin, Bulletin.TYPE_ERROR,
            if (reason == LocaleController.getString(R.string.TranslationFailedAlert1)) reason
            else LocaleController.formatString(R.string.InuTranslateProviderFailed, reason),
        )
    }

    fun reset(scope: Scope) {
        lastError.remove(scope)
    }

    fun visible(scope: Scope, id: Int): Int {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return 0
        val chat = LaunchActivity.getLastFragment() as? ChatActivity ?: return 0
        if (chat.currentAccount != scope.account || chat.dialogId != scope.dialog) return 0
        val list = chat.chatListView ?: return 0
        for (i in 0 until list.childCount) {
            val cell = list.getChildAt(i) as? org.telegram.ui.Cells.ChatMessageCell ?: continue
            if (cell.messageObject?.id == id) return 1
        }
        return 0
    }

    private fun fields(route: Route, message: Int, kind: Int, source: List<TLRPC.TL_textWithEntities>,
                       done: (List<TLRPC.TL_textWithEntities>?) -> Unit) {
        if (source.isEmpty()) return done(null)
        val values = source.toMutableList()
        var left = values.size
        var success = false
        var failure: String? = null
        val priority = visible(route.scope, message)
        source.forEachIndexed { index, item ->
            TranslationQueue.submit(Slot(route.scope, message, kind, index), route, item.text.orEmpty(), item.entities, emptyList(), priority) { value, error ->
                if (value != null) {
                    success = true
                    values[index] = value
                } else if (error != null) failure = error
                if (--left == 0) {
                    if (!success) notify(route.scope, failure)
                    done(values.takeIf { success })
                }
            }
        }
    }

    fun poll(route: Route, message: Int, poll: TranslateController.PollText, done: (TranslateController.PollText?) -> Unit) {
        val source = listOfNotNull(poll.question) + poll.answers.map { it.text } + listOfNotNull(poll.solution)
        fields(route, message, POLL, source) { values ->
            if (values == null) return@fields done(null)
            val out = TranslateController.PollText()
            var index = 0
            if (poll.question != null) out.question = values[index++]
            for (answer in poll.answers) {
                out.answers.add(TLRPC.TL_pollAnswer().apply {
                    text = values[index++]
                    option = answer.option
                })
            }
            if (poll.solution != null) out.solution = values[index]
            done(out)
        }
    }

    fun page(route: Route, message: Int, page: TLGen_WebPage_webPage, parts: List<Pair<Char, String>>, done: (TLGen_WebPage_webPage?) -> Unit) {
        val source = parts.map { TLRPC.TL_textWithEntities().apply { text = it.second } }
        fields(route, message, WEB, source) { values ->
            if (values == null) return@fields done(null)
            val out = InuUtils.cloneTLObject(page, TLGen_WebPage::TLdeserialize) as? TLGen_WebPage_webPage ?: return@fields done(null)
            parts.forEachIndexed { index, part ->
                val text = values[index].text
                when (part.first) {
                    't' -> out.title = text
                    'd' -> out.description = text
                    's' -> out.site_name = text
                    'a' -> out.author = text
                }
            }
            done(out)
        }
    }
}
