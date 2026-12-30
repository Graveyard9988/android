package desu.inugram.helpers.chat

import android.media.MediaScannerConnection
import android.os.SystemClock
import desu.inugram.helpers.chat.export.ChatExportSheet
import desu.inugram.helpers.chat.export.ExportFiles
import desu.inugram.helpers.chat.export.ExportHistory
import desu.inugram.helpers.chat.export.ExportHtml
import desu.inugram.helpers.chat.export.ExportItem
import desu.inugram.helpers.chat.export.ExportJson
import desu.inugram.helpers.chat.export.ExportMediaKind
import desu.inugram.helpers.chat.export.ExportOptions
import desu.inugram.helpers.chat.export.ExportPeers
import desu.inugram.helpers.chat.export.ExportResultUi
import desu.inugram.helpers.chat.export.ExportSession
import desu.inugram.helpers.archive.ArchiveStore
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DispatchQueue2
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import org.telegram.tlgen.*

object ChatExportHelper {

    const val FILENAME_SUFFIX = ".entiny-chat.json"
    private const val PAGE_SIZE = 100
    private const val MAX_CONCURRENT_DOWNLOADS = 6
    private const val STALL_TIMEOUT_MS = 30_000L
    private const val STALL_CHECK_INTERVAL_MS = 5_000L
    private val entryStampFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("dd-MM-yyyy_HH-mm-ss", Locale.US)
    }
    private val exportStampFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    }
    private val OBSERVED_FILE_EVENTS = intArrayOf(
        NotificationCenter.fileLoaded,
        NotificationCenter.fileLoadFailed,
        NotificationCenter.fileLoadProgressChanged,
    )

    private val exportQueue by lazy { DispatchQueue2("entinyExport") }
    private val active = HashMap<Pair<Int, Long>, ExportSession>()
    private val ExportSession.key get() = account to dialogId

    private fun release(session: ExportSession): Boolean {
        if (active[session.key] !== session) return false
        active.remove(session.key)
        return true
    }

    @JvmStatic
    fun start(fragment: BaseFragment, currentAccount: Int, dialogId: Long) {
        if (active.containsKey(currentAccount to dialogId)) return
        val controller = MessagesController.getInstance(currentAccount)
        if (controller.getInputPeer(dialogId) == null) {
            BulletinFactory.of(fragment).createErrorBulletin(
                LocaleController.getString(R.string.InuChatExportFailed)
            ).show()
            return
        }
        val context = fragment.parentActivity ?: return
        val title = ExportPeers.dialogTitle(controller, dialogId)
        ChatExportSheet(context, title) { options -> beginExport(fragment, currentAccount, dialogId, options) }.show()
    }

    private fun beginExport(
        fragment: BaseFragment,
        currentAccount: Int,
        dialogId: Long,
        options: ExportOptions,
    ) {
        if (active.containsKey(currentAccount to dialogId)) return
        val session = ExportSession(fragment, currentAccount, dialogId)
        session.history = ExportHistory(ApplicationLoader.applicationContext.cacheDir)
        session.options = options
        active[session.key] = session
        val context = fragment.parentActivity
        if (context != null) {
            session.dialog = AlertDialog.Builder(context)
                .setTitle(LocaleController.getString(R.string.InuChatExport))
                .setMessage(LocaleController.formatString(R.string.InuChatExportCollected, 0))
                .setNegativeButton(LocaleController.getString(R.string.Cancel)) { _, _ ->
                    session.aborted = true
                    cleanupObservers(session)
                    release(session)
                    discard(session)
                }
                .create()
                .apply {
                    setCancelable(false)
                    show()
                }
        }
        fetchPage(session)
    }

    private fun fetchPage(session: ExportSession) {
        if (session.aborted || session.finished) return
        val controller = MessagesController.getInstance(session.account)
        val peer = controller.getInputPeer(session.dialogId)
        if (peer == null) {
            finishWithError(session, null)
            return
        }
        val req = TLMethod_messages_getHistory()
        req.peer = peer
        req.offset_id = session.offsetId
        req.limit = PAGE_SIZE
        ConnectionsManager.getInstance(session.account).sendRequest(req) { response, error ->
            AndroidUtilities.runOnUIThread {
                if (session.aborted || session.finished) return@runOnUIThread
                if (error != null || response !is TLGen_messages_Messages || response is TLGen_messages_Messages_messagesNotModified) {
                    finishWithError(session, error?.text)
                    return@runOnUIThread
                }
                controller.putUsers(response.users, false)
                controller.putChats(response.chats, false)
                val next = response.messages.minOfOrNull { it.id }
                if (next == null) {
                    session.dialog?.setMessage(LocaleController.getString(R.string.InuChatExportPacking))
                    val title = ExportPeers.dialogTitle(controller, session.dialogId)
                    prepare(session) { writePage(session, controller, title) }
                    return@runOnUIThread
                }
                // Short pages are possible. Require a strictly older cursor until an empty page.
                if (next <= 0 || session.offsetId != 0 && next >= session.offsetId) {
                    finishWithError(session, null)
                    return@runOnUIThread
                }
                session.offsetId = next
                prepare(session) {
                    session.history.append(response.messages)
                    val count = session.history.count
                    AndroidUtilities.runOnUIThread {
                        if (!session.aborted) {
                            session.dialog?.setMessage(LocaleController.formatString(R.string.InuChatExportCollected, count))
                            AndroidUtilities.runOnUIThread({ fetchPage(session) }, 250)
                        }
                    }
                }
            }
        }
    }

    private fun prepare(session: ExportSession, task: () -> Unit) {
        exportQueue.postRunnable {
            if (!session.aborted) {
                try {
                    task()
                } catch (e: Exception) {
                    FileLog.e(e)
                    AndroidUtilities.runOnUIThread { finishWithError(session, null) }
                }
            }
        }
    }

    private fun discard(session: ExportSession) {
        exportQueue.postRunnable {
            runCatching { session.writer?.close() }
            runCatching { session.history.close() }
            session.staging?.deleteRecursively()
        }
    }

    private fun finishWithError(session: ExportSession, error: String?) {
        if (!release(session)) return
        session.aborted = true
        cleanupObservers(session)
        discard(session)
        session.dialog?.dismiss()
        val msg = error?.takeIf { it.isNotEmpty() }
            ?: LocaleController.getString(R.string.InuChatExportFailed)
        BulletinFactory.of(session.fragment).createErrorBulletin(msg).show()
    }

    private class MediaQueue(
        private val session: ExportSession,
        private val items: List<ExportItem>,
        private val complete: () -> Unit,
    ) : NotificationCenter.NotificationCenterDelegate, Runnable {
        private val loader = FileLoader.getInstance(session.account)
        private class Download(val item: ExportItem) {
            var lastActivityAt = SystemClock.elapsedRealtime()
            var reportedLoaded = false
            var failedAfterLoad = false
        }

        private val loading = ArrayList<Download>(MAX_CONCURRENT_DOWNLOADS)
        private var next = 0
        private var checking = false
        private var recheck = false
        private var shown = -1
        private val running get() = session.observer === this && !session.aborted && !session.finished

        fun start() {
            session.observer = this
            val center = NotificationCenter.getInstance(session.account)
            for (event in OBSERVED_FILE_EVENTS) center.addObserver(this, event)
            session.timeoutRunnable = this
            run()
        }

        override fun run() {
            if (!running) return
            checkFiles()
            AndroidUtilities.runOnUIThread(this, STALL_CHECK_INTERVAL_MS)
        }

        override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
            if (!running || account != session.account) return
            val name = args.firstOrNull() as? String ?: return
            if (name.isEmpty()) return
            var matched = false
            for (load in loading) {
                if (load.item.attachName != name || load.item.failed || load.failedAfterLoad) continue
                matched = true
                if (id == NotificationCenter.fileLoadFailed) {
                    // entiny: a late failure must not discard a successful load pending its disk check.
                    if (load.reportedLoaded) load.failedAfterLoad = true else load.item.failed = true
                } else {
                    load.lastActivityAt = SystemClock.elapsedRealtime()
                    if (id == NotificationCenter.fileLoaded) load.reportedLoaded = true
                }
            }
            if (matched && id != NotificationCenter.fileLoadProgressChanged) checkFiles()
        }

        private fun checkFiles() {
            if (checking) {
                recheck = true
                return
            }
            checking = true
            loading.removeAll { it.item.failed }
            val current = loading.toList()
            val checkedAt = SystemClock.elapsedRealtime()
            val start = next
            exportQueue.postRunnable {
                val found = current.map { findFile(loader, it.item) }
                val slots = MAX_CONCURRENT_DOWNLOADS - found.count { it.isSuccess && it.getOrNull() == null }
                val requests = ArrayList<ExportItem>(slots)
                var end = start
                // entiny: yield the export queue regularly even for a fully cached export.
                while (end < items.size && end - start < 128 && requests.size < slots) {
                    val item = items[end++]
                    if (item.overLimit) continue
                    val file = findFile(loader, item)
                    item.file = file.getOrNull()
                    item.failed = file.isFailure
                    if (!item.done) requests.add(item)
                }
                AndroidUtilities.runOnUIThread {
                    if (!running) return@runOnUIThread
                    for ((i, load) in current.withIndex()) {
                        val item = load.item
                        if (!item.failed) {
                            val stalled = checkedAt - load.lastActivityAt > STALL_TIMEOUT_MS
                            item.file = found[i].getOrNull()
                            item.failed = item.file == null && (found[i].isFailure || stalled || load.failedAfterLoad && !recheck)
                        }
                        if (item.done) loading.remove(load)
                    }
                    next = end
                    for (item in requests) {
                        item.requested = true
                        val load = Download(item)
                        loading.add(load)
                        triggerDownload(loader, item)
                        if (item.failed) loading.remove(load)
                    }
                    checking = false
                    updateProgress()
                    if (loading.isEmpty() && next == items.size) {
                        cleanupObservers(session)
                        complete()
                    } else if (recheck || next < items.size && loading.size < MAX_CONCURRENT_DOWNLOADS) {
                        recheck = false
                        checkFiles()
                    }
                }
            }
        }

        private fun updateProgress() {
            val done = next - loading.size
            if (done == shown) return
            shown = done
            session.dialog?.setMessage(LocaleController.formatString(R.string.InuChatExportMediaProgress, done, items.size))
        }
    }

    private fun buildItems(session: ExportSession, messages: List<TLRPC.Message>): ArrayList<ExportItem> {
        val items = ArrayList<ExportItem>()
        var index = session.written
        for (m in messages) {
            index++
            val kind = kindOf(m) ?: continue
            if (!session.options.enabled(kind)) continue
            val size = mediaSizeBytes(m, kind)
            val item = ExportItem(m, kind, entryName(kind, index, m))
            item.attachName = m.media?.let { media ->
                if (media.photo != null) largestPhotoSize(media.photo)?.let { FileLoader.getAttachFileName(it) }
                else media.document?.let { FileLoader.getAttachFileName(it) }
            }
            if (size > session.options.sizeLimitMb * 1024L * 1024L) {
                item.overLimit = true
            }
            items.add(item)
        }
        return items
    }

    private fun attachLocalPaths(session: ExportSession, items: List<ExportItem>, ready: () -> Unit) {
        val own = items.filter { !it.overLimit && it.message.out && it.message.id > 0 }
        if (own.isEmpty()) return ready()
        val storage = MessagesStorage.getInstance(session.account)
        val queue = exportQueue
        val published = AtomicBoolean()
        val publish = Runnable { if (published.compareAndSet(false, true)) ready() }
        queue.postRunnable(publish, 10_000L)
        storage.storageQueue.postRunnable {
            try {
                val db = storage.database ?: return@postRunnable
                for (chunk in own.asSequence().chunked(500)) {
                    if (published.get()) break
                    val found = ArchiveStore.loadMessagesForArchive(db, session.account, session.dialogId, chunk.map { it.message.id })
                    val paths = chunk.map { found[it.message.id]?.attachPath?.takeIf(String::isNotEmpty) }
                    // entiny: only the preparation queue owns the items, including when the timeout wins.
                    queue.postRunnable {
                        if (!published.get()) chunk.forEachIndexed { i, item -> item.localPath = paths[i] }
                    }
                }
            } catch (e: Exception) {
                FileLog.e("ChatExportHelper: local attach paths failed: ${e.javaClass.simpleName}")
            } finally {
                queue.postRunnable {
                    queue.cancelRunnable(publish)
                    publish.run()
                }
            }
        }
    }

    private fun kindOf(m: TLRPC.Message): ExportMediaKind? {
        val media = m.media ?: return null
        if (media is TLRPC.TL_messageMediaPhoto || media.photo != null) return ExportMediaKind.PHOTO
        val doc = media.document ?: return null
        if (media.voice) return ExportMediaKind.VOICE
        if (media.video) return if (media.round) ExportMediaKind.ROUND else ExportMediaKind.VIDEO
        if (media is TLRPC.TL_messageMediaDocument) {
            for (attr in doc.attributes) {
                if (attr is TLRPC.TL_documentAttributeSticker) return ExportMediaKind.STICKER
                if (attr is TLRPC.TL_documentAttributeAnimated) return ExportMediaKind.GIF
            }
            return ExportMediaKind.DOCUMENT
        }
        return null
    }

    private fun mediaSizeBytes(m: TLRPC.Message, kind: ExportMediaKind): Long {
        val media = m.media ?: return 0L
        return when (kind) {
            ExportMediaKind.PHOTO -> largestPhotoSize(media.photo)?.size?.toLong() ?: 0L
            else -> media.document?.size ?: 0L
        }
    }

    private fun largestPhotoSize(photo: TLRPC.Photo?): TLRPC.PhotoSize? =
        photo?.sizes?.lastOrNull()

    private fun entryName(kind: ExportMediaKind, index: Int, m: TLRPC.Message): String {
        val stamp = entryStampFormat.get()!!
            .apply { timeZone = TimeZone.getDefault() }
            .format(Date(m.date * 1000L))
        val media = m.media
        return when (kind) {
            ExportMediaKind.PHOTO -> "photos/photo_${index}@$stamp.jpg"
            ExportMediaKind.VIDEO -> "videos/video_${index}@$stamp.${docExt(media?.document, "mp4")}"
            ExportMediaKind.VOICE -> "voice/voice_${index}@$stamp.ogg"
            ExportMediaKind.ROUND -> "video_messages/round_${index}@$stamp.mp4"
            ExportMediaKind.STICKER -> "stickers/sticker_${index}@$stamp.${docExt(media?.document, "webp")}"
            ExportMediaKind.GIF -> "gifs/gif_${index}@$stamp.${docExt(media?.document, "mp4")}"
            ExportMediaKind.DOCUMENT -> "documents/${index}_" + safeFileName(FileLoader.getDocumentFileName(media?.document))
        }
    }

    private fun docExt(document: TLRPC.Document?, fallback: String): String {
        val fromName = FileLoader.getDocumentFileName(document).substringAfterLast('.', "")
        if (fromName.isNotEmpty() && fromName.length <= 5) return fromName.lowercase(Locale.US)
        return when (document?.mime_type) {
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "image/webp" -> "webp"
            "application/x-tgsticker" -> "tgs"
            "audio/ogg" -> "ogg"
            "image/gif" -> "gif"
            else -> fallback
        }
    }

    private val UNSAFE_EXPORT_CHARS = Regex("[^\\p{L}\\p{N} ._-]")

    private fun safeFileName(name: String?): String {
        val cleaned = (name ?: "file")
            .replace(UNSAFE_EXPORT_CHARS, "")
            .trim()
            .ifEmpty { "file" }
        return cleaned.take(120)
    }

    private fun findFile(loader: FileLoader, item: ExportItem): Result<File?> = try {
        Result.success(existingFile(loader, item))
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun existingFile(loader: FileLoader, item: ExportItem): File? {
        fun File?.available() = this?.takeIf { it.exists() && it.length() > 0 }
        fun cached(attachment: TLObject): File? = loader.getPathToAttach(attachment, false).available()
            ?: loader.getPathToAttach(attachment, true).available()

        val media = item.message.media ?: return null
        item.localPath?.let { File(it).available() }?.let { return it }
        val sizes = media.photo?.sizes ?: return media.document?.let(::cached)
        for (i in sizes.indices.reversed()) {
            cached(sizes[i])?.let { return it }
        }
        return null
    }

    private fun triggerDownload(loader: FileLoader, item: ExportItem) {
        val media = item.message.media ?: run { item.failed = true; return }
        try {
            if (media.photo != null) {
                val photo = media.photo
                val size = largestPhotoSize(photo) ?: run { item.failed = true; return }
                loader.loadFile(
                    ImageLocation.getForPhoto(size, photo), photo, "jpg",
                    FileLoader.PRIORITY_NORMAL, 1
                )
            } else {
                val doc = media.document ?: run { item.failed = true; return }
                loader.loadFile(doc, media, FileLoader.PRIORITY_NORMAL, 1)
            }
        } catch (e: Exception) {
            item.failed = true
        }
    }

    private fun cleanupObservers(session: ExportSession) {
        session.observer?.let {
            val center = NotificationCenter.getInstance(session.account)
            for (event in OBSERVED_FILE_EVENTS) center.removeObserver(it, event)
        }
        session.observer = null
        session.timeoutRunnable?.let { AndroidUtilities.cancelRunOnUIThread(it) }
        session.timeoutRunnable = null
    }

    private fun writePage(session: ExportSession, controller: MessagesController, title: String) {
        val html = session.options.html
        val root = ExportFiles.exportRoot()
        val writer = session.writer ?: run {
            check(root.isDirectory || root.mkdirs())
            val stage = if (html) {
                File(root, ".export-${java.util.UUID.randomUUID()}").also { check(it.mkdir()) }
            } else {
                File.createTempFile(".export-", ".tmp", root)
            }
            session.staging = stage
            val file = if (html) File(stage, "messages.html") else stage
            file.bufferedWriter().also {
                session.writer = it
                it.write(if (html) ExportHtml.header(session.history.count, title) else ExportJson.header(session, title))
            }
        }
        val messages = session.history.nextPage(PAGE_SIZE)
        if (messages.isEmpty()) {
            check(session.written == session.history.count)
            writer.write(if (html) "</div></body></html>" else "]}")
            writer.close()
            session.writer = null
            session.history.close()
            publish(session, root, title)
            return
        }
        if (!html) {
            for (m in messages) {
                if (session.aborted) return
                if (session.written > 0) writer.write(",")
                writer.write(ExportJson.messageJson(controller, m).toString())
                session.written++
            }
            prepare(session) { writePage(session, controller, title) }
            return
        }

        val items = buildItems(session, messages)
        fun render() {
            prepare(session) {
                copyMedia(session, items)
                if (!session.aborted) {
                    ExportHtml.writePage(writer, controller, messages, items)
                    session.written += messages.size
                    prepare(session) { writePage(session, controller, title) }
                }
            }
        }
        if (items.isEmpty()) return render()
        attachLocalPaths(session, items) {
            AndroidUtilities.runOnUIThread {
                if (active[session.key] === session) MediaQueue(session, items, ::render).start()
            }
        }
    }

    private fun copyMedia(session: ExportSession, items: List<ExportItem>) {
        val folder = checkNotNull(session.staging)
        val buffer = ByteArray(64 * 1024)
        for (item in items) {
            if (session.aborted) return
            val src = item.file
            if (src != null) {
                val dst = File(folder, item.entryName)
                try {
                    dst.parentFile?.mkdirs()
                    FileInputStream(src).use { input ->
                        FileOutputStream(dst).use { output ->
                            while (!session.aborted) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                            }
                        }
                    }
                } catch (e: Exception) {
                    dst.delete()
                    item.file = null
                    item.failed = true
                    FileLog.e(e)
                }
            }
            if (item.file == null) session.skipped++
        }
    }

    private fun publish(session: ExportSession, root: File, title: String) {
        val html = session.options.html
        val date = exportStampFormat.get()!!.format(Date())
        val name = "${ExportFiles.safeTitle(title)}-$date" + if (html) "" else FILENAME_SUFFIX
        val target = ExportFiles.uniqueFile(root, name)
        val file = if (html) File(target, "messages.html") else target
        val mime = if (html) "text/html" else "application/json"
        if (session.aborted) return
        check(checkNotNull(session.staging).renameTo(target))
        session.staging = target
        AndroidUtilities.runOnUIThread {
            if (!release(session)) return@runOnUIThread
            session.finished = true
            session.staging = null
            session.dialog?.dismiss()
            runCatching {
                MediaScannerConnection.scanFile(ApplicationLoader.applicationContext, arrayOf(file.absolutePath), arrayOf(mime), null)
            }
            ExportResultUi.showSaved(session, if (html) target else root, file, mime)
        }
    }
}
