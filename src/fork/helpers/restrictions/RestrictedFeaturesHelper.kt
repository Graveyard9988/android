package desu.inugram.helpers.restrictions

import desu.inugram.InuHooks
import desu.inugram.InuConfig
import desu.inugram.helpers.archive.BurnHelper
import desu.inugram.helpers.archive.DeletedMessagesHelper
import desu.inugram.helpers.chat.ChatResendHelper
import desu.inugram.helpers.security.SelfDestructHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.DispatchQueue
import org.telegram.messenger.FileLoader
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessageSuggestionParams
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity
import android.os.SystemClock
import android.text.SpannableStringBuilder
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.LaunchActivity
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object RestrictedFeaturesHelper {
    private const val RESTRICTED_FORWARD_TIMEOUT_MS = 10 * 60 * 1000L
    private const val LARGE_BATCH_BYTES = 500L * 1024 * 1024
    private const val LARGE_BATCH_ASK_TIMEOUT_MS = 2 * 60 * 1000L

    private val pendingUploads = HashMap<Int, MutableSet<Runnable>>()

    internal fun resetSlot(account: Int) {
        ForwardTransfers.resetSlot(account)
        pendingUploads.remove(account)?.forEach { it.run() }
    }

    internal val restrictedForwardQueue by lazy { DispatchQueue("inuRestrictedForward") }

    @JvmStatic
    fun noforwards(message: TLRPC.Message?): Boolean =
        message?.noforwards == true && !InuConfig.ALLOW_FORWARD_RESTRICTED.value

    @JvmStatic
    fun copyAllowed(): Boolean = InuConfig.ALLOW_FORWARD_RESTRICTED.value

    @JvmStatic
    fun protectedChatsHint(): String = LocaleController.formatString(
        R.string.InuProtectedChatsMenuHint,
        LocaleController.getString(R.string.InuSettings),
        LocaleController.getString(R.string.InuRestrictedFeatures),
        LocaleController.getString(R.string.InuRestrictedContentMode),
    )

    @JvmStatic
    fun appendProtectedHint(base: CharSequence?): CharSequence {
        val hint = protectedChatsHint()
        if (base.isNullOrEmpty()) return hint
        return SpannableStringBuilder(base).append('\n').append(hint)
    }

    // entiny: check raw noforwards flags because isPeerNoForwards returns false when toggle is on
    internal fun isSourceNoForwards(controller: MessagesController, msg: MessageObject): Boolean {
        if (msg.messageOwner?.noforwards == true) return true
        val dialogId = msg.dialogId
        if (dialogId < 0) {
            val chat = controller.getChat(-dialogId) ?: return false
            val migratedTo = chat.migrated_to?.let { controller.getChat(it.channel_id) }
            return (migratedTo ?: chat).noforwards
        }
        val userFull = controller.getUserFull(dialogId) ?: return false
        return userFull.noforwards_peer_enabled || userFull.noforwards_my_enabled
    }

    // entiny: server rejects replies to protected messages from another chat, so the quote goes in as bold title + blockquote
    @JvmStatic
    fun restrictedReplyPrefix(
        account: Int,
        quote: ChatActivity.ReplyQuote?,
        peer: Long,
        entities: MutableList<TLRPC.MessageEntity>,
    ): String? {
        val source = quote?.message ?: return null
        val controller = MessagesController.getInstance(account)
        if (!InuConfig.ALLOW_FORWARD_RESTRICTED.value || source.dialogId == peer) return null
        if (!isSourceNoForwards(controller, source)) return null
        val text = (quote.text?.toString()?.takeIf { it.isNotEmpty() } ?: source.messageText?.toString()).orEmpty()
        val title = if (source.dialogId < 0) controller.getChat(-source.dialogId)?.title.orEmpty() else UserObject.getUserName(controller.getUser(source.dialogId))
        return quotePrefix(title, text, entities)
    }

    private const val MAX_DELETED_QUOTE = 300
    private var quotedAlbum = 0L

    // entiny: the server cannot reply to a message it no longer has, so a kept one is quoted as text
    @JvmStatic
    fun deletedReplyPrefix(
        account: Int,
        replyTo: MessageObject?,
        quote: ChatActivity.ReplyQuote?,
        topMessage: MessageObject?,
        params: HashMap<String, String>?,
        entities: MutableList<TLRPC.MessageEntity>,
    ): String? {
        if (!InuConfig.QUOTE_DELETED_REPLIES.value) return null
        val source = quote?.message ?: replyTo ?: return null
        if (source.id == topMessage?.id || !DeletedMessagesHelper.isKept(source)) return null
        val album = params?.get("groupId")?.toLongOrNull() ?: 0L
        if (album != 0L && album == quotedAlbum) return ""
        quotedAlbum = album
        var text = (quote?.text?.toString()?.takeIf { it.isNotEmpty() } ?: source.messageText?.toString()).orEmpty()
        if (text.length > MAX_DELETED_QUOTE) text = text.take(MAX_DELETED_QUOTE) + "…"
        val controller = MessagesController.getInstance(account)
        val sender = source.fromChatId
        val title = if (sender < 0) controller.getChat(-sender)?.title.orEmpty() else UserObject.getUserName(controller.getUser(sender))
        return quotePrefix(title, text, entities)
    }

    private fun quotePrefix(title: String, text: String, entities: MutableList<TLRPC.MessageEntity>): String {
        if (text.isEmpty() && title.isEmpty()) return ""
        val header = if (title.isEmpty()) "" else title + "\n"
        val body = if (text.isEmpty()) "" else text + "\n"
        val prefix = header + body
        entities.forEach { it.offset += prefix.length }
        entities.add(0, TLRPC.TL_messageEntityBlockquote().apply { offset = 0; length = header.length + text.length })
        if (title.isNotEmpty()) {
            entities.add(1, TLRPC.TL_messageEntityBold().apply { offset = 0; length = title.length })
        }
        return prefix
    }

    @JvmStatic
    fun splitRestrictedForward(messages: MutableList<MessageObject>, controller: MessagesController): ArrayList<MessageObject>? {
        var restricted: ArrayList<MessageObject>? = null
        val it = messages.iterator()
        while (it.hasNext()) {
            val msg = it.next()
            if (msg.id <= 0) continue
            if ((InuConfig.QUOTE_DELETED_REPLIES.value && DeletedMessagesHelper.isKept(msg)) ||
                (BurnHelper.isLocalCopy(msg) && (InuConfig.ALLOW_FORWARD_RESTRICTED.value || !isSourceNoForwards(controller, msg)))
            ) {
                if (restricted == null) restricted = ArrayList()
                restricted.add(msg)
                it.remove()
                continue
            }
            if (!InuConfig.ALLOW_FORWARD_RESTRICTED.value) continue
            // entiny: cloud view-once media joins the force-forward re-upload path when the one-time gate is bypassed
            val onceView = (msg.messageOwner?.media?.ttl_seconds ?: 0) != 0 &&
                SelfDestructHelper.shouldPreserveMedia(msg.dialogId) &&
                !DialogObject.isEncryptedDialog(msg.dialogId)
            if (!onceView) {
                if (msg.needDrawBluredPreview()) continue
                if ((msg.messageOwner?.media?.ttl_seconds ?: 0) != 0) continue
                if (DialogObject.isEncryptedDialog(msg.dialogId)) continue
                if (!isSourceNoForwards(controller, msg)) continue
            }
            if (restricted == null) restricted = ArrayList()
            restricted.add(msg)
            it.remove()
        }
        return restricted
    }

    @JvmStatic
    fun sendRestrictedForward(
        helper: SendMessagesHelper,
        account: Int,
        messages: List<MessageObject>,
        did: Long,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        threadMsg: MessageObject?,
        mono: Long,
        suggest: MessageSuggestionParams?,
        hideCaption: Boolean,
        payStars: Long,
    ) {
        val generation = InuHooks.slotGeneration(account)
        val limit = if (UserConfig.getInstance(account).isPremium) FileLoader.DEFAULT_MAX_FILE_SIZE_PREMIUM else FileLoader.DEFAULT_MAX_FILE_SIZE
        val (tooBig, fits) = messages.partition { (it.document?.size ?: 0L) > limit }
        // entiny: re-upload hits the account upload limit, so skip oversized files up front instead of a silent "!"
        if (tooBig.isNotEmpty()) showForwardToast(account, generation, LocaleController.formatString(R.string.InuForwardTooLarge, AndroidUtilities.formatFileSize(limit)))
        if (tooBig.isNotEmpty()) ForwardTransfers.current(account, generation)?.markFailed()
        val selection = ArrayList(fits)
        if (selection.isEmpty()) return
        val transfers = ForwardTransfers.current(account, generation)?.takeIf {
            payStars == 0L && suggest == null && scheduleRepeatPeriod == 0 && !DialogObject.isEncryptedDialog(did) &&
                selection.none { (it.messageOwner?.media?.ttl_seconds ?: 0) != 0 }
        }
        var confirmed = false
        fun submit(batch: List<MessageObject>) {
            restrictedForwardQueue.postRunnable {
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                val sendable = if (payStars == 0L && suggest == null) {
                    RestrictedReferenceSender.sendLeading(account, generation, batch, did, notify, scheduleDate, scheduleRepeatPeriod, threadMsg, mono, hideCaption, transfers)
                } else {
                    batch
                }
                if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
                if (sendable.isEmpty()) {
                    transfers?.let { AndroidUtilities.runOnUIThread { it.next() } }
                    return@postRunnable
                }
                val temporaryFiles = ArrayList<File>()
                var cancelled = false
                val files = awaitRestrictedMedia(account, sendable, temporaryFiles, generation,
                    confirm = if (transfers == null) null else { bytes ->
                        if (!confirmed) {
                            val loader = FileLoader.getInstance(account)
                            val remaining = selection.dropWhile { it !== batch.first() }.drop(batch.size)
                            val estimate = bytes + remaining.filter { needsMediaReupload(it) && localMediaFile(loader, it) == null }
                                .distinctBy { downloadKey(it) }.sumOf { it.document?.size ?: 0L }
                            confirmed = estimate <= LARGE_BATCH_BYTES || confirmLargeBatch(account, generation, estimate)
                        }
                        confirmed
                    },
                    onCancel = { cancelled = true },
                )
                if (cancelled && transfers != null) {
                    temporaryFiles.forEach { it.delete() }
                    AndroidUtilities.runOnUIThread { transfers.cancel() }
                    return@postRunnable
                }
                if (!InuHooks.isCurrentSlot(account, generation)) {
                    temporaryFiles.forEach { it.delete() }
                    return@postRunnable
                }
                val delivered = sendable.count { !needsMediaReupload(it) || files[it] != null }
                if (delivered < sendable.size) {
                    transfers?.markFailed()
                    showForwardToast(account, generation, LocaleController.formatString(R.string.InuForwardPartial, delivered, sendable.size))
                }
                val missingViewOnce = sendable.any { isCloudViewOnce(it) && needsMediaReupload(it) && files[it] == null }
                val receipt = transfers?.Receipt()
                val actions = buildForwardCopyActions(
                    helper, account, sendable, files, did, notify, scheduleDate, scheduleRepeatPeriod,
                    threadMsg, mono, suggest, hideCaption, payStars, receipt = receipt,
                )
                if (missingViewOnce) {
                    AndroidUtilities.runOnUIThread {
                        if (InuHooks.isCurrentSlot(account, generation)) ChatResendHelper.showOneTimeMediaError()
                    }
                }
                if (actions.isEmpty()) {
                    transfers?.markFailed()
                    transfers?.let { AndroidUtilities.runOnUIThread { it.next() } }
                    temporaryFiles.forEach { it.delete() }
                    return@postRunnable
                }
                AndroidUtilities.runOnUIThread {
                    if (!InuHooks.isCurrentSlot(account, generation)) {
                        temporaryFiles.forEach { it.delete() }
                        return@runOnUIThread
                    }
                    watchRestrictedForwardUploads(account, temporaryFiles)
                    if (receipt == null) actions.forEach { it.run() } else receipt.start(actions)
                }
            }
        }
        if (transfers == null) {
            submit(selection)
        } else {
            val units = RestrictedReferenceSender.splitUnits(selection)
            units.forEach { unit -> transfers.enqueue { submit(unit) } }
        }
    }

    internal fun buildForwardCopyActions(
        helper: SendMessagesHelper,
        account: Int,
        messages: List<MessageObject>,
        files: Map<MessageObject, File>,
        did: Long,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        threadMsg: MessageObject?,
        mono: Long,
        suggest: MessageSuggestionParams?,
        hideCaption: Boolean,
        payStars: Long,
        byReference: Boolean = false,
        receipt: ForwardTransfers.Receipt? = null,
    ): List<Runnable> {
        val actions = ArrayList<Runnable>()
        var index = 0
        while (index < messages.size) {
            val target = messages[index]
            val groupId = target.groupId
            var end = index + 1
            if (groupId != 0L) {
                while (end < messages.size && messages[end].groupId == groupId &&
                    messages[end].dialogId == target.dialogId) end++
            }

            val album = if (end - index > 1) {
                messages.subList(index, end).mapNotNull { msg ->
                    // entiny: exclude stickers and voice from albums to prevent replacing shared group DelayedMessage
                    if (msg.isAnyKindOfSticker || msg.isVoice || (!byReference && needsMediaReupload(msg) && files[msg] == null)) null
                    else ChatResendHelper.buildResendParams(
                        account, msg, did, null, threadMsg, notify, scheduleDate,
                        scheduleRepeatPeriod, hideCaption, files[msg], isCloudViewOnce(msg),
                    )?.takeIf { it.photo != null || it.document != null }
                        ?.let { params -> msg to params }
                }
            } else {
                emptyList<Pair<MessageObject, SendMessagesHelper.SendMessageParams>>()
            }

            if (album.size > 1 && album.size == end - index) {
                val newGroupId = Utilities.random.nextLong()
                album.forEachIndexed { i, (source, params) ->
                    params.hasMediaSpoilers = source.messageOwner.media?.spoiler == true
                    params.params = (params.params ?: HashMap<String, String>()).apply {
                        put("groupId", newGroupId.toString())
                        if (i == album.size - 1) put("final", "1")
                    }
                    params.monoForumPeer = mono
                    params.suggestionParams = suggest
                    // entiny: pass payStars explicitly because grouped send skips sendMessage's paid confirmation
                    params.payStars = payStars
                    receipt?.track(source, params)
                    actions.add(Runnable { helper.sendMessage(params) })
                }
            } else {
                for (i in index until end) {
                    val msg = messages[i]
                    if (!byReference && needsMediaReupload(msg) && files[msg] == null) continue
                    val prepared = album.firstOrNull { it.first === msg }?.second
                    if (prepared != null) {
                        prepared.monoForumPeer = mono
                        prepared.suggestionParams = suggest
                        prepared.payStars = payStars
                        prepared.hasMediaSpoilers = msg.messageOwner.media?.spoiler == true
                        receipt?.track(msg, prepared)
                        actions.add(Runnable { helper.sendMessage(prepared) })
                        continue
                    }
                    ChatResendHelper.buildResendAction(
                        helper, account, msg, did, null, threadMsg, null, notify, scheduleDate,
                        scheduleRepeatPeriod, mono, suggest, null, hideCaption, payStars, files[msg],
                        isCloudViewOnce(msg), allowRich = true, preserveMediaSpoilers = true,
                        onPrepared = { receipt?.track(msg, it) },
                        stickerScheduleDate = { receipt?.schedule(scheduleDate) ?: scheduleDate },
                    )?.let { actions.add(it) } ?: receipt?.markMissing()
                }
            }
            index = end
        }
        return actions
    }

    internal fun awaitRestrictedMedia(
        account: Int,
        messages: List<MessageObject>,
        temporaryFiles: MutableList<File>,
        generation: Long = InuHooks.slotGeneration(account),
        showForwardProgress: Boolean = true,
        confirm: ((Long) -> Boolean)? = null,
        onCancel: (() -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): Map<MessageObject, File> {
        val loader = FileLoader.getInstance(account)
        val resolved = HashMap<MessageObject, File>()
        var pending = LinkedHashMap<String, MessageObject>()
        // entiny: posts that share one file download it once and all get the result
        val siblings = HashMap<String, MutableList<MessageObject>>()

        for (msg in messages) {
            if (!InuHooks.isCurrentSlot(account, generation) || isCancelled?.invoke() == true) return emptyMap()
            if (!needsMediaReupload(msg)) continue
            val existing = localMediaFile(loader, msg)
            if (existing != null) {
                val ready = forwardableMediaFile(existing, temporaryFiles)
                if (ready != null) {
                    resolved[msg] = ready
                    continue
                }
            }
            val key = downloadKey(msg) ?: continue
            siblings.getOrPut(key) { ArrayList() }.add(msg)
            pending.putIfAbsent(key, msg)
        }
        if (pending.isEmpty()) return resolved

        val totalBytes = pending.values.sumOf { it.document?.size ?: 0L }
        if (showForwardProgress && !(confirm?.invoke(totalBytes) ?: (totalBytes <= LARGE_BATCH_BYTES || confirmLargeBatch(account, generation, totalBytes)))) {
            onCancel?.invoke()
            return resolved
        }
        val progress = if (showForwardProgress) RestrictedForwardProgress(totalBytes, pending.size).also { it.start() } else null
        try {
            // entiny: one retry for files that failed, then the rest goes on without them
            repeat(2) {
                if (pending.isEmpty() || progress?.canceled == true || isCancelled?.invoke() == true || !InuHooks.isCurrentSlot(account, generation)) return@repeat
                val loadedNow = downloadPass(account, generation, loader, pending, progress, isCancelled)
                if (!InuHooks.isCurrentSlot(account, generation) || isCancelled?.invoke() == true) return emptyMap()
                val failed = LinkedHashMap<String, MessageObject>()
                for ((key, msg) in pending) {
                    // entiny: path DB lags behind fileLoaded, so fall back to the file the notification delivered
                    val file = localMediaFile(loader, msg) ?: loadedNow[key]?.takeIf { usableMediaFile(it, msg) }
                    val usable = file?.let { forwardableMediaFile(it, temporaryFiles) }
                    if (usable != null) siblings[key].orEmpty().forEach { resolved[it] = usable } else failed[key] = msg
                }
                pending = failed
            }
        } finally {
            if (progress?.canceled == true) onCancel?.invoke()
            progress?.finish()
        }
        return resolved
    }

    private fun downloadPass(
        account: Int,
        generation: Long,
        loader: FileLoader,
        pending: Map<String, MessageObject>,
        progress: RestrictedForwardProgress?,
        isCancelled: (() -> Boolean)?,
    ): Map<String, File> {
        val waiter = MediaDownloadWaiter(account, generation, pending.keys, progress, isCancelled)
        // entiny: subscribe NotificationCenter observer on main thread before starting downloads to close race
        AndroidUtilities.runOnUIThread {
            if (!InuHooks.isCurrentSlot(account, generation) || isCancelled?.invoke() == true) return@runOnUIThread
            waiter.subscribe()
            for ((key, msg) in pending) {
                if (localMediaFile(loader, msg) != null || !startMediaLoad(loader, msg)) {
                    waiter.complete(key)
                }
            }
            waiter.settle()
        }
        waiter.await(RESTRICTED_FORWARD_TIMEOUT_MS)
        if (progress?.canceled == true || isCancelled?.invoke() == true) AndroidUtilities.runOnUIThread {
            if (InuHooks.isCurrentSlot(account, generation)) pending.values.forEach { cancelMediaLoad(loader, it) }
        }
        return pending.keys.mapNotNull { key -> waiter.loadedFile(key)?.let { key to it } }.toMap()
    }

    private fun confirmLargeBatch(account: Int, generation: Long, totalBytes: Long): Boolean {
        val activity = LaunchActivity.instance ?: return true
        val latch = CountDownLatch(1)
        var confirmed = false
        var dialog: AlertDialog? = null
        AndroidUtilities.runOnUIThread {
            if (!InuHooks.isCurrentSlot(account, generation)) {
                latch.countDown()
                return@runOnUIThread
            }
            dialog = AlertDialog.Builder(activity)
                .setTitle(LocaleController.getString(R.string.InuForwardLargeTitle))
                .setMessage(LocaleController.formatString(R.string.InuForwardLargeText, AndroidUtilities.formatFileSize(totalBytes)))
                .setPositiveButton(LocaleController.getString(R.string.Continue)) { _, _ -> confirmed = true }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .create()
                .also {
                    it.setOnDismissListener { latch.countDown() }
                    it.show()
                }
        }
        val end = SystemClock.uptimeMillis() + LARGE_BATCH_ASK_TIMEOUT_MS
        while (InuHooks.isCurrentSlot(account, generation) && SystemClock.uptimeMillis() < end) {
            if (latch.await(250L, TimeUnit.MILLISECONDS)) return confirmed && InuHooks.isCurrentSlot(account, generation)
        }
        AndroidUtilities.runOnUIThread { dialog?.dismiss() }
        return false
    }

    private fun cancelMediaLoad(loader: FileLoader, message: MessageObject) {
        val media = message.messageOwner?.media ?: return
        (media.document as? TLRPC.TL_document)?.let { loader.cancelLoadFile(it); return }
        fullPhotoSize(media)?.let { loader.cancelLoadFile(it) }
    }

    internal fun reportTransferFailure(account: Int, generation: Long) {
        showForwardToast(account, generation, LocaleController.getString(R.string.ErrorOccurred))
    }

    private fun showForwardToast(account: Int, generation: Long, text: String) {
        AndroidUtilities.runOnUIThread {
            if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
            android.widget.Toast.makeText(ApplicationLoader.applicationContext, text, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    internal fun decryptToTemp(source: File, temporaryFiles: MutableList<File>): File? =
        forwardableMediaFile(source, temporaryFiles)

    private fun forwardableMediaFile(source: File, temporaryFiles: MutableList<File>): File? {
        if (!source.name.endsWith(".enc")) return source
        val keyFile = File(FileLoader.getInternalCacheDir(), source.name + ".key")
        if (!keyFile.exists()) return null
        val cacheDir = File(FileLoader.getInternalCacheDir(), "inu_forward_once")
        if (!cacheDir.exists() && !cacheDir.mkdirs()) return null
        val extension = source.name.removeSuffix(".enc").substringAfterLast('.', "")
        val target = File(cacheDir, "${UUID.randomUUID()}${if (extension.isEmpty()) "" else ".$extension"}")
        if (!ChatResendHelper.decryptOneTimeFile(source, keyFile, target)) {
            target.delete()
            return null
        }
        temporaryFiles.add(target)
        return target
    }

    private fun watchRestrictedForwardUploads(account: Int, files: List<File>) {
        if (files.isEmpty()) return
        val pending = files.mapTo(HashSet()) { it.absolutePath }
        val center = NotificationCenter.getInstance(account)
        lateinit var observer: NotificationCenter.NotificationCenterDelegate
        var finished = false
        val finish = object : Runnable {
            override fun run() {
                if (finished) return
                finished = true
                AndroidUtilities.cancelRunOnUIThread(this)
                pendingUploads[account]?.let {
                    it.remove(this)
                    if (it.isEmpty()) pendingUploads.remove(account)
                }
                center.removeObserver(observer, NotificationCenter.fileUploaded)
                center.removeObserver(observer, NotificationCenter.fileUploadFailed)
                files.forEach { it.delete() }
            }
        }
        observer = NotificationCenter.NotificationCenterDelegate { _, _, args ->
            val path = args.getOrNull(0) as? String ?: return@NotificationCenterDelegate
            if (pending.remove(File(path).absolutePath) && pending.isEmpty()) finish.run()
        }
        pendingUploads.getOrPut(account) { HashSet() }.add(finish)
        center.addObserver(observer, NotificationCenter.fileUploaded)
        center.addObserver(observer, NotificationCenter.fileUploadFailed)
        AndroidUtilities.runOnUIThread(finish, 24 * 60 * 60 * 1000L)
    }

    private fun needsMediaReupload(message: MessageObject): Boolean {
        if (message.isAnyKindOfSticker) return false
        val media = message.messageOwner?.media ?: return false
        return media.photo is TLRPC.TL_photo || media.document is TLRPC.TL_document
    }

    private fun isCloudViewOnce(message: MessageObject): Boolean {
        val media = message.messageOwner?.media ?: return false
        return media.ttl_seconds != 0 &&
            SelfDestructHelper.shouldBypassOneTimeGate(message.dialogId) &&
            !DialogObject.isEncryptedDialog(message.dialogId) &&
            (media.photo is TLRPC.TL_photo || media.document is TLRPC.TL_document)
    }

    private fun localMediaFile(loader: FileLoader, message: MessageObject): File? {
        val attach = message.messageOwner?.attachPath?.takeIf { it.isNotEmpty() }?.let { File(it) }
        if (attach != null && usableMediaFile(attach, message)) return attach
        loader.getPathToMessage(message.messageOwner)?.takeIf { usableMediaFile(it, message) }?.let { return it }
        val cache = loader.getPathToMessage(message.messageOwner, true, true) ?: return null
        if (usableMediaFile(cache, message)) return cache
        return if (message.shouldEncryptPhotoOrVideo() && cache.path.isNotEmpty()) File(cache.path + ".enc").takeIf { usableMediaFile(it, message) } else null
    }

    private fun usableMediaFile(file: File, message: MessageObject): Boolean {
        if (!file.isFile || !file.canRead() || file.length() == 0L) return false
        if (file.name.endsWith(".enc")) return File(FileLoader.getInternalCacheDir(), file.name + ".key").isFile
        val size = message.messageOwner?.media?.document?.size ?: 0L
        return size <= 0L || file.length() == size
    }

    private fun downloadKey(message: MessageObject): String? {
        val media = message.messageOwner?.media ?: return null
        (media.document as? TLRPC.TL_document)?.let { return FileLoader.getAttachFileName(it) }
        return fullPhotoSize(media)?.let { FileLoader.getAttachFileName(it) }
    }

    // entiny: match the photo size FileLoader.getPathToMessage resolves so download and lookup paths align
    private fun fullPhotoSize(media: TLRPC.MessageMedia): TLRPC.PhotoSize? {
        val photo = media.photo as? TLRPC.TL_photo ?: return null
        return FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true)
    }

    private fun startMediaLoad(loader: FileLoader, message: MessageObject): Boolean {
        val media = message.messageOwner?.media ?: return false
        val cacheType = if (message.shouldEncryptPhotoOrVideo()) 2 else 0
        val document = media.document as? TLRPC.TL_document
        if (document != null) {
            loader.loadFile(document, message, FileLoader.PRIORITY_NORMAL, cacheType)
            return true
        }
        val photo = media.photo as? TLRPC.TL_photo ?: return false
        val size = fullPhotoSize(media) ?: return false
        val location = ImageLocation.getForPhoto(size, photo) ?: return false
        loader.loadFile(location, message, null, FileLoader.PRIORITY_NORMAL, cacheType)
        return true
    }

    private class MediaDownloadWaiter(
        private val account: Int,
        private val generation: Long,
        keys: Collection<String>,
        private val progress: RestrictedForwardProgress? = null,
        private val isCancelled: (() -> Boolean)? = null,
    ) : NotificationCenter.NotificationCenterDelegate {
        private val pending = HashSet(keys)
        private val latch = CountDownLatch(1)
        private val loaded = java.util.concurrent.ConcurrentHashMap<String, File>()

        fun loadedFile(key: String): File? = loaded[key]?.takeIf { it.isFile && it.length() > 0L }

        fun subscribe() {
            val center = NotificationCenter.getInstance(account)
            center.addObserver(this, NotificationCenter.fileLoaded)
            center.addObserver(this, NotificationCenter.fileLoadFailed)
            center.addObserver(this, NotificationCenter.fileLoadProgressChanged)
        }

        fun complete(key: String) {
            pending.remove(key)
        }

        fun settle() {
            if (pending.isNotEmpty()) return
            unsubscribe()
            latch.countDown()
        }

        fun await(timeoutMs: Long) {
            val end = SystemClock.uptimeMillis() + timeoutMs
            while (!latch.await(250, TimeUnit.MILLISECONDS)) {
                if (!InuHooks.isCurrentSlot(account, generation) || progress?.canceled == true || isCancelled?.invoke() == true || SystemClock.uptimeMillis() > end) break
            }
            AndroidUtilities.runOnUIThread { unsubscribe() }
        }

        private fun unsubscribe() {
            val center = NotificationCenter.getInstance(account)
            center.removeObserver(this, NotificationCenter.fileLoaded)
            center.removeObserver(this, NotificationCenter.fileLoadFailed)
            center.removeObserver(this, NotificationCenter.fileLoadProgressChanged)
        }

        // entiny: treat load failure like completion so caller falls back to by-reference send instead of stalling
        override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
            if (!InuHooks.isCurrentSlot(account, generation)) return
            val key = args.getOrNull(0) as? String ?: return
            if (id == NotificationCenter.fileLoadProgressChanged) {
                (args.getOrNull(1) as? Long)?.let { progress?.update(key, it) }
                return
            }
            (args.getOrNull(1) as? File)?.let { loaded[key] = it }
            if (!pending.remove(key)) return
            settle()
        }
    }
}
