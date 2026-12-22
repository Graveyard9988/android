package desu.inugram.helpers.archive

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.exec
import desu.inugram.helpers.readList
import desu.inugram.helpers.savepoint
import desu.inugram.helpers.sqlIdBatches
import java.io.File
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.SQLite.SQLiteException
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.BulletinFactory

object DeletedMessagesHelper {
    @JvmStatic
    fun isSaveDeletedEnabled(): Boolean = InuConfig.SAVE_DELETED_MESSAGES.value

    @JvmStatic
    @JvmOverloads
    fun shouldSaveForDialog(account: Int, dialogId: Long, message: TLRPC.Message? = null): Boolean {
        if (!isSaveDeletedEnabled()) return false
        if (DialogObject.isEncryptedDialog(dialogId) && InuConfig.SAVE_SELF_DESTRUCT_TEXT.value) return true
        return ArchiveScope.allows(account, dialogId, message)
    }

    // entiny: secret chats number their messages with non-positive ids
    private fun hasValidId(dialogId: Long, msgId: Int): Boolean =
        msgId > 0 || (msgId != 0 && DialogObject.isEncryptedDialog(dialogId))

    @JvmStatic
    fun shouldArchive(account: Int, dialogId: Long, message: TLRPC.Message?): Boolean {
        if (message == null || !hasValidId(dialogId, message.id)) return false
        if (BurnHelper.isBurned(account, dialogId, message.id)) return hasPreservableData(message.message, message)
        if (!isSaveDeletedEnabled()) return false
        if (!hasPreservableData(message.message, message)) return false
        if (!shouldSaveForDialog(account, dialogId, message)) return false
        if (message.out && !InuConfig.SAVE_DELETED_OWN.value) return false
        return true
    }

    private fun keepInChat(account: Int, dialogId: Long, message: TLRPC.Message?, userInitiated: Boolean, remoteSecretDelete: Boolean = false): Boolean {
        if (message == null || !hasValidId(dialogId, message.id) || userInitiated) return false
        if (message.action != null && message.action !is TLRPC.TL_messageActionEmpty) return false
        if (InuConfig.SKIP_DELETED_BOT_MESSAGES.value && isFromBot(account, dialogId, message)) return false
        val media = message.media
        val secret = DialogObject.isEncryptedDialog(dialogId)
        if ((media?.ttl_seconds ?: 0) != 0 || (secret && message.ttl > 0)) {
            if (!remoteSecretDelete || !secret || !isSaveDeletedEnabled()) return false
            val keepTimed = if (media == null || media is TLRPC.TL_messageMediaEmpty) {
                InuConfig.SAVE_SELF_DESTRUCT_TEXT.value
            } else {
                InuConfig.SAVE_SELF_DESTRUCT_MEDIA.value
            }
            if (!keepTimed) return false
        }
        return shouldArchive(account, dialogId, message)
    }

    private fun isFromBot(account: Int, dialogId: Long, message: TLRPC.Message): Boolean {
        val sender = message.from_id?.user_id ?: if (!message.out && DialogObject.isUserDialog(dialogId)) dialogId else 0L
        return sender > 0 && MessagesController.getInstance(account).getUser(sender)?.bot == true
    }

    // entiny: with save-deleted on the row stays in messages_v2; this decision keeps or drops it
    @JvmStatic
    fun filterInChat(account: Int, dialogId: Long, ids: ArrayList<Int>, userInitiated: Boolean, remoteSecretDelete: Boolean, lookup: (Int) -> MessageObject?): ArrayList<Int>? {
        if (ids.isEmpty() || !userInitiated && !isSaveDeletedEnabled() && !BurnHelper.anyBurned(account, dialogId, ids)) return null
        if (userInitiated) {
            synchronized(ArchiveCache.cacheLock) { for (id in ids) { ArchiveCache.forgetKept(account, dialogId, id); BurnHelper.forget(account, dialogId, id) } }
            return null
        }
        ArchiveCache.ensureAccountLoaded(account)
        val now = System.currentTimeMillis() / 1000L
        var keptAny = false
        val result = ArrayList<Int>(ids.size)
        for (id in ids) {
            val owner = lookup(id)?.messageOwner
            if (keepInChat(account, dialogId, owner, false, remoteSecretDelete)) {
                ArchiveCache.rememberKept(account, dialogId, id, now)
                if (owner != null && DialogObject.isEncryptedDialog(dialogId)) {
                    owner.ttl = 0
                    owner.destroyTime = 0
                    owner.destroyTimeMillis = 0
                }
                keptAny = true
                continue
            }
            result.add(id)
        }
        return if (keptAny) result else null
    }

    @JvmStatic
    fun isKept(account: Int, dialogId: Long, msgId: Int): Boolean {
        if (BurnHelper.isBurned(account, dialogId, msgId)) return true
        if (!isSaveDeletedEnabled() && !InuConfig.SAVE_TIMED_MESSAGES.value && !InuConfig.SAVE_SELF_DESTRUCT_TEXT.value) return false
        ArchiveCache.ensureAccountLoaded(account)
        return ArchiveCache.isKept(account, dialogId, msgId)
    }

    @Volatile
    private var previewObjects = emptyList<java.lang.ref.WeakReference<MessageObject>>()

    @JvmStatic
    @Synchronized
    fun markAsPreview(msg: MessageObject) {
        previewObjects = previewObjects.filter { it.get()?.let { preview -> preview !== msg } == true } +
            java.lang.ref.WeakReference(msg)
    }

    @JvmStatic
    fun isKept(msg: MessageObject?): Boolean {
        if (msg == null) return false
        val previews = previewObjects
        for (i in previews.indices) {
            if (previews[i].get() === msg) return true
        }
        if (BurnHelper.isBurned(msg.currentAccount, msg.getDialogId(), msg.id)) return true
        if (!isSaveDeletedEnabled()) return false
        if (EditHistoryHelper.isHistoryPreview(msg)) return false
        return isKept(msg.currentAccount, msg.getDialogId(), msg.id)
    }

    private fun archiveMessage(db: SQLiteDatabase, account: Int, dialogId: Long, message: TLRPC.Message?): Boolean {
        if (!shouldArchive(account, dialogId, message)) return false
        persist(db, account, dialogId, message!!.id, archiveText(message.message, message), message.date, message)
        return true
    }

    private fun tryArchive(db: SQLiteDatabase, account: Int, dialogId: Long, message: TLRPC.Message) {
        runCatching { archiveMessage(db, account, dialogId, message) }.onFailure { FileLog.e("Deleted message was not archived", it) }
    }

    // entiny: a message the archive could not take stays in the chat, unless the user deleted it
    private inline fun archiveOrKeep(
        account: Int, dialogId: Long, message: TLRPC.Message, userInitiated: Boolean, keep: () -> Unit, archive: () -> Boolean,
    ): Boolean = try {
        archive()
    } catch (e: Throwable) {
        if (!isSaveDeletedEnabled()) throw e
        FileLog.e("Deleted message was not archived", e)
        val wanted = !userInitiated && runCatching { shouldArchive(account, dialogId, message) }.getOrDefault(true)
        if (wanted) {
            keep()
            ArchiveCache.rememberKept(account, dialogId, message.id, System.currentTimeMillis() / 1000L)
        }
        wanted
    }

    // entiny: one unreadable row must not leave the rest of a deleted batch unarchived
    @JvmStatic
    fun skipBroken(error: Exception) {
        if (!isSaveDeletedEnabled()) throw error
        FileLog.e("Deleted message was skipped", error)
    }

    // entiny: the other side wiped a secret chat; queued before stock drops its rows and files, which never pass onStorageDelete
    @JvmStatic
    fun archiveSecretChat(account: Int, dialogId: Long) {
        if (!isSaveDeletedEnabled()) return
        val generation = InuHooks.slotGeneration(account)
        val storage = MessagesStorage.getInstance(account)
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            try {
                val ids = db.readList("SELECT mid FROM messages_v2 WHERE uid = ?", dialogId) { it.intValue(0) }
                for (batch in ids.sqlIdBatches()) {
                    for (message in ArchiveStore.storedMessages(db, dialogId, batch).values) tryArchive(db, account, dialogId, message)
                }
            } catch (e: Throwable) {
                FileLog.e("Secret chat was not archived", e)
            }
        }
    }

    @JvmStatic
    fun staleChannelIds(db: SQLiteDatabase, dialogId: Long, topId: Int): ArrayList<Int> {
        val ids = ArrayList<Int>()
        val cursor = db.queryFinalized(
            "SELECT m.mid FROM messages_v2 m WHERE m.uid = ? AND m.mid > ? AND NOT EXISTS " +
                "(SELECT 1 FROM inu_deleted_messages d WHERE d.dialog_id = m.uid AND d.msg_id = m.mid)",
            dialogId, topId,
        )
        try {
            while (cursor.next()) ids.add(cursor.intValue(0))
        } finally {
            cursor.dispose()
        }
        return ids
    }

    @JvmStatic
    fun restoreMissingMessages(storage: MessagesStorage, db: SQLiteDatabase, account: Int, dialogId: Long, ids: ArrayList<Int>, userInitiated: Boolean) {
        if (ids.isEmpty() || !isSaveDeletedEnabled()) return
        val existing = HashSet<Int>()
        for (batch in ids.sqlIdBatches()) {
            val cursor = if (dialogId != 0L) {
                db.queryFinalized("SELECT mid FROM messages_v2 WHERE uid = ? AND mid IN (${batch.joinToString(",") { "?" }})", dialogId, *batch.toTypedArray())
            } else {
                db.queryFinalized("SELECT mid FROM messages_v2 WHERE mid IN (${batch.joinToString(",") { "?" }}) AND is_channel = 0", *batch.toTypedArray())
            }
            try {
                while (cursor.next()) existing.add(cursor.intValue(0))
            } finally {
                cursor.dispose()
            }
        }
        val restored = ArrayList<TLRPC.Message>()
        val missingFromNews = ArrayList<Int>()
        for (id in ids) {
            if (id in existing) continue
            val message = ArchiveCache.messageSnapshot(account, dialogId, id)
            if (message == null) {
                if (!userInitiated && id > 0 && DialogObject.isChatDialog(dialogId)) missingFromNews.add(id)
                continue
            }
            val did = if (dialogId != 0L) dialogId else MessageObject.getDialogId(message)
            if (did == 0L) continue
            if (keepInChat(account, did, message, userInitiated)) {
                restored.add(message)
            } else {
                tryArchive(db, account, did, message)
            }
        }
        if (restored.isNotEmpty()) storage.putMessages(restored, true, false, false, 0, 0, 0)
        val cachedNews = try {
            ArchiveStore.cachedNewsMessages(db, dialogId, missingFromNews)
        } catch (error: SQLiteException) {
            FileLog.e(error)
            return
        }
        for (message in cachedNews.values) {
            tryArchive(db, account, dialogId, message)
        }
    }

    // entiny: a message that arrived while the process was dead exists only as a push row; queued before the notification cleanup erases it
    @JvmStatic
    fun rescuePushMessages(account: Int, dialogId: Long, ids: ArrayList<Int>) {
        if (ids.isEmpty() || dialogId == 0L || !isSaveDeletedEnabled()) return
        val storage = MessagesStorage.getInstance(account) ?: return
        val copy = ArrayList(ids)
        storage.storageQueue.postRunnable { rescueFromPushRows(storage, account, dialogId, copy) }
    }

    private fun rescueFromPushRows(storage: MessagesStorage, account: Int, dialogId: Long, ids: ArrayList<Int>) {
        val db = storage.database ?: return
        try {
            for (batch in ids.sqlIdBatches()) {
                val joined = batch.joinToString(",") { "?" }
                val inChat = HashSet<Int>()
                db.queryFinalized("SELECT mid FROM messages_v2 WHERE uid = ? AND mid IN ($joined)", dialogId, *batch.toTypedArray()).let { c ->
                    try { while (c.next()) inChat.add(c.intValue(0)) } finally { c.dispose() }
                }
                val cursor = db.queryFinalized("SELECT data, mid, date FROM unread_push_messages WHERE uid = ? AND mid IN ($joined) AND is_reaction = 0", dialogId, *batch.toTypedArray())
                try {
                    while (cursor.next()) {
                        val mid = cursor.intValue(1)
                        if (mid in inChat) continue
                        val data = cursor.byteBufferValue(0) ?: continue
                        val message = try { TLRPC.Message.TLdeserialize(data, data.readInt32(false), false) } finally { data.reuse() } ?: continue
                        if (message.action != null && message.action !is TLRPC.TL_messageActionEmpty) continue
                        message.id = mid
                        message.date = cursor.intValue(2)
                        message.dialog_id = dialogId
                        if (message.from_id == null && DialogObject.isUserDialog(dialogId)) {
                            message.from_id = TLRPC.TL_peerUser().also { it.user_id = dialogId }
                        }
                        tryArchive(db, account, dialogId, message)
                    }
                } finally {
                    cursor.dispose()
                }
            }
        } catch (e: Throwable) {
            android.util.Log.d("DeletedMessagesHelper", "push rescue failed", e)
        }
    }

    // entiny: storage decides on the deletion; the row survives unless it was already kept once
    @JvmStatic
    fun onStorageDelete(db: SQLiteDatabase, account: Int, dialogId: Long, message: TLRPC.Message, userInitiated: Boolean, remoteSecretDelete: Boolean, kept: androidx.collection.LongSparseArray<ArrayList<Int>>): Boolean {
        val keep = { (kept.get(dialogId) ?: ArrayList<Int>().also { kept.put(dialogId, it) }).add(message.id); Unit }
        return archiveOrKeep(account, dialogId, message, userInitiated, keep) {
            val was = ArchiveStore.isDeletedMessageArchived(db, dialogId, message.id)
            if (was && userInitiated) {
                ArchiveStore.deleteDeletedMessageEntries(db, dialogId, listOf(message.id))
                ArchiveCache.forgetKept(account, dialogId, message.id)
                KeptMedia.releaseSoon(account, InuHooks.slotGeneration(account))
                return false
            }
            val archived = was || archiveMessage(db, account, dialogId, message)
            if (keepInChat(account, dialogId, message, userInitiated, remoteSecretDelete)) {
                keep()
                if (remoteSecretDelete && DialogObject.isEncryptedDialog(dialogId) && (message.ttl > 0 || (message.media?.ttl_seconds ?: 0) != 0)) {
                    clearStoredTimer(db, dialogId, message)
                }
            }
            archived
        }
    }

    @JvmStatic
    fun onHistoryCleared(db: SQLiteDatabase, account: Int, dialogId: Long, message: TLRPC.Message, kept: ArrayList<Int>): Boolean {
        val keep = { kept.add(message.id); Unit }
        return archiveOrKeep(account, dialogId, message, false, keep) {
            val archived = archiveMessage(db, account, dialogId, message)
            if (archived && keepInChat(account, dialogId, message, false)) keep()
            archived
        }
    }

    // entiny: secret chats load ttl from the serialized message, while read tasks use the column
    private fun clearStoredTimer(db: SQLiteDatabase, dialogId: Long, message: TLRPC.Message) = db.savepoint {
        val update = db.executeFast("UPDATE messages_v2 SET ttl = 0, data = ? WHERE uid = ? AND mid = ?")
        try {
            message.ttl = 0
            update.bindTlObject(1, message)
            update.bindLong(2, dialogId)
            update.bindInteger(3, message.id)
            update.step()
        } finally {
            update.dispose()
        }
        db.exec("DELETE FROM enc_tasks_v4 WHERE uid = ? AND mid = ?", dialogId, message.id)
    }

    @JvmStatic
    fun idsToDelete(ids: String, messages: ArrayList<Int>, kept: ArrayList<Int>?): String {
        if (kept.isNullOrEmpty()) return ids
        val keptIds = if (kept.size < 8) kept else kept.toHashSet()
        val rest = messages.filter { it !in keptIds }
        return if (rest.isEmpty()) "0" else rest.joinToString(",")
    }

    // entiny: timed, self-destructing and view-once messages are saved to the archive without staying in the chat
    @JvmStatic
    @JvmOverloads
    fun markDeleted(account: Int, dialogId: Long, msgId: Int, obj: MessageObject?, date: Int, force: Boolean = false) {
        if (!hasValidId(dialogId, msgId) || dialogId == 0L) return
        val message = obj?.messageOwner ?: return
        val storage = MessagesStorage.getInstance(account) ?: return
        val run = Runnable {
            val db = storage.database ?: return@Runnable
            if (!force && !shouldSaveForDialog(account, dialogId)) return@Runnable
            persist(db, account, dialogId, msgId, archiveText(message.message, message), if (date > 0) date else message.date, message)
        }
        if (Thread.currentThread() === storage.storageQueue) run.run() else storage.storageQueue.postRunnable(run)
    }

    private fun persist(db: SQLiteDatabase, account: Int, dialogId: Long, msgId: Int, text: String, date: Int, message: TLRPC.Message) {
        if (!hasPreservableData(text, message)) return
        val fromId = message.from_id?.let { DialogObject.getPeerDialogId(it) } ?: 0L
        val deletedAt = (System.currentTimeMillis() / 1000L).toInt()
        val storedPath = ArchiveStore.deletedMessageMediaPath(db, dialogId, msgId)
        val savedPath = storedPath?.takeIf { ArchiveMediaHelper.isUsable(File(it), message) }
        val staleMedia = storedPath != null && savedPath == null
        val hasMedia = hasArchivableMedia(message)
        db.savepoint {
            if (staleMedia) ArchiveStore.clearDeletedMessageMediaPath(db, dialogId, msgId)
            ArchiveStore.saveDeletedMessage(db, dialogId, msgId, fromId, text, date, deletedAt, savedPath, message)
            if (hasMedia) KeptMedia.protect(account, db, dialogId, msgId, message)
            if (hasMedia && savedPath == null) ArchiveStore.putMediaTask(db, dialogId, msgId)
        }
        if (staleMedia) ArchiveCache.forgetDeletedMediaPath(account, dialogId, msgId)
        ArchiveCache.rememberKept(account, dialogId, msgId, deletedAt.toLong())
        if (savedPath != null) {
            ArchiveCache.rememberDeletedMediaPath(account, dialogId, msgId, savedPath)
        } else if (hasMedia) {
            // entiny: the text is already archived, and the task row brings the attachment back after a restart
            runCatching { saveMedia(account, dialogId, msgId, message) }.onFailure { FileLog.e("Archive media save failed", it) }
        }
    }

    private fun hasArchivableMedia(message: TLRPC.Message): Boolean {
        val media = MessageObject.getMedia(message) ?: return false
        return InuConfig.ARCHIVE_MEDIA_ENABLED.value && media !is TLRPC.TL_messageMediaEmpty && media !is TLRPC.TL_messageMediaWebPage
    }

    // entiny: the task row is the intent to archive this attachment; it goes away on success, on a final no, or with the archive row
    private fun saveMedia(account: Int, dialogId: Long, msgId: Int, message: TLRPC.Message, generation: Long = InuHooks.slotGeneration(account), mayFetch: Boolean = true) {
        if (!InuHooks.isCurrentSlot(account, generation)) return
        val key = "d:$account:$dialogId:$msgId"
        val store = { copyDb: SQLiteDatabase, copied: String ->
            val stored = ArchiveStore.hasMediaTask(copyDb, dialogId, msgId) && ArchiveMediaHelper.updateMediaPath(copyDb, "inu_deleted_messages", "dialog_id = $dialogId AND msg_id = $msgId", copied)
            if (stored) {
                ArchiveStore.deleteMediaTask(copyDb, dialogId, msgId)
                synchronized(ArchiveCache.cacheLock) {
                    if (InuHooks.isCurrentSlot(account, generation)) ArchiveCache.rememberDeletedMediaPath(account, dialogId, msgId, copied)
                }
                val file = File(copied)
                if (ArchiveMediaHelper.isTelegramMediaFile(file)) {
                    KeptMedia.recordPath(account, copyDb, dialogId, msgId, file)
                } else {
                    ArchiveStore.deleteKeptMedia(copyDb, dialogId, msgId)
                    KeptMedia.releaseSoon(account, generation)
                }
            }
            stored
        }
        val mediaCopy = ArchiveMediaHelper.planMediaCopy(account, message, ArchiveScope.Kind.DELETED)
        if (mediaCopy != null) {
            ArchiveMediaHelper.keepOrCopy(account, key, mediaCopy, generation, store)
        } else if (!mayFetch || !ArchiveMediaHelper.fetchThenStore(account, key, message, store, generation)) {
            ArchiveMediaHelper.dropTask(account, generation, dialogId, msgId)
        }
    }

    private const val MAX_MEDIA_ATTEMPTS = 3

    // entiny: runs on the storage queue after startup; only work that was started and not finished comes back
    @JvmStatic
    fun resumePendingMedia(account: Int, db: SQLiteDatabase) =
        resumePendingMedia(account, db, InuHooks.slotGeneration(account))

    internal fun resumePendingMedia(account: Int, db: SQLiteDatabase, generation: Long, after: Long = 0L) {
        if (!isSaveDeletedEnabled() || !InuHooks.isCurrentSlot(account, generation)) return
        val tasks = runCatching { ArchiveStore.loadMediaTasks(db, MEDIA_TASK_PAGE, after) }.getOrElse { return }
        for (task in tasks) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            val message = task.message
            if (message == null || !hasArchivableMedia(message) ||
                task.mediaPath?.let { ArchiveMediaHelper.isUsable(File(it), message) } == true
            ) {
                if (ArchiveStore.skipMediaTask(db, task.dialogId, task.msgId)) KeptMedia.releaseSoon(account, generation)
                continue
            }
            message.id = task.msgId
            message.dialog_id = task.dialogId
            saveMedia(account, task.dialogId, task.msgId, message, generation, task.attempts < MAX_MEDIA_ATTEMPTS)
        }
        if (tasks.size < MEDIA_TASK_PAGE) return
        val last = tasks.last().rowId
        ArchiveMediaHelper.afterMediaBatch(account, generation) {
            val storage = MessagesStorage.getInstance(account)
            storage.storageQueue.postRunnable {
                if (storage.database === db) resumePendingMedia(account, db, generation, last)
            }
        }
    }

    private const val MEDIA_TASK_PAGE = 100

    @JvmStatic
    fun purge(account: Int, dialogId: Long, msgIds: List<Int>, onDone: Runnable? = null) {
        if (msgIds.isEmpty()) return
        val generation = InuHooks.slotGeneration(account)
        val storage = MessagesStorage.getInstance(account) ?: return
        synchronized(ArchiveCache.cacheLock) {
            for (msgId in msgIds) ArchiveCache.forgetKept(account, dialogId, msgId)
        }
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            purgeInStorage(account, storage, db, dialogId, msgIds, generation)
            AndroidUtilities.runOnUIThread { if (InuHooks.isCurrentSlot(account, generation)) onDone?.run() }
        }
    }

    @JvmStatic
    fun purgeInStorage(account: Int, storage: MessagesStorage, db: SQLiteDatabase, dialogId: Long, msgIds: List<Int>) =
        purgeInStorage(account, storage, db, dialogId, msgIds, InuHooks.slotGeneration(account))

    internal fun purgeInStorage(account: Int, storage: MessagesStorage, db: SQLiteDatabase, dialogId: Long, msgIds: List<Int>, generation: Long, releaseMedia: Boolean = true) {
        if (msgIds.isEmpty() || !InuHooks.isCurrentSlot(account, generation)) return
        ArchiveStore.deleteDeletedMessageEntries(db, dialogId, msgIds)
        if (releaseMedia) KeptMedia.release(account, db)
        ArchiveStore.deleteSavedMessages(db, dialogId, msgIds)
        if (!InuHooks.isCurrentSlot(account, generation)) return
        synchronized(ArchiveCache.cacheLock) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            for (msgId in msgIds) {
                ArchiveCache.forgetKept(account, dialogId, msgId)
            }
        }
        val channelId = ArchiveCache.getChannelId(account, dialogId)
        storage.updateDialogsWithDeletedMessages(dialogId, channelId, ArrayList(msgIds), null)
        AndroidUtilities.runOnUIThread {
            if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
            val controller = MessagesController.getInstance(account)
            val idSet = msgIds.toHashSet()
            for (msgId in msgIds) {
                if (controller.dialogMessagesByIds.get(msgId)?.dialogId == dialogId) controller.dialogMessagesByIds.remove(msgId)
            }
            controller.dialogMessage.get(dialogId)?.removeAll { it != null && it.id in idSet }
            org.telegram.messenger.NotificationCenter.getInstance(account).postNotificationName(
                org.telegram.messenger.NotificationCenter.messagesDeleted,
                ArrayList(msgIds), channelId, false, false, false, 0, null, true
            )
        }
    }

    internal fun archiveText(text: String?, message: TLRPC.Message?): String {
        if (!text.isNullOrBlank()) return text
        return mediaLabel(message?.media)
    }

    internal fun mediaLabel(media: TLRPC.MessageMedia?): String {
        if (media == null) return ""
        val res = when (media) {
            is TLRPC.TL_messageMediaPoll -> return "📊 " + (media.poll?.question?.text ?: LocaleController.getString(R.string.Poll))
            is TLRPC.TL_messageMediaPhoto -> R.string.AttachPhoto
            is TLRPC.TL_messageMediaGeo, is TLRPC.TL_messageMediaVenue -> R.string.AttachLocation
            is TLRPC.TL_messageMediaGeoLive -> R.string.AttachLiveLocation
            is TLRPC.TL_messageMediaContact -> R.string.AttachContact
            is TLRPC.TL_messageMediaDocument -> {
                val doc = media.document
                when {
                    doc == null -> R.string.AttachDocument
                    MessageObject.isStickerDocument(doc) -> R.string.AttachSticker
                    MessageObject.isRoundVideoDocument(doc) -> R.string.AttachRound
                    MessageObject.isVoiceDocument(doc) -> R.string.AttachAudio
                    MessageObject.isGifDocument(doc) -> R.string.AttachGif
                    MessageObject.isVideoDocument(doc) -> R.string.AttachVideo
                    MessageObject.isMusicDocument(doc) -> R.string.AttachMusic
                    else -> R.string.AttachDocument
                }
            }
            else -> return ""
        }
        return LocaleController.getString(res)
    }

    private fun hasPreservableData(text: String?, message: TLRPC.Message?): Boolean {
        if (!text.isNullOrBlank()) return true
        val media = message?.media ?: return false
        return media !is TLRPC.TL_messageMediaEmpty
    }

    @JvmStatic
    fun getDeletedDate(account: Int, dialogId: Long, msgId: Int): Long {
        ArchiveCache.ensureAccountLoaded(account)
        return ArchiveCache.deletedDate(account, dialogId, msgId)
    }

    @JvmStatic
    fun showDeletionTimeBulletin(context: android.content.Context?, activity: org.telegram.ui.ChatActivity?, msg: MessageObject) {
        if (context == null) return
        val date = getDeletedDate(msg.currentAccount, msg.dialogId, msg.id)
        val text = if (date > 0) {
            LocaleController.formatString(R.string.InuDeletedAt, LocaleController.formatDateAudio(date, true))
        } else {
            LocaleController.getString(R.string.InuSaveDeletedMessages)
        }
        val bulletinFactory = if (activity != null) BulletinFactory.of(activity) else BulletinFactory.global()
        bulletinFactory?.createSimpleBulletin(R.raw.ic_delete, text)?.show()
    }
}
