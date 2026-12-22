package desu.inugram.helpers.archive

import android.util.SparseBooleanArray
import android.util.SparseLongArray
import androidx.collection.LongSparseArray
import desu.inugram.InuHooks
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import java.util.concurrent.atomic.AtomicLongArray
import org.telegram.messenger.DispatchQueue2
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.messenger.MessagesStorage
import org.telegram.tgnet.TLRPC

object ArchiveCache {
    private const val TAG = "ArchiveCache"

    internal val cacheLock = Any()
    private val loadedAccounts = HashSet<Int>()
    private val loadingAccounts = HashMap<Int, IndexLoad>()
    private val deletedMessageIds = LongSparseArray<LongSparseArray<SparseLongArray>>()
    private val editHistoryIds = LongSparseArray<LongSparseArray<SparseBooleanArray>>()
    private val deletedMessageMediaPaths = LongSparseArray<LongSparseArray<LongSparseArray<String>>>()

    private inline fun <T : Any> LongSparseArray<T>.getOrCreate(key: Long, create: () -> T): T =
        get(key) ?: create().also { put(key, it) }

    internal fun mediaPath(account: Int, dialogId: Long, msgId: Int): String? = synchronized(cacheLock) {
        deletedMessageMediaPaths.get(account.toLong())?.get(dialogId)?.get(msgId.toLong())
    }

    internal fun rememberDeletedMediaPath(account: Int, dialogId: Long, msgId: Int, path: String) = synchronized(cacheLock) {
        deletedMessageMediaPaths.getOrCreate(account.toLong()) { LongSparseArray() }
            .getOrCreate(dialogId) { LongSparseArray() }.put(msgId.toLong(), path)
    }

    internal fun forgetDeletedMediaPath(account: Int, dialogId: Long, msgId: Int) = synchronized(cacheLock) {
        deletedMessageMediaPaths.get(account.toLong())?.get(dialogId)?.remove(msgId.toLong())
    }

    internal fun rememberKept(account: Int, dialogId: Long, msgId: Int, date: Long) = synchronized(cacheLock) {
        val ids = deletedMessageIds.getOrCreate(account.toLong()) { LongSparseArray() }.getOrCreate(dialogId) { SparseLongArray() }
        val old = ids.get(msgId)
        ids.append(msgId, if (old > 0 && (date <= 0 || old < date)) old else date)
    }

    internal fun forgetKept(account: Int, dialogId: Long, msgId: Int) = synchronized(cacheLock) {
        deletedMessageIds.get(account.toLong())?.get(dialogId)?.delete(msgId)
        forgetDeletedMediaPath(account, dialogId, msgId)
    }

    internal fun isKept(account: Int, dialogId: Long, msgId: Int): Boolean = synchronized(cacheLock) {
        InuHooks.isSlotReady(account) && (deletedMessageIds.get(account.toLong())?.get(dialogId)?.indexOfKey(msgId) ?: -1) >= 0
    }

    internal fun deletedDate(account: Int, dialogId: Long, msgId: Int): Long = synchronized(cacheLock) {
        deletedMessageIds.get(account.toLong())?.get(dialogId)?.get(msgId) ?: 0L
    }

    internal fun rememberEdit(account: Int, dialogId: Long, msgId: Int) = synchronized(cacheLock) {
        editHistoryIds.getOrCreate(account.toLong()) { LongSparseArray() }.getOrCreate(dialogId) { SparseBooleanArray() }.append(msgId, true)
    }

    internal fun forgetEdit(account: Int, dialogId: Long, msgId: Int) = synchronized(cacheLock) {
        editHistoryIds.get(account.toLong())?.get(dialogId)?.delete(msgId)
    }

    internal fun hasEdit(account: Int, dialogId: Long, msgId: Int): Boolean = synchronized(cacheLock) {
        InuHooks.isSlotReady(account) && editHistoryIds.get(account.toLong())?.get(dialogId)?.get(msgId) == true
    }

    private const val SHADOW_CACHE_MAX_PER_ACCOUNT = 500

    private class BoundedLinkedHashMap<K, V>(private val maxSize: Int) :
        LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = size > maxSize
    }

    private val shadowMessageCache = LongSparseArray<LinkedHashMap<Pair<Long, Int>, TLRPC.Message>>()

    private const val LOAD_PAGE_ROWS = 2000
    private const val LOAD_RETRY_MS = 60_000L
    private val loadFailedAt = HashMap<Int, Long>()
    private val requestedGenerations = AtomicLongArray(UserConfig.MAX_ACCOUNT_COUNT)

    private class IndexLoad(val generation: Long) {
        var edits = false
        var dialogId = Long.MIN_VALUE
        var msgId = Int.MIN_VALUE
    }

    @JvmStatic
    fun ensureAccountLoaded(account: Int) {
        val slotGeneration = InuHooks.slotGeneration(account)
        if (!InuHooks.isSlotReady(account)) {
            val requested = slotGeneration + 1
            var previous = requestedGenerations.get(account)
            while (previous < requested && !requestedGenerations.compareAndSet(account, previous, requested)) {
                previous = requestedGenerations.get(account)
            }
            if (InuHooks.isCurrentSlot(account, slotGeneration) && InuHooks.isSlotReady(account)) {
                onSlotReady(account, slotGeneration)
            }
            return
        }
        loadAccount(account, slotGeneration)
    }

    internal fun onSlotReady(account: Int, generation: Long) {
        if (requestedGenerations.get(account) == generation + 1) loadAccount(account, generation)
    }

    private fun loadAccount(account: Int, slotGeneration: Long) {
        val load = synchronized(cacheLock) {
            if (!InuHooks.isCurrentSlot(account, slotGeneration) || account in loadedAccounts || account in loadingAccounts) return
            val failed = loadFailedAt[account]
            if (failed != null && android.os.SystemClock.elapsedRealtime() - failed < LOAD_RETRY_MS) return
            IndexLoad(slotGeneration).also { loadingAccounts[account] = it }
        }
        KeptMedia.prepare()
        val storage = MessagesStorage.getInstance(account)
        if (storage == null) {
            synchronized(cacheLock) { if (loadingAccounts[account] === load) loadingAccounts.remove(account) }
            return
        }
        storage.storageQueue.postRunnable { loadIndexPage(account, storage, load) }
    }

    // entiny: read in key order so each page appends to primitive arrays and never copies the entire index.
    private fun loadIndexPage(account: Int, storage: MessagesStorage, load: IndexLoad) {
        if (synchronized(cacheLock) { loadingAccounts[account] !== load }) return
        try {
            val page = ArchiveDatabase.read(account) {
                ArchiveStore.readIndexPage(it, load.edits, load.dialogId, load.msgId, LOAD_PAGE_ROWS)
            }.orEmpty()
            val finished = synchronized(cacheLock) {
                if (loadingAccounts[account] !== load || !InuHooks.isCurrentSlot(account, load.generation)) return
                for (row in page) {
                    if (load.edits) {
                        rememberEdit(account, row.dialogId, row.msgId)
                    } else {
                        rememberKept(account, row.dialogId, row.msgId, row.date)
                        if (!row.path.isNullOrEmpty()) rememberDeletedMediaPath(account, row.dialogId, row.msgId, row.path)
                    }
                }
                when {
                    page.size == LOAD_PAGE_ROWS -> {
                        load.dialogId = page.last().dialogId
                        load.msgId = page.last().msgId
                        false
                    }
                    !load.edits -> {
                        load.edits = true
                        load.dialogId = Long.MIN_VALUE
                        load.msgId = Int.MIN_VALUE
                        false
                    }
                    else -> {
                        loadedAccounts.add(account)
                        loadingAccounts.remove(account)
                        loadFailedAt.remove(account)
                        true
                    }
                }
            }
            if (!finished) {
                storage.storageQueue.postRunnable { loadIndexPage(account, storage, load) }
                return
            }
            org.telegram.messenger.AndroidUtilities.runOnUIThread {
                if (!InuHooks.isCurrentSlot(account, load.generation)) return@runOnUIThread
                if (DeletedMessagesHelper.isSaveDeletedEnabled() && synchronized(cacheLock) { deletedMessageIds.get(account.toLong()) != null }) {
                    NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_AVATAR)
                }
                ArchiveMediaHelper.scheduleMediaMigration(account, load.generation)
            }
        } catch (e: Throwable) {
            synchronized(cacheLock) {
                if (loadingAccounts[account] !== load) return
                loadingAccounts.remove(account)
                loadFailedAt[account] = android.os.SystemClock.elapsedRealtime()
            }
            android.util.Log.e(TAG, "load archive failed", e)
        }
    }

    private const val PRUNE_BATCH_SIZE = 200
    private val pruneTimers = HashMap<Int, Pair<DispatchQueue2, Runnable>>()

    internal fun invalidateSlot(account: Int) {
        synchronized(cacheLock) {
            pruneTimers.remove(account)?.let { (queue, task) -> queue.cancelRunnable(task) }
            EditHistoryHelper.invalidateSlot(account)
            resetAccount(account, true)
        }
    }

    private fun resetAccount(account: Int, deleted: Boolean) {
        synchronized(cacheLock) {
            loadedAccounts.remove(account)
            loadingAccounts.remove(account)
            loadFailedAt.remove(account)
            editHistoryIds.remove(account.toLong())
            if (deleted) {
                deletedMessageIds.remove(account.toLong())
                deletedMessageMediaPaths.remove(account.toLong())
                shadowMessageCache.remove(account.toLong())
            }
        }
    }

    @JvmStatic
    fun schedulePrune(account: Int) {
        if (InuConfig.DELETED_MESSAGES_TTL.value == 0) return
        val generation = InuHooks.slotGeneration(account)
        val queue = MessagesStorage.getInstance(account)?.storageQueue ?: return
        synchronized(cacheLock) {
            if (!InuHooks.isCurrentSlot(account, generation) || pruneTimers.containsKey(account)) return
            val task = Runnable {
                synchronized(cacheLock) {
                    if (!InuHooks.isCurrentSlot(account, generation)) return@Runnable
                    pruneTimers.remove(account)
                }
                pruneIfNeeded(account, generation)
            }
            pruneTimers[account] = queue to task
            queue.postRunnable(task, ArchiveMediaHelper.STARTUP_DELAY_MS)
        }
    }

    @JvmStatic
    fun pruneIfNeeded(account: Int) = pruneIfNeeded(account, InuHooks.slotGeneration(account))

    private fun pruneIfNeeded(account: Int, generation: Long) {
        if (!InuHooks.isCurrentSlot(account, generation)) return
        val ttlDays = InuConfig.DELETED_MESSAGES_TTL.value
        if (ttlDays == 0) return
        val cutoff = System.currentTimeMillis() / 1000L - ttlDays * 86400L
        val storage = MessagesStorage.getInstance(account) ?: return
        var deleted = false
        var edited = false
        var moreEdits = ArchiveDatabase.exists()
        fun current() = InuHooks.isCurrentSlot(account, generation) && InuConfig.DELETED_MESSAGES_TTL.value == ttlDays
        storage.storageQueue.postRunnable(object : Runnable {
            override fun run() {
                val db = storage.database ?: return
                if (!InuHooks.isCurrentSlot(account, generation)) return
                try {
                    if (current()) {
                        val expired = ArchiveDatabase.read(account) { ArchiveStore.expiredDeletedMessageIds(it, cutoff, PRUNE_BATCH_SIZE) }.orEmpty()
                        if (moreEdits && current()) {
                            val count = ArchiveDatabase.write(account) { ArchiveStore.pruneEditHistory(it, cutoff, PRUNE_BATCH_SIZE) }
                            edited = edited || count > 0
                            moreEdits = count == PRUNE_BATCH_SIZE
                        }
                        for ((dialogId, mids) in expired) {
                            if (!current()) break
                            deleted = true
                            DeletedMessagesHelper.purgeInStorage(account, storage, db, dialogId, mids, generation, releaseMedia = false)
                        }
                        if (current() && (moreEdits || expired.values.sumOf { it.size } == PRUNE_BATCH_SIZE)) {
                            storage.storageQueue.postRunnable(this, 50L)
                            return
                        }
                    }
                } catch (e: Throwable) {
                    android.util.Log.e(TAG, "archive prune failed", e)
                }
                if (!InuHooks.isCurrentSlot(account, generation)) return
                if (deleted || edited) ArchiveDatabase.compact()
                if (deleted) KeptMedia.release(account)
                if (edited) {
                    synchronized(cacheLock) {
                        if (!InuHooks.isCurrentSlot(account, generation)) return
                        resetAccount(account, false)
                    }
                    ensureAccountLoaded(account)
                }
            }
        })
    }

    internal fun getChannelId(account: Int, dialogId: Long): Long {
        if (!org.telegram.messenger.DialogObject.isChatDialog(dialogId)) return 0L
        val controller = org.telegram.messenger.MessagesController.getInstance(account) ?: return 0L
        val chat = controller.getChat(-dialogId)
        return if (chat != null && org.telegram.messenger.ChatObject.isChannel(chat)) chat.id else 0L
    }

    @JvmStatic
    fun clearEditHistory(account: Int, onDone: ((Boolean) -> Unit)? = null) {
        clearEditHistory(account, null, onDone)
    }

    @JvmStatic
    fun clearEditHistory(account: Int, dialogIds: Collection<Long>?, onDone: ((Boolean) -> Unit)?) {
        InuHooks.runSlotStorageAction(account, { success ->
            if (success) {
                resetAccount(account, false)
                ensureAccountLoaded(account)
            }
            onDone?.invoke(success)
        }) { _, _ ->
            ArchiveDatabase.write(account) { ArchiveStore.clearEditHistory(it, dialogIds) }
            ArchiveDatabase.compact()
        }
    }

    @JvmStatic
    fun clearCache(account: Int, dialogIds: Collection<Long>? = null, deletedOnly: Boolean = false, onDone: ((Boolean) -> Unit)? = null) {
        val generation = InuHooks.slotGeneration(account)
        InuHooks.runSlotStorageAction(account, { success ->
            if (success) resetAccount(account, true)
            onDone?.invoke(success)
        }, generation) { storage, db ->
            val pairs = ArchiveDatabase.read(account) { ArchiveStore.getDeletedMessageIds(it, dialogIds) }.orEmpty()
            for ((dialogId, mids) in pairs) {
                if (!InuHooks.isCurrentSlot(account, generation)) return@runSlotStorageAction
                DeletedMessagesHelper.purgeInStorage(account, storage, db, dialogId, mids, generation, releaseMedia = false)
            }
            if (!InuHooks.isCurrentSlot(account, generation)) return@runSlotStorageAction
            ArchiveDatabase.write(account) { ArchiveStore.clearDeletedMessages(it, dialogIds, !deletedOnly) }
            ArchiveDatabase.compact()
            KeptMedia.release(account)
        }
    }

    @JvmStatic
    fun rememberMessage(account: Int, message: TLRPC.Message?) {
        if (message == null) return
        if (!EditHistoryHelper.isSaveEditedEnabled() && !DeletedMessagesHelper.isSaveDeletedEnabled()) return
        putShadow(account, message)
    }

    // entiny: the stored copy is shared, callers that hand it to stock take messageSnapshot instead
    internal fun shadow(account: Int, dialogId: Long, msgId: Int): TLRPC.Message? = synchronized(cacheLock) {
        shadowMessageCache.get(account.toLong())?.get(dialogId to msgId)
    }

    internal fun messageSnapshot(account: Int, dialogId: Long, msgId: Int): TLRPC.Message? {
        val generation = InuHooks.slotGeneration(account)
        val message = if (dialogId != 0L) shadow(account, dialogId, msgId) else synchronized(cacheLock) {
            shadowMessageCache.get(account.toLong())?.entries?.firstOrNull { it.key.second == msgId }?.value
        }
        if (message == null || !InuHooks.isCurrentSlot(account, generation)) return null
        val snapshot = InuUtils.cloneTLObject(message, TLRPC.Message::TLdeserialize)
        return if (InuHooks.isCurrentSlot(account, generation)) snapshot else null
    }

    internal fun updateShadow(account: Int, message: TLRPC.Message) {
        val generation = InuHooks.slotGeneration(account)
        if (shadow(account, MessageObject.getDialogId(message), message.id) != null) putShadow(account, message, generation)
    }

    private fun putShadow(account: Int, message: TLRPC.Message, generation: Long = InuHooks.slotGeneration(account)) {
        val dialogId = MessageObject.getDialogId(message)
        val copy = InuUtils.cloneTLObject(message, TLRPC.Message::TLdeserialize) ?: return
        copy.dialog_id = dialogId
        synchronized(cacheLock) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            val map = shadowMessageCache.get(account.toLong())
                ?: BoundedLinkedHashMap<Pair<Long, Int>, TLRPC.Message>(SHADOW_CACHE_MAX_PER_ACCOUNT)
                    .also { shadowMessageCache.put(account.toLong(), it) }
            map[dialogId to message.id] = copy
        }
    }

    fun invalidateMediaCache(account: Int) {
        synchronized(cacheLock) {
            deletedMessageMediaPaths.remove(account.toLong())
            loadedAccounts.remove(account)
            loadingAccounts.remove(account)
        }
    }
}
