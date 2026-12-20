package desu.inugram.helpers.archive

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.security.SelfDestructHelper
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.BulletinFactory

object EditHistoryHelper {
    private const val TAG = "EditHistoryHelper"
    private data class Pending(val account: Int, val generation: Long, val dialogId: Long, val msgId: Int, val date: Long)
    private val pending = HashSet<Pending>()

    internal fun invalidateSlot(account: Int) {
        synchronized(ArchiveCache.cacheLock) { pending.removeAll { it.account == account } }
    }

    // entiny: history preview objects avoid stamping history rows with current message's deleted state
    private val historyPreviewObjects: MutableSet<MessageObject> =
        java.util.Collections.newSetFromMap(java.util.WeakHashMap<MessageObject, Boolean>())

    data class EditEntry(
        val timestamp: Long,
        val text: String,
        val mediaPath: String? = null,
        val entities: ArrayList<TLRPC.MessageEntity>? = null,
        val media: TLRPC.MessageMedia? = null,
        val originalMessageId: Int = 0,
        val fromId: Long = 0L,
        val message: TLRPC.Message? = null,
        val rowId: Long = 0L,
    )

    @JvmStatic
    fun isSaveEditedEnabled(): Boolean = InuConfig.SAVE_EDITED_MESSAGES.value

    @JvmStatic
    fun isEdited(msg: MessageObject?): Boolean {
        val owner = msg?.messageOwner ?: return false
        return (owner.flags and TLRPC.MESSAGE_FLAG_EDITED) != 0 || owner.edit_date != 0
    }

    // entiny: a revision is identified by the date of that version, so every source of the same edit lands on one row
    private fun revisionOf(message: TLRPC.Message): EditEntry =
        EditEntry(revisionDate(message.edit_date, message.date), message.message ?: "", null, message.entities, message.media)

    private fun revisionDate(editDate: Int, date: Int): Long = (if (editDate != 0) editDate else date).toLong()

    // entiny: only the author of the message is knowable — the schema never tells who performed the edit
    @JvmStatic
    fun messageAuthor(account: Int, message: TLRPC.Message?): Long {
        if (message == null) return 0L
        val id = DialogObject.getPeerDialogId(message.from_id)
        if (id != 0L) return id
        return if (message.out) UserConfig.getInstance(account).clientUserId else 0L
    }

    @JvmStatic
    fun onStoredEdit(account: Int, oldMessage: TLRPC.Message?, newMessage: TLRPC.Message) {
        SelfDestructHelper.restoreViewOnceMedia(oldMessage, newMessage)
        if (!isSaveEditedEnabled()) return
        val dialogId = MessageObject.getDialogId(newMessage)
        val source = oldMessage ?: ArchiveCache.shadow(account, dialogId, newMessage.id)
        ArchiveCache.updateShadow(account, newMessage)
        val old = source?.let { revisionOf(it) }
        if (old == null || newMessage.edit_date <= old.timestamp) return
        val change = change(old, revisionOf(newMessage))
        if (change == Change.NONE) return
        record(account, dialogId, newMessage.id, old, source, change == Change.MEDIA, messageAuthor(account, newMessage))
    }

    // entiny: a history page overwrites stored rows without an edit update, so the old version is compared before stock replaces it
    @JvmStatic
    fun onStoredHistory(db: SQLiteDatabase, account: Int, dialogId: Long, messages: ArrayList<TLRPC.Message>) {
        val edits = isSaveEditedEnabled()
        if (!edits && !InuConfig.SAVE_VIEW_ONCE_MEDIA.value) return
        val candidates = messages.filter { (edits && it.edit_date != 0 && it.id > 0) || SelfDestructHelper.missingViewOnceMedia(it) }
        if (candidates.isEmpty()) return
        try {
            val stored = ArchiveStore.storedMessages(db, dialogId, candidates.map { it.id })
            for (message in candidates) onStoredEdit(account, stored[message.id] ?: continue, message)
        } catch (e: Throwable) {
            android.util.Log.d(TAG, "history edit check failed", e)
        }
    }

    @JvmStatic
    fun recordOwnEdit(account: Int, obj: MessageObject?, newText: String?, newEntities: ArrayList<TLRPC.MessageEntity>?, newMedia: TLRPC.MessageMedia?) {
        if (!isSaveEditedEnabled()) return
        val owner = obj?.messageOwner ?: return
        val old = revisionOf(owner)
        val edited = EditEntry(0L, newText ?: old.text, null, newEntities ?: owner.entities, newMedia ?: owner.media)
        if (change(old, edited) == Change.NONE) return
        record(account, obj.dialogId, obj.id, old, owner, false, messageAuthor(account, owner))
    }

    private fun record(account: Int, dialogId: Long, msgId: Int, revision: EditEntry, source: TLRPC.Message?, copyMedia: Boolean, authorId: Long) {
        if (!ArchiveScope.allows(account, dialogId, source, ArchiveScope.Kind.EDITED)) return
        if (revision.text.isEmpty() && !hasMedia(revision.media)) return
        val storage = MessagesStorage.getInstance(account) ?: return
        val generation = InuHooks.slotGeneration(account)
        val key = Pending(account, generation, dialogId, msgId, revision.timestamp)
        val kept = revision.copy(
            entities = revision.entities?.takeIf { it.isNotEmpty() }?.let { ArrayList(it) },
            media = ArchiveStore.cloneMedia(revision.media),
            fromId = authorId,
        )
        synchronized(ArchiveCache.cacheLock) {
            if (!InuHooks.isCurrentSlot(account, generation) || !pending.add(key)) return
        }
        val persist = Runnable {
            try {
                if (!InuHooks.isCurrentSlot(account, generation)) return@Runnable
                val db = storage.database ?: return@Runnable
                val rowId = ArchiveStore.saveEditHistory(db, dialogId, msgId, kept, copyMedia)
                synchronized(ArchiveCache.cacheLock) {
                    if (!InuHooks.isCurrentSlot(account, generation)) return@Runnable
                    ArchiveCache.rememberEdit(account, dialogId, msgId)
                }
                if (rowId <= 0L) return@Runnable
                val plan = ArchiveMediaHelper.planMediaCopy(account, source, ArchiveScope.Kind.EDITED) ?: return@Runnable
                ArchiveMediaHelper.copyThenStore(account, "e:$account:$rowId", plan.pin(), generation) { copyDb, copied ->
                    ArchiveMediaHelper.updateMediaPath(copyDb, "inu_edit_history", "rowid = $rowId", copied)
                }
            } catch (e: Throwable) {
                org.telegram.messenger.FileLog.e("Edit history save failed", e)
            } finally {
                synchronized(ArchiveCache.cacheLock) { pending.remove(key) }
            }
        }
        if (Thread.currentThread() === storage.storageQueue) persist.run() else storage.storageQueue.postRunnable(persist)
    }

    private fun hasMedia(media: TLRPC.MessageMedia?): Boolean = media != null && media !is TLRPC.TL_messageMediaEmpty

    internal enum class Change { NONE, CONTENT, MEDIA }

    internal fun change(a: EditEntry, b: EditEntry): Change {
        if (mediaKey(a) != mediaKey(b)) return Change.MEDIA
        if (a.text != b.text || (a.media?.ttl_seconds ?: 0) != (b.media?.ttl_seconds ?: 0) ||
            (a.media?.spoiler == true) != (b.media?.spoiler == true) ||
            (a.media as? TLRPC.TL_messageMediaWebPage)?.webpage?.url != (b.media as? TLRPC.TL_messageMediaWebPage)?.webpage?.url ||
            pollKey(a) != pollKey(b)
        ) return Change.CONTENT
        if (a.entities === b.entities || a.entities.isNullOrEmpty() && b.entities.isNullOrEmpty()) return Change.NONE
        val (formatA, emojiA) = splitEntities(a.entities)
        val (formatB, emojiB) = splitEntities(b.entities)
        return if (sameEntities(formatA, formatB) && sameEntities(emojiA, emojiB)) Change.NONE else Change.CONTENT
    }

    private fun splitEntities(entities: List<TLRPC.MessageEntity>?): Pair<List<TLRPC.MessageEntity>, List<TLRPC.MessageEntity>> =
        entities.orEmpty().partition { it !is TLRPC.TL_messageEntityCustomEmoji }

    private fun sameEntities(a: List<TLRPC.MessageEntity>, b: List<TLRPC.MessageEntity>): Boolean =
        a.size == b.size && a.indices.all { serialized(a[it]).contentEquals(serialized(b[it])) }

    // entiny: photo/document identity is the id, their file_reference/access_hash rotate on re-fetch
    private fun mediaKey(entry: EditEntry): String? {
        val media = entry.media
        return when {
            media == null || media is TLRPC.TL_messageMediaEmpty || media is TLRPC.TL_messageMediaWebPage -> entry.mediaPath?.let { "f$it" }
            media.photo != null -> "p${media.photo.id}"
            media.document != null -> "d${media.document.id}"
            else -> media.javaClass.simpleName
        }
    }

    private fun pollKey(entry: EditEntry): String? {
        val poll = (entry.media as? TLRPC.TL_messageMediaPoll)?.poll ?: return null
        return (poll.question?.text ?: "") + "\n" + poll.answers.joinToString("\n") { it.text?.text ?: "" }
    }

    private fun serialized(value: org.telegram.tgnet.TLObject): ByteArray {
        val size = value.objectSize
        val buffer = org.telegram.tgnet.NativeByteBuffer(size)
        return try {
            value.serializeToStream(buffer)
            buffer.position(0)
            buffer.readData(size, true)
        } finally {
            buffer.reuse()
        }
    }

    @JvmStatic
    @JvmOverloads
    fun deleteEditHistoryEntry(account: Int, dialogId: Long, msgId: Int, rowId: Long, onDone: Runnable? = null) {
        if (rowId <= 0L) return
        val generation = InuHooks.slotGeneration(account)
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            ArchiveStore.deleteEditHistoryRevision(db, dialogId, msgId, rowId)
            if (!ArchiveStore.hasEditHistory(db, dialogId, msgId)) {
                synchronized(ArchiveCache.cacheLock) {
                    if (InuHooks.isCurrentSlot(account, generation)) ArchiveCache.forgetEdit(account, dialogId, msgId)
                }
            }
            AndroidUtilities.runOnUIThread { if (InuHooks.isCurrentSlot(account, generation)) onDone?.run() }
        }
    }

    @JvmStatic
    fun hasEditHistory(account: Int, dialogId: Long, msgId: Int): Boolean {
        if (!isSaveEditedEnabled()) return false
        ArchiveCache.ensureAccountLoaded(account)
        if (!InuHooks.isSlotReady(account)) return false
        return synchronized(ArchiveCache.cacheLock) {
            if (!InuHooks.isSlotReady(account)) return@synchronized false
            ArchiveCache.hasEdit(account, dialogId, msgId) || pending.any {
                it.account == account && it.dialogId == dialogId && it.msgId == msgId && InuHooks.isCurrentSlot(account, it.generation)
            }
        }
    }

    @JvmStatic
    fun markAsHistoryPreview(msg: MessageObject) {
        synchronized(historyPreviewObjects) { historyPreviewObjects.add(msg) }
    }

    @JvmStatic
    fun isHistoryPreview(msg: MessageObject?): Boolean {
        if (msg == null) return false
        return synchronized(historyPreviewObjects) { historyPreviewObjects.contains(msg) }
    }

    @JvmStatic
    fun showEditHistoryDialog(context: android.content.Context?, activity: org.telegram.ui.ChatActivity?, msgObj: MessageObject) {
        if (context == null || !isSaveEditedEnabled()) return
        if (!hasEditHistory(msgObj.currentAccount, msgObj.getDialogId(), msgObj.id) && !isEdited(msgObj)) {
            val bulletinFactory = if (activity != null) BulletinFactory.of(activity) else BulletinFactory.global()
            bulletinFactory?.createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuNoEditHistory))?.show()
            return
        }
        val frag = ArchiveChatHistory.create(msgObj.getDialogId(), ArchiveChatHistory.KIND_EDITED, msgObj.id)
        if (activity != null) {
            activity.presentFragment(frag)
        } else if (context is org.telegram.ui.LaunchActivity) {
            context.actionBarLayout?.presentFragment(frag)
        }
    }
}
