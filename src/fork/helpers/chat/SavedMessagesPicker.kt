package desu.inugram.helpers.chat

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.SharedDocumentCell
import org.telegram.ui.Cells.TextInfoPrivacyCell
import org.telegram.ui.Components.FlickerLoadingView
import org.telegram.ui.Components.RecyclerListView

object SavedMessagesPicker {
    @JvmStatic
    fun isOwnSaved(account: Int, messages: ArrayList<MessageObject>): Boolean {
        if (!InuConfig.ATTACH_SAVED_MESSAGES.value || messages.isEmpty()) return false
        val self = UserConfig.getInstance(account).clientUserId
        return messages.all { it.dialogId == self }
    }

    // entiny: selection is a hash map, send in message order so albums stay together
    @JvmStatic
    fun sortForSend(messages: ArrayList<MessageObject>) = messages.sortBy { it.id }

    fun interface Selection {
        fun isSelected(message: MessageObject): Boolean
    }

    private class Source(val filter: TLRPC.MessagesFilter) {
        val buffer = ArrayDeque<MessageObject>()
        var offsetId = 0
        var done = false
    }

    class Adapter(
        private val context: Context,
        private val resourcesProvider: Theme.ResourcesProvider?,
        private val account: Int,
        private val selection: Selection,
    ) : RecyclerListView.SelectionAdapter() {
        private val messages = ArrayList<MessageObject>()
        private var sources = newSources()
        private var pending = 0
        private var failed = false
        private var generation = 0

        private fun newSources() = listOf(
            Source(TLRPC.TL_inputMessagesFilterDocument()),
            Source(TLRPC.TL_inputMessagesFilterPhotoVideo()),
            Source(TLRPC.TL_inputMessagesFilterMusic()),
        )

        private val exhausted get() = sources.all { it.done && it.buffer.isEmpty() }

        fun open() {
            generation++
            messages.clear()
            sources = newSources()
            pending = 0
            failed = false
            notifyDataSetChanged()
            loadMore()
        }

        fun getItem(position: Int): MessageObject? = messages.getOrNull(position - 1)

        private fun loadMore() {
            if (pending > 0 || failed || exhausted) return
            val empty = sources.filter { !it.done && it.buffer.isEmpty() }
            if (empty.isEmpty()) {
                drain()
                return
            }
            pending = empty.size
            val current = generation
            empty.forEach { source ->
                val request = TLRPC.TL_messages_search().apply {
                    peer = TLRPC.TL_inputPeerSelf()
                    q = ""
                    filter = source.filter
                    offset_id = source.offsetId
                    limit = PAGE
                }
                ConnectionsManager.getInstance(account).sendRequest(request) { response, _ ->
                    val result = response as? TLRPC.messages_Messages
                    val loaded = result?.messages?.map { MessageObject(account, it, false, true) }
                    AndroidUtilities.runOnUIThread {
                        if (current != generation) return@runOnUIThread
                        pending--
                        if (result == null || loaded == null) {
                            failed = true
                        } else {
                            MessagesController.getInstance(account).putUsers(result.users, false)
                            MessagesController.getInstance(account).putChats(result.chats, false)
                            source.buffer.addAll(loaded)
                            source.done = loaded.size < PAGE
                            loaded.lastOrNull()?.let { source.offsetId = it.id }
                        }
                        if (pending == 0) drain()
                    }
                }
            }
        }

        // entiny: newest first across the three searches, stop where one of them still has older pages to fetch
        private fun drain() {
            var added = 0
            while (sources.none { !it.done && it.buffer.isEmpty() }) {
                val next = sources.filter { it.buffer.isNotEmpty() }.maxByOrNull { it.buffer.first().id } ?: break
                messages.add(next.buffer.removeFirst())
                added++
            }
            notifyDataSetChanged()
            if (added == 0) loadMore()
        }

        override fun getItemCount() = messages.size + 3

        override fun getItemViewType(position: Int) = when {
            position == 0 -> TYPE_BACK
            position <= messages.size -> TYPE_MESSAGE
            position == messages.size + 2 -> TYPE_FILLER
            failed || exhausted -> TYPE_STATUS
            else -> TYPE_LOADING
        }

        override fun isEnabled(holder: RecyclerView.ViewHolder) =
            holder.itemViewType == TYPE_BACK || holder.itemViewType == TYPE_MESSAGE

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val view: View = when (viewType) {
                TYPE_BACK, TYPE_MESSAGE -> SharedDocumentCell(context, SharedDocumentCell.VIEW_TYPE_PICKER, resourcesProvider)
                    .also { it.setDrawDownloadIcon(false) }

                TYPE_LOADING -> FlickerLoadingView(context, resourcesProvider).also {
                    it.setViewType(FlickerLoadingView.FILES_TYPE)
                    it.setIsSingleCell(true)
                }

                TYPE_STATUS -> TextInfoPrivacyCell(context, resourcesProvider)
                else -> View(context).also { it.tag = RecyclerListView.TAG_NOT_SECTION }
            }
            view.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return RecyclerListView.Holder(view)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (holder.itemViewType) {
                TYPE_BACK -> (holder.itemView as SharedDocumentCell).let {
                    it.setTextAndValueAndTypeAndThumb("..", LocaleController.getString(R.string.SavedMessages), null, null, R.drawable.files_folder, true)
                    it.setChecked(false, false)
                }

                TYPE_MESSAGE -> (holder.itemView as SharedDocumentCell).let { cell ->
                    val message = getItem(position) ?: return
                    val divider = position < messages.size
                    if (message.document == null) cell.inu_setPhoto(message, divider) else cell.setDocument(message, divider)
                    cell.setChecked(selection.isSelected(message), false)
                    if (position > messages.size - PREFETCH) AndroidUtilities.runOnUIThread { loadMore() }
                }

                TYPE_STATUS -> (holder.itemView as TextInfoPrivacyCell).setText(
                    when {
                        failed -> LocaleController.getString(R.string.UnknownError)
                        messages.isEmpty() -> LocaleController.getString(R.string.NoResult)
                        else -> null
                    }
                )
            }
        }
    }

    private const val PAGE = 40
    private const val PREFETCH = 10
    private const val TYPE_BACK = 0
    private const val TYPE_MESSAGE = 1
    private const val TYPE_LOADING = 2
    private const val TYPE_STATUS = 3
    private const val TYPE_FILLER = 4
}
