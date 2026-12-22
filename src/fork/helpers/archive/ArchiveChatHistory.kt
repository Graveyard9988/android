package desu.inugram.helpers.archive

import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.archive.ArchiveStore.PageKey
import desu.inugram.helpers.archive.EditHistoryHelper.EditEntry
import desu.inugram.helpers.chat.ChatHelper
import java.util.WeakHashMap
import java.util.BitSet
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.BulletinFactory

object ArchiveChatHistory {
    private const val TAG = "ArchiveChatHistory"
    private const val ARG_DIALOG = "inu_archive_dialog"
    private const val ARG_KIND = "inu_archive_kind"
    private const val ARG_MSG = "inu_archive_msg"
    private const val PAGE_SIZE = 50
    private const val MENU_SWITCH = 0x494e0001
    private const val MENU_CLEAR = 0x494e0002
    private const val SYNTHETIC_BASE = 1_900_000_000
    private const val OPTION_DELETE_ENTRY = 800_001
    private const val DIFF_LIMIT = 1_500_000L
    private val TOKEN = Regex("\\s+|[\\p{L}\\p{N}_]+|.", RegexOption.DOT_MATCHES_ALL)

    const val KIND_DELETED = 0
    const val KIND_EDITED = 1

    private class Screen(val account: Int, val dialogId: Long, val kind: Int, val msgId: Int) {
        val generation = InuHooks.slotGeneration(account)
        var before: PageKey? = PageKey()
        var nextId = SYNTHETIC_BASE
        var loaded = false
        val rowIds = HashMap<Int, Long>()
    }

    private val screens = WeakHashMap<ChatActivity, Screen>()

    @JvmStatic
    @JvmOverloads
    fun create(dialogId: Long, kind: Int, msgId: Int = 0): ChatActivity = ChatActivity(Bundle().apply {
        putInt("chatMode", ChatActivity.inu_MODE_ARCHIVE)
        putLong(ARG_DIALOG, dialogId)
        putInt(ARG_KIND, kind)
        putInt(ARG_MSG, msgId)
    })

    @JvmStatic
    @JvmOverloads
    fun open(fragment: BaseFragment, dialogId: Long, kind: Int, msgId: Int = 0) {
        fragment.presentFragment(create(dialogId, kind, msgId))
    }

    @JvmStatic
    fun hasMenu(activity: ChatActivity): Boolean = screens[activity]?.msgId == 0

    @JvmStatic
    fun fillMenu(activity: ChatActivity, item: ActionBarMenuItem) {
        val screen = screens[activity] ?: return
        val edited = screen.kind == KIND_EDITED
        item.lazilyAddSubItem(
            MENU_SWITCH,
            if (edited) R.drawable.msg_delete else R.drawable.msg_edit,
            LocaleController.getString(if (edited) R.string.InuCacheDeletedCategory else R.string.InuCacheEditsCategory),
        )
        item.lazilyAddSubItem(MENU_CLEAR, R.drawable.msg_clear, LocaleController.getString(R.string.InuCacheClearAll))
            .setColors(Theme.getColor(Theme.key_text_RedRegular), Theme.getColor(Theme.key_text_RedRegular))
    }

    @JvmStatic
    fun onMenuItemClick(activity: ChatActivity, id: Int): Boolean {
        val screen = screens[activity] ?: return false
        when (id) {
            MENU_SWITCH -> activity.presentFragment(
                create(screen.dialogId, if (screen.kind == KIND_EDITED) KIND_DELETED else KIND_EDITED),
                true,
                true,
            )
            MENU_CLEAR -> confirmClear(activity, screen)
            else -> return false
        }
        return true
    }

    private fun confirmClear(activity: ChatActivity, screen: Screen) {
        val context = activity.parentActivity ?: return
        activity.showDialog(
            AlertDialog.Builder(context)
                .setTitle(LocaleController.getString(R.string.InuCacheClearAll))
                .setMessage(subtitle(activity))
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ ->
                    val done: (Boolean) -> Unit = { success ->
                        if (success) {
                            BulletinFactory.global()?.createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.InuCacheClearAllDone))?.show()
                            activity.finishFragment()
                        }
                    }
                    if (screen.kind == KIND_EDITED) {
                        ArchiveCache.clearEditHistory(screen.account, listOf(screen.dialogId), done)
                    } else {
                        ArchiveCache.clearCache(screen.account, listOf(screen.dialogId), deletedOnly = true, onDone = done)
                    }
                }
                .makeRed(AlertDialog.BUTTON_POSITIVE)
                .create()
        )
    }

    @JvmStatic
    fun attach(activity: ChatActivity, arguments: Bundle): Boolean {
        if (!arguments.containsKey(ARG_DIALOG)) return false
        val screen = Screen(activity.currentAccount, arguments.getLong(ARG_DIALOG), arguments.getInt(ARG_KIND), arguments.getInt(ARG_MSG))
        screens[activity] = screen
        return true
    }

    @JvmStatic
    fun onDestroyed(activity: ChatActivity) {
        screens.remove(activity)
    }

    @JvmStatic
    fun title(activity: ChatActivity): CharSequence {
        val screen = screens[activity] ?: return ""
        val controller = MessagesController.getInstance(screen.account)
        return when {
            screen.dialogId == 0L || screen.dialogId == UserConfig.getInstance(screen.account).clientUserId ->
                LocaleController.getString(R.string.SavedMessages)
            DialogObject.isEncryptedDialog(screen.dialogId) ->
                controller.getEncryptedChat(DialogObject.getEncryptedChatId(screen.dialogId))?.let { controller.getUser(it.user_id) }?.let { UserObject.getUserName(it) }
            screen.dialogId > 0 -> controller.getUser(screen.dialogId)?.let { UserObject.getUserName(it) }
            else -> controller.getChat(-screen.dialogId)?.title
        } ?: "ID ${screen.dialogId}"
    }

    @JvmStatic
    fun subtitle(activity: ChatActivity): CharSequence? {
        val screen = screens[activity] ?: return null
        return LocaleController.getString(if (screen.kind == KIND_EDITED) R.string.InuCacheEditsCategory else R.string.InuCacheDeletedCategory)
    }

    @JvmStatic
    fun applyAvatar(activity: ChatActivity, view: BackupImageView) {
        val screen = screens[activity] ?: return
        val controller = MessagesController.getInstance(screen.account)
        val drawable = AvatarDrawable()
        val self = screen.dialogId == 0L || screen.dialogId == UserConfig.getInstance(screen.account).clientUserId
        when {
            self -> {
                drawable.setAvatarType(AvatarDrawable.AVATAR_TYPE_SAVED)
                view.setImageDrawable(drawable)
            }
            DialogObject.isEncryptedDialog(screen.dialogId) ->
                controller.getEncryptedChat(DialogObject.getEncryptedChatId(screen.dialogId))?.let { controller.getUser(it.user_id) }
                    .let { drawable.setInfo(screen.account, it); view.setForUserOrChat(it, drawable) }
            screen.dialogId > 0 -> controller.getUser(screen.dialogId).let { drawable.setInfo(screen.account, it); view.setForUserOrChat(it, drawable) }
            else -> controller.getChat(-screen.dialogId).let { drawable.setInfo(screen.account, it); view.setForUserOrChat(it, drawable) }
        }
    }

    @JvmStatic
    fun showsAvatars(activity: ChatActivity): Boolean {
        val screen = screens[activity] ?: return false
        if (screen.dialogId >= 0) return false
        val chat = MessagesController.getInstance(screen.account).getChat(-screen.dialogId)
        return chat == null || !ChatObject.isChannelAndNotMegaGroup(chat)
    }

    @JvmStatic
    fun buttonText(activity: ChatActivity): CharSequence? {
        val screen = screens[activity] ?: return null
        if (MessagesController.getInstance(screen.account).dialogs_dict.get(screen.dialogId) == null) return null
        return LocaleController.getString(R.string.InuArchiveOpenChat)
    }

    @JvmStatic
    fun onButtonClick(activity: ChatActivity) {
        val screen = screens[activity] ?: return
        activity.presentFragment(ChatActivity(Bundle().apply {
            when {
                DialogObject.isEncryptedDialog(screen.dialogId) -> putInt("enc_id", DialogObject.getEncryptedChatId(screen.dialogId))
                screen.dialogId > 0 -> putLong("user_id", screen.dialogId)
                else -> putLong("chat_id", -screen.dialogId)
            }
        }))
    }

    // entiny: the screen has no peer, so only options that never send a message id survive
    private val MESSAGE_OPTIONS = setOf(
        ChatActivity.OPTION_COPY, ChatActivity.OPTION_SAVE_TO_GALLERY, ChatActivity.OPTION_SAVE_TO_GALLERY2,
        ChatActivity.OPTION_SAVE_TO_DOWNLOADS_OR_MUSIC, ChatActivity.OPTION_SHARE, ChatActivity.OPTION_ADD_TO_STICKERS_OR_MASKS,
        ChatActivity.OPTION_ADD_TO_GIFS, ChatActivity.OPTION_ADD_STICKER_TO_FAVORITES, ChatActivity.OPTION_DELETE_STICKER_FROM_FAVORITES,
        ChatActivity.OPTION_OPEN_PROFILE, ChatActivity.OPTION_TRANSLATE,
        ChatHelper.OPTION_TRANSLATE_REVERT, ChatHelper.OPTION_DETAILS, ChatHelper.OPTION_SHOW_JSON, ChatHelper.OPTION_SHOW_IN_CHAT,
        ChatHelper.OPTION_COPY_MEDIA, ChatHelper.OPTION_SAVE_STICKER_TO_DOWNLOADS, ChatHelper.OPTION_SAVE_VOICE_TO_DOWNLOADS,
    )

    @JvmStatic
    fun filterMessageMenu(activity: ChatActivity, selected: MessageObject, items: ArrayList<CharSequence>, options: ArrayList<Int>, icons: ArrayList<Int>) {
        for (idx in options.indices.reversed()) {
            if (options[idx] !in MESSAGE_OPTIONS) {
                items.removeAt(idx)
                options.removeAt(idx)
                icons.removeAt(idx)
            }
        }
        val screen = screens[activity] ?: return
        if (screen.kind == KIND_DELETED || screen.rowIds.containsKey(selected.id)) {
            items.add(LocaleController.getString(R.string.InuArchiveDeleteEntry))
            options.add(OPTION_DELETE_ENTRY)
            icons.add(R.drawable.msg_delete)
        }
    }

    @JvmStatic
    fun processMenuOption(activity: ChatActivity, option: Int, selected: MessageObject, group: MessageObject.GroupedMessages?): Boolean {
        if (option != OPTION_DELETE_ENTRY) return false
        val screen = screens[activity] ?: return true
        val reopen = Runnable {
            if (screens[activity] === screen) activity.presentFragment(create(screen.dialogId, screen.kind, screen.msgId), true, true)
        }
        if (screen.kind == KIND_DELETED) {
            val ids = group?.messages?.map { it.realId } ?: listOf(selected.realId)
            DeletedMessagesHelper.purge(screen.account, screen.dialogId, ids, reopen)
        } else {
            val rowId = screen.rowIds[selected.id] ?: return true
            EditHistoryHelper.deleteEditHistoryEntry(screen.account, screen.dialogId, selected.realId, rowId, reopen)
        }
        return true
    }

    @JvmStatic
    fun load(activity: ChatActivity, loadIndex: Int) {
        val screen = screens[activity] ?: return
        val before = screen.before
        val storage = MessagesStorage.getInstance(screen.account)
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(screen.account, screen.generation)) return@postRunnable
            val db = storage.database
            val page = try {
                when {
                    db == null || before == null -> Page(emptyList())
                    screen.kind == KIND_DELETED -> deletedPage(db, screen, before)
                    else -> editedPage(db, screen, before)
                }
            } catch (e: Throwable) {
                org.telegram.messenger.FileLog.e("Archive page load failed", e)
                Page(emptyList())
            }
            val originals = page.entries.mapNotNull { it.message }
            if (db != null) resolveReplies(db, screen.account, originals)
            val peers = loadPeers(storage, screen.account, originals + originals.mapNotNull { it.replyMessage }, page.entries.map { it.fromId } + screen.dialogId)
            AndroidUtilities.runOnUIThread {
                if (screens[activity] !== screen || !InuHooks.isCurrentSlot(screen.account, screen.generation) ||
                    !activity.inu_acceptsArchiveLoad(loadIndex)) return@runOnUIThread
                applyPeers(screen.account, peers)
                if (!screen.loaded) {
                    activity.avatarContainer?.let { header ->
                        header.setTitle(title(activity))
                        applyAvatar(activity, header.avatarImageView)
                    }
                }
                val objects = ArrayList<MessageObject>(page.entries.size)
                for (entry in page.entries) {
                    val message = buildMessage(screen.account, screen.dialogId, entry)
                    if (screen.kind == KIND_EDITED) {
                        message.realId = message.id
                        message.id = screen.nextId--
                        if (entry.rowId > 0) screen.rowIds[message.id] = entry.rowId
                    } else if (!entry.mediaPath.isNullOrBlank()) {
                        ArchiveCache.rememberDeletedMediaPath(screen.account, screen.dialogId, entry.originalMessageId, entry.mediaPath)
                    }
                    val obj = localMessageObject(screen.account, message)
                    if (screen.kind == KIND_EDITED) {
                        highlightChanges(obj, entry)
                        EditHistoryHelper.markAsHistoryPreview(obj)
                    }
                    objects.add(obj)
                }
                val loadType = if (screen.loaded) 0 else 2
                screen.loaded = true
                screen.before = page.next
                post(activity, screen, objects, loadType, loadIndex, olderEnd = page.next == null)
            }
        }
    }

    private class Page(val entries: List<EditEntry>, val next: PageKey? = null)

    private fun deletedPage(db: SQLiteDatabase, screen: Screen, before: PageKey): Page {
        val archived = ArchiveDatabase.read(screen.account) { ArchiveStore.deletedMessagesInDialog(it, screen.dialogId, before, PAGE_SIZE) }.orEmpty()
        val rows = ArchiveStore.withStoredMessages(db, screen.dialogId, archived)
        val next = if (rows.size == PAGE_SIZE) rows.last().let { PageKey(it.timestamp, it.originalMessageId.toLong()) } else null
        return Page(rows, next)
    }

    private fun editedPage(db: SQLiteDatabase, screen: Screen, before: PageKey): Page {
        val ids = if (screen.msgId != 0) listOf(screen.msgId) else {
            ArchiveDatabase.read(screen.account) { ArchiveStore.editMessageIds(it, screen.dialogId, before, PAGE_SIZE) }.orEmpty()
        }
        if (ids.isEmpty()) return Page(emptyList())
        val stored = ArchiveDatabase.read(screen.account) { ArchiveStore.loadEditHistory(it, screen.dialogId, ids) }.orEmpty()
        val live = try {
            ArchiveStore.loadMessagesForArchive(db, screen.account, screen.dialogId, ids)
        } catch (e: Throwable) {
            org.telegram.messenger.FileLog.e("Archive originals load failed", e)
            emptyMap()
        }
        val groups = stored.groupByTo(HashMap<Int, MutableList<EditEntry>>()) { it.originalMessageId }
        val versions = ArrayList<EditEntry>()
        val highlight = InuConfig.SHOW_EDIT_HISTORY_DIFF.value
        for (id in ids.asReversed()) {
            val entries = groups[id] ?: ArrayList()
            val current = live[id]
            val author = EditHistoryHelper.messageAuthor(screen.account, current)
            current?.let { liveEntry(screen.account, id, it) }?.let(entries::add)
            val shown = ArrayList<EditEntry>(entries.size)
            for (entry in entries) {
                if (shown.isNotEmpty() && EditHistoryHelper.change(shown.last(), entry) == EditHistoryHelper.Change.NONE) continue
                shown.add(if (entry.fromId == 0L && author != 0L) entry.copy(fromId = author) else entry)
            }
            if (highlight && shown.size > 1) appendWithDiff(shown, versions) else versions.addAll(shown)
        }
        versions.reverse()
        val next = if (ids.size == PAGE_SIZE) stored.firstOrNull()?.let { PageKey(it.timestamp, it.rowId) } else null
        return Page(versions, next)
    }

    private fun liveEntry(account: Int, msgId: Int, live: TLRPC.Message): EditEntry? {
        val media = live.media?.takeIf { it !is TLRPC.TL_messageMediaEmpty }
        if (live.message.isNullOrEmpty() && media == null) return null
        val date = if (live.edit_date > 0) live.edit_date else live.date
        return EditEntry(
            date.toLong(),
            live.message ?: "",
            null,
            live.entities?.let { ArrayList(it) },
            ArchiveStore.cloneMedia(media),
            originalMessageId = msgId,
            fromId = EditHistoryHelper.messageAuthor(account, live),
        )
    }

    private class AddedWord : TLRPC.TL_messageEntityUnderline()
    private class RemovedWord : TLRPC.TL_messageEntityStrike()

    private fun highlightChanges(obj: MessageObject, entry: EditEntry) {
        val caption = obj.caption
        val text = caption ?: obj.messageText ?: return
        if (!text.contentEquals(entry.text)) return
        var highlighted: SpannableString? = null
        for (entity in entry.entities.orEmpty()) {
            val key = when (entity) {
                is AddedWord -> Theme.key_windowBackgroundWhiteGreenText
                is RemovedWord -> Theme.key_text_RedRegular
                else -> continue
            }
            val span = BackgroundColorSpan(Theme.multAlpha(Theme.getColor(key), 0.32f))
            if (highlighted == null) highlighted = SpannableString(text)
            highlighted.setSpan(span, entity.offset, entity.offset + entity.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (highlighted == null) return
        if (caption != null) {
            obj.caption = highlighted
        } else {
            obj.messageText = highlighted
            obj.resetLayout()
        }
    }

    private fun appendWithDiff(shown: List<EditEntry>, versions: MutableList<EditEntry>) {
        var added = emptyList<IntRange>()
        var tokens: List<Pair<String, IntRange>>? = null
        for ((i, entry) in shown.withIndex()) {
            val next = shown.getOrNull(i + 1)?.text
            val diff = if (next == null || entry.text == next) null else {
                val before = tokens ?: tokenize(entry.text)
                tokens = tokenize(next)
                diffRanges(before, tokens)
            }
            versions.add(withDiff(entry, added, diff?.first.orEmpty()))
            added = diff?.second.orEmpty()
        }
    }

    private fun withDiff(entry: EditEntry, added: List<IntRange>, removed: List<IntRange>): EditEntry {
        if (added.isEmpty() && removed.isEmpty()) return entry
        val merged = ArrayList<TLRPC.MessageEntity>(entry.entities.orEmpty())
        for (r in added) merged.add(AddedWord().apply { offset = r.first; length = r.last - r.first + 1 })
        for (r in removed) merged.add(RemovedWord().apply { offset = r.first; length = r.last - r.first + 1 })
        return entry.copy(entities = merged)
    }

    private fun tokenize(text: String) = TOKEN.findAll(text).map { it.value to it.range }.toList()

    // entiny: word-level LCS, returns char ranges removed from old and added to new
    private fun diffRanges(
        before: List<Pair<String, IntRange>>,
        after: List<Pair<String, IntRange>>,
    ): Pair<List<IntRange>, List<IntRange>> {
        val common = minOf(before.size, after.size)
        var start = 0
        while (start < common && before[start].first == after[start].first) start++
        var tail = 0
        while (tail < common - start && before[before.lastIndex - tail].first == after[after.lastIndex - tail].first) tail++
        val a = before.subList(start, before.size - tail)
        val b = after.subList(start, after.size - tail)
        if (a.size.toLong() * b.size > DIFF_LIMIT) return emptyList<IntRange>() to emptyList()
        val dp = IntArray(b.size + 1)
        val remove = BitSet(a.size * b.size)
        for (i in a.indices.reversed()) {
            var diagonal = 0
            for (j in b.indices.reversed()) {
                val down = dp[j]
                when {
                    a[i].first == b[j].first -> dp[j] = diagonal + 1
                    down >= dp[j + 1] -> remove.set(i * b.size + j)
                    else -> dp[j] = dp[j + 1]
                }
                diagonal = down
            }
        }
        val removed = ArrayList<IntRange>()
        val added = ArrayList<IntRange>()
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            if (i < a.size && j < b.size && a[i].first == b[j].first) {
                i++
                j++
            } else if (j >= b.size || (i < a.size && remove[i * b.size + j])) {
                if (a[i].first.isNotBlank()) removed.add(a[i].second)
                i++
            } else {
                if (b[j].first.isNotBlank()) added.add(b[j].second)
                j++
            }
        }
        return removed to added
    }

    @JvmStatic
    fun reload(activity: ChatActivity, loadIndex: Int) {
        val screen = screens[activity] ?: return
        if (!InuHooks.isCurrentSlot(screen.account, screen.generation)) return
        screens[activity] = Screen(screen.account, screen.dialogId, screen.kind, screen.msgId)
        load(activity, loadIndex)
    }

    private fun post(activity: ChatActivity, screen: Screen, messages: ArrayList<MessageObject>, loadType: Int, loadIndex: Int, olderEnd: Boolean) {
        activity.inu_archiveEnds(olderEnd, true)
        NotificationCenter.getInstance(screen.account).postNotificationName(
            NotificationCenter.messagesDidLoad,
            0L, messages.size, messages, false, 0, 0, 0, 0, loadType, true,
            activity.classGuid, loadIndex, 0, 0, ChatActivity.inu_MODE_ARCHIVE,
        )
        activity.inu_archiveEnds(olderEnd, true)
    }

    // entiny: the screen has no peer, so per-message reactions and paid media checks would go out with an empty peer
    private fun localMessageObject(account: Int, message: TLRPC.Message): MessageObject =
        MessageObject(account, message, true, true).also {
            it.reactionsLastCheckTime = Long.MAX_VALUE / 2
            it.extendedMediaLastCheckTime = Long.MAX_VALUE / 2
        }

    internal fun buildMessage(account: Int, dialogId: Long, entry: EditEntry): TLRPC.Message {
        val controller = MessagesController.getInstance(account)
        val message = entry.message ?: TLRPC.TL_message().apply {
            id = entry.originalMessageId
            this.dialog_id = dialogId
            peer_id = controller.getPeer(dialogId)
            val senderId = entry.fromId.takeIf { it != 0L } ?: if (DialogObject.isUserDialog(dialogId)) dialogId else 0L
            if (senderId != 0L) from_id = controller.getPeer(senderId)
            out = senderId == UserConfig.getInstance(account).clientUserId
            message = entry.text
            entities = entry.entities ?: ArrayList()
            media = entry.media ?: TLRPC.TL_messageMediaEmpty()
            date = entry.timestamp.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        message.attachPath = entry.mediaPath ?: message.attachPath
        return message
    }

    internal fun resolveReplies(db: SQLiteDatabase, account: Int, messages: List<TLRPC.Message>) {
        val byDialog = HashMap<Long, HashSet<Int>>()
        for (m in messages) {
            val replyId = m.reply_to?.reply_to_msg_id ?: 0
            if (replyId != 0 && m.replyMessage == null) {
                byDialog.getOrPut(MessageObject.getReplyToDialogId(m)) { HashSet() }.add(replyId)
            }
        }
        val found = HashMap<Pair<Long, Int>, TLRPC.Message>()
        for ((did, ids) in byDialog) {
            try {
                for ((id, m) in ArchiveStore.loadMessagesForArchive(db, account, did, ids)) found[did to id] = m
            } catch (e: Throwable) {
                android.util.Log.d(TAG, "archive reply load failed", e)
            }
        }
        for (m in messages) {
            val replyId = m.reply_to?.reply_to_msg_id ?: 0
            if (replyId != 0 && m.replyMessage == null) m.replyMessage = found[MessageObject.getReplyToDialogId(m) to replyId]
        }
    }

    private class Peers(
        val users: ArrayList<TLRPC.User>,
        val chats: ArrayList<TLRPC.Chat>,
        val encrypted: TLRPC.EncryptedChat?,
    )

    private fun loadPeers(
        storage: MessagesStorage,
        account: Int,
        messages: Collection<TLRPC.Message>,
        peerIds: Collection<Long>,
    ): Peers {
        val controller = MessagesController.getInstance(account)
        val users = ArrayList<Long>()
        val chats = ArrayList<Long>()
        for (m in messages) MessagesStorage.addUsersAndChatsFromMessage(m, users, chats, null)
        var encrypted: TLRPC.EncryptedChat? = null
        for (id in peerIds) {
            when {
                DialogObject.isEncryptedDialog(id) -> {
                    val chatId = DialogObject.getEncryptedChatId(id)
                    val chat = controller.getEncryptedChat(chatId)
                        ?: runCatching { storage.getEncryptedChat(chatId.toLong()) }.getOrNull()?.also { encrypted = it }
                    chat?.user_id?.takeIf { it > 0 }?.let(users::add)
                }
                id > 0 -> users.add(id)
                id < 0 -> chats.add(-id)
            }
        }
        val userIds = users.filterTo(HashSet()) { it > 0 && controller.getUser(it) == null }
        val chatIds = chats.filterTo(HashSet()) { it > 0 && controller.getChat(it) == null }
        val loadedUsers = ArrayList<TLRPC.User>()
        val loadedChats = ArrayList<TLRPC.Chat>()
        try {
            if (userIds.isNotEmpty()) storage.getUsersInternal(userIds, loadedUsers)
            if (chatIds.isNotEmpty()) storage.getChatsInternal(chatIds.joinToString(","), loadedChats)
        } catch (e: Throwable) {
            android.util.Log.d(TAG, "archive peers load failed", e)
        }
        return Peers(loadedUsers, loadedChats, encrypted)
    }

    private fun applyPeers(account: Int, peers: Peers) {
        val controller = MessagesController.getInstance(account)
        peers.encrypted?.let { controller.putEncryptedChat(it, true) }
        if (peers.users.isNotEmpty()) controller.putUsers(peers.users, true)
        if (peers.chats.isNotEmpty()) controller.putChats(peers.chats, true)
    }
}
