package desu.inugram.helpers.download

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DownloadController
import org.telegram.messenger.FileLoader
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.StatsController
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import java.io.File

// entiny: an explicit, user-filled queue. It never touches automatic downloads, only the files the user added to it.
// All state is touched on the UI thread; FileLoader reports back on it too.
class DownloadManager private constructor(private val account: Int) {
    fun interface Listener {
        fun onDownloadsChanged()
    }

    class EnqueueResult(val added: Int, val skipped: Int)

    private class Target(
        val message: MessageObject,
        val document: TLRPC.Document?,
        val photo: TLRPC.Photo?,
        val photoSize: TLRPC.PhotoSize?,
    ) {
        val attach: TLObject get() = (document ?: photoSize)!!
        val fileName: String get() = FileLoader.getAttachFileName(attach)
    }

    private val records = ArrayList<DownloadRecord>()
    private val byKey = HashMap<DownloadKey, DownloadRecord>()
    private val running = HashMap<DownloadKey, ProgressListener>()
    private val listeners = ArrayList<Listener>()
    private var loaded = false
    private var loading = false
    private val afterLoad = ArrayList<() -> Unit>()
    private var tickScheduled = false
    private var lastProgressNotify = 0L

    val items: List<DownloadRecord> get() = records

    val pendingCount: Int get() = records.count { DownloadQueueLogic.isPending(it.status) }

    fun addListener(listener: Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    // entiny: queue rows come from the storage queue, so anything that needs them waits here
    fun ensureLoaded(then: (() -> Unit)? = null) {
        if (loaded) {
            then?.invoke()
            return
        }
        if (then != null) afterLoad.add(then)
        if (loading) return
        loading = true
        DownloadStore.loadAll(account) { stored ->
            loading = false
            loaded = true
            for (record in stored) {
                if (byKey.containsKey(record.key)) continue
                records.add(record)
                byKey[record.key] = record
            }
            val callbacks = ArrayList(afterLoad)
            afterLoad.clear()
            callbacks.forEach { it() }
            changed()
            pump()
        }
    }

    fun enqueue(messages: Collection<MessageObject>): EnqueueResult {
        var added = 0
        var skipped = 0
        val now = System.currentTimeMillis()
        for (message in messages) {
            val target = resolve(message)
            if (target == null) {
                skipped++
                continue
            }
            val key = DownloadKey(message.dialogId, message.id)
            val existing = byKey[key]
            if (existing != null) {
                if (DownloadQueueLogic.isPending(existing.status)) {
                    skipped++
                    continue
                }
                existing.status = DownloadStatus.QUEUED
                existing.attempts = 0
                existing.retryAt = 0L
                existing.downloaded = 0L
                existing.messageObject = message
                existing.message = message.messageOwner
                DownloadStore.upsert(account, existing)
                added++
                continue
            }
            val record = DownloadRecord(
                dialogId = key.dialogId,
                messageId = key.messageId,
                createdAt = now + added,
                category = categoryOf(message),
                name = nameOf(target),
                size = sizeOf(target),
                message = message.messageOwner,
            )
            record.messageObject = message
            records.add(record)
            byKey[key] = record
            DownloadStore.upsert(account, record)
            added++
        }
        if (added > 0) {
            changed()
            pump()
        }
        return EnqueueResult(added, skipped)
    }

    // entiny: settings changed (enabled, parallel limit, wifi only), re-evaluate what may run
    fun refresh() {
        if (loaded) pump()
    }

    fun pause(key: DownloadKey) {
        val record = byKey[key] ?: return
        if (!DownloadQueueLogic.isPending(record.status)) return
        stopRunning(record)
        record.status = DownloadStatus.PAUSED
        DownloadStore.upsert(account, record)
        changed()
        pump()
    }

    fun resume(key: DownloadKey) {
        val record = byKey[key] ?: return
        if (record.status != DownloadStatus.PAUSED && record.status != DownloadStatus.FAILED) return
        if (record.status == DownloadStatus.FAILED) record.attempts = 0
        record.retryAt = 0L
        record.status = DownloadStatus.QUEUED
        DownloadStore.upsert(account, record)
        changed()
        pump()
    }

    fun remove(keys: Collection<DownloadKey>) {
        val gone = ArrayList<DownloadKey>()
        for (key in keys) {
            val record = byKey.remove(key) ?: continue
            stopRunning(record)
            records.remove(record)
            gone.add(key)
        }
        if (gone.isEmpty()) return
        DownloadStore.delete(account, gone)
        changed()
        pump()
    }

    fun clearFinished() {
        remove(records.filter { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.FAILED }.map { it.key })
    }

    fun pauseAll() {
        records.filter { DownloadQueueLogic.isPending(it.status) }.forEach { pause(it.key) }
    }

    fun resumeAll() {
        records.filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }.forEach { resume(it.key) }
    }

    fun savePublic(key: DownloadKey) {
        val record = byKey[key] ?: return
        val target = targetOf(record) ?: return
        val file = pathOf(target) ?: return
        savePublic(record, target, file)
    }

    fun fileOf(record: DownloadRecord): File? = targetOf(record)?.let { pathOf(it) }

    fun messageOf(record: DownloadRecord): MessageObject? = targetOf(record)?.message

    private fun categoryOf(message: MessageObject): DownloadCategory = when {
        message.isVoice -> DownloadCategory.VOICE
        message.isMusic -> DownloadCategory.AUDIO
        message.isVideo || message.isRoundVideo -> DownloadCategory.VIDEO
        message.document != null -> DownloadCategory.DOCUMENT
        else -> DownloadCategory.PHOTO
    }

    private fun nameOf(target: Target): String {
        val document = target.document
        if (document != null) {
            val name = FileLoader.getDocumentFileName(document)
            if (!name.isNullOrEmpty()) return name
        }
        return target.fileName
    }

    private fun sizeOf(target: Target): Long = target.document?.size ?: target.photoSize?.size?.toLong() ?: 0L

    private fun resolve(message: MessageObject): Target? {
        val owner = message.messageOwner ?: return null
        val document = message.document
        if (document != null) return Target(message, document, null, null)
        val media = MessageObject.getMedia(owner) as? TLRPC.TL_messageMediaPhoto ?: return null
        val photo = media.photo ?: return null
        val size = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true) ?: return null
        return Target(message, null, photo, size)
    }

    private fun targetOf(record: DownloadRecord): Target? {
        val message = record.messageObject ?: record.message?.let { owner ->
            try {
                MessageObject(account, owner, false, false)
            } catch (e: Throwable) {
                Log.e(TAG, "message rebuild failed", e)
                null
            }
        }?.also { record.messageObject = it } ?: return null
        return resolve(message)
    }

    private fun pathOf(target: Target): File? {
        val loader = FileLoader.getInstance(account)
        val file = if (target.document != null) loader.getPathToMessage(target.message.messageOwner) else loader.getPathToAttach(target.photoSize)
        return file?.takeIf { it.exists() }
    }

    private fun pump() {
        if (!loaded) return
        val enabled = InuConfig.DOWNLOAD_MANAGER.value
        val onWifi = ApplicationLoader.getCurrentNetworkType() == StatsController.TYPE_WIFI
        val limit = if (enabled) {
            DownloadQueueLogic.concurrencyLimit(InuConfig.DOWNLOAD_PARALLEL.value, InuConfig.DOWNLOAD_WIFI_ONLY.value, onWifi)
        } else {
            0
        }
        val now = SystemClock.elapsedRealtime()

        // entiny: hand slots back when the limit dropped (wifi lost, setting lowered), without counting it as a failure
        var excess = DownloadQueueLogic.excessRunning(running.size, limit)
        if (excess > 0) {
            for (record in records.reversed()) {
                if (excess == 0) break
                if (record.status != DownloadStatus.DOWNLOADING) continue
                stopRunning(record)
                record.status = DownloadStatus.QUEUED
                DownloadStore.upsert(account, record)
                excess--
            }
        }

        // entiny: a record that is waiting out its retry delay is hidden from the picker as PAUSED
        val picked = DownloadQueueLogic.pickToStart(
            records,
            { if (it.status == DownloadStatus.QUEUED && it.retryAt > now) DownloadStatus.PAUSED else it.status },
            limit,
        )
        for (record in picked) start(record)
        changed()
        scheduleTick()
    }

    private fun start(record: DownloadRecord) {
        val target = targetOf(record)
        if (target == null) {
            // entiny: nothing to fetch from, retrying cannot help
            record.status = DownloadStatus.FAILED
            DownloadStore.upsert(account, record)
            return
        }
        val existing = pathOf(target)
        if (existing != null) {
            complete(record, target, existing)
            return
        }
        record.status = DownloadStatus.DOWNLOADING
        record.downloaded = 0L
        DownloadStore.upsert(account, record)

        val listener = ProgressListener(record, target.fileName)
        running[record.key] = listener
        val controller = DownloadController.getInstance(account)
        controller.addLoadingFileObserver(target.fileName, listener)
        val loader = FileLoader.getInstance(account)
        if (target.document != null) {
            loader.loadFile(target.document, target.message, FileLoader.PRIORITY_NORMAL, 0)
        } else {
            loader.loadFile(ImageLocation.getForPhoto(target.photoSize, target.photo), target.message, "jpg", FileLoader.PRIORITY_NORMAL, 0)
        }
    }

    private fun stopRunning(record: DownloadRecord) {
        val listener = running.remove(record.key) ?: return
        listener.stoppedByUs = true
        DownloadController.getInstance(account).removeLoadingFileObserver(listener)
        FileLoader.getInstance(account).cancelLoadFile(listener.fileName)
    }

    private fun complete(record: DownloadRecord, target: Target, file: File) {
        record.status = DownloadStatus.COMPLETED
        record.downloaded = record.size
        record.retryAt = 0L
        DownloadStore.upsert(account, record)
        if (InuConfig.DOWNLOAD_SAVE_PUBLIC.value) savePublic(record, target, file)
        changed()
    }

    private fun fail(record: DownloadRecord) {
        record.attempts++
        record.status = DownloadQueueLogic.statusAfterFailure(record.attempts)
        record.retryAt = if (record.status == DownloadStatus.QUEUED) SystemClock.elapsedRealtime() + RETRY_DELAY_MS * record.attempts else 0L
        DownloadStore.upsert(account, record)
    }

    private fun savePublic(record: DownloadRecord, target: Target, file: File) {
        val type = when (record.category) {
            DownloadCategory.PHOTO -> 0
            DownloadCategory.VIDEO -> 1
            else -> 2
        }
        val name = record.name.ifEmpty { file.name }
        val mime = target.document?.mime_type
        val context = ApplicationLoader.applicationContext ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Utilities.globalQueue.postRunnable {
                try {
                    MediaController.saveFileInternal(type, file, name)
                } catch (e: Throwable) {
                    Log.e(TAG, "save to downloads failed", e)
                }
            }
        } else if (context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            MediaController.saveFile(file.absolutePath, context, type, name, mime)
        }
    }

    private fun changed() {
        for (listener in ArrayList(listeners)) listener.onDownloadsChanged()
        DownloadService.sync()
    }

    private fun scheduleTick() {
        if (tickScheduled || pendingCount == 0 || !InuConfig.DOWNLOAD_MANAGER.value) return
        tickScheduled = true
        AndroidUtilities.runOnUIThread(tick, TICK_MS)
    }

    private val tick = Runnable {
        tickScheduled = false
        pump()
    }

    private inner class ProgressListener(private val record: DownloadRecord, val fileName: String) : DownloadController.FileDownloadProgressListener {
        private val tag = DownloadController.getInstance(account).generateObserverTag()
        var stoppedByUs = false

        override fun onFailedDownload(fileName: String?, canceled: Boolean) {
            if (stoppedByUs || running[record.key] !== this) return
            running.remove(record.key)
            // entiny: a chat cell scrolling away can cancel the same file, so a cancel we did not ask for is just another failed attempt
            DownloadController.getInstance(account).removeLoadingFileObserver(this)
            fail(record)
            changed()
            pump()
        }

        override fun onSuccessDownload(fileName: String?) {
            if (stoppedByUs || running[record.key] !== this) return
            running.remove(record.key)
            val target = targetOf(record)
            val file = target?.let { pathOf(it) }
            if (target == null || file == null) {
                fail(record)
                changed()
            } else {
                complete(record, target, file)
            }
            pump()
        }

        override fun onProgressDownload(fileName: String?, downloadSize: Long, totalSize: Long) {
            if (stoppedByUs) return
            record.downloaded = downloadSize
            if (totalSize > 0 && record.size != totalSize) record.size = totalSize
            val now = SystemClock.elapsedRealtime()
            if (now - lastProgressNotify < PROGRESS_NOTIFY_MS) return
            lastProgressNotify = now
            changed()
        }

        override fun onProgressUpload(fileName: String?, downloadSize: Long, totalSize: Long, isEncrypted: Boolean) = Unit

        override fun getObserverTag(): Int = tag
    }

    companion object {
        private const val TAG = "DownloadManager"
        private const val TICK_MS = 3000L
        private const val RETRY_DELAY_MS = 4000L
        private const val PROGRESS_NOTIFY_MS = 400L

        private val instances = arrayOfNulls<DownloadManager>(UserConfig.MAX_ACCOUNT_COUNT)

        @JvmStatic
        fun get(account: Int): DownloadManager {
            var instance = instances[account]
            if (instance == null) {
                instance = DownloadManager(account)
                instances[account] = instance
            }
            return instance
        }

        // entiny: called once at app start so a queue that was running before the process died carries on
        @JvmStatic
        fun resumeAll() {
            if (!InuConfig.DOWNLOAD_MANAGER.value) return
            for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                if (!UserConfig.getInstance(account).isClientActivated) continue
                get(account).ensureLoaded()
            }
        }

        @JvmStatic
        fun refreshAll() {
            for (instance in instances) instance?.refresh()
            if (InuConfig.DOWNLOAD_MANAGER.value) resumeAll()
            DownloadService.sync()
        }

        @JvmStatic
        fun pauseEverywhere() {
            for (instance in instances) instance?.pauseAll()
        }

        @JvmStatic
        fun totalPending(): Int {
            var total = 0
            for (instance in instances) total += instance?.pendingCount ?: 0
            return total
        }

        @JvmStatic
        fun activeSummary(): Pair<Int, DownloadRecord?> {
            var count = 0
            var current: DownloadRecord? = null
            for (instance in instances) {
                if (instance == null) continue
                for (record in instance.records) {
                    if (!DownloadQueueLogic.isPending(record.status)) continue
                    count++
                    if (current == null && record.status == DownloadStatus.DOWNLOADING) current = record
                }
            }
            return Pair(count, current)
        }
    }
}
