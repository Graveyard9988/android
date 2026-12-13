package desu.inugram.helpers.media

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import desu.inugram.InuHooks
import desu.inugram.helpers.restrictions.RestrictedFeaturesHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

object MediaShareHelper {
    private const val SHARE_DIR = "cache/inu_share"
    private const val LEGACY_SHARE_DIR = "cache/inu_share_once"
    private const val STAGE_TTL_MS = 24 * 60 * 60 * 1000L
    private const val GALLERY_SCRATCH_TTL_MS = 60 * 1000L
    private const val SPINNER_DELAY_MS = 200L

    @JvmStatic
    fun canShareExternally(message: MessageObject?): Boolean {
        if (message == null || message.isAnyKindOfSticker || message.isSecretMedia() || message.isVoiceOnce() || message.isRoundOnce()) {
            return false
        }
        if (message.type == MessageObject.TYPE_PAID_MEDIA || message.hasRevealedExtendedMedia() || message.needDrawBluredPreview()) {
            return false
        }
        if (message.isSponsored || message.isExpiredStory) return false
        val media = message.messageOwner?.media ?: return false
        return (media is TLRPC.TL_messageMediaPhoto && media.photo is TLRPC.TL_photo) ||
            (media is TLRPC.TL_messageMediaDocument && media.document is TLRPC.TL_document)
    }

    @JvmStatic
    fun shareMessage(activity: Activity?, account: Int, message: MessageObject?) {
        shareMessage(activity, account, message, null)
    }

    @JvmStatic
    fun shareMessage(activity: Activity?, account: Int, message: MessageObject?, onMissing: Runnable?) {
        if (activity == null || message == null) return
        val local = resolveLocalFile(account, message)
        if (local != null && !local.name.endsWith(".enc")) {
            val directUri = fileProviderUri(activity, local)
            if (directUri != null) {
                launchChooser(activity, local, directUri, resolveMimeType(message, local))
                return
            }
        }
        if (local == null && !isDownloadable(message)) {
            if (onMissing != null) onMissing.run() else showError()
            return
        }

        val generation = InuHooks.slotGeneration(account)
        val cancelled = AtomicBoolean(false)
        val progress = if (local == null) {
            AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER).apply {
                setCanCancel(true)
                setOnCancelListener { cancelled.set(true) }
                showDelayed(SPINNER_DELAY_MS)
            }
        } else {
            null
        }

        RestrictedFeaturesHelper.restrictedForwardQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation) || cancelled.get()) {
                AndroidUtilities.runOnUIThread { progress?.dismiss() }
                return@postRunnable
            }
            val temporaryFiles = ArrayList<File>()
            val source = when {
                local != null && !local.name.endsWith(".enc") -> local
                local != null -> RestrictedFeaturesHelper.decryptToTemp(local, temporaryFiles)
                else -> RestrictedFeaturesHelper.awaitRestrictedMedia(
                    account,
                    listOf(message),
                    temporaryFiles,
                    generation,
                    showForwardProgress = false,
                    isCancelled = { cancelled.get() },
                )[message]
            }
            if (!InuHooks.isCurrentSlot(account, generation) || cancelled.get()) {
                temporaryFiles.forEach { it.delete() }
                AndroidUtilities.runOnUIThread { progress?.dismiss() }
                return@postRunnable
            }
            var stagedEntry: File? = null
            val shareFile = when {
                source == null || !source.exists() -> null
                source !in temporaryFiles && !source.name.endsWith(".enc") && fileProviderUri(activity, source) != null -> source
                else -> stageForShare(activity.filesDir, source, preferredFileName(message, source))?.also { stagedEntry = it }
            }
            temporaryFiles.forEach { it.delete() }

            AndroidUtilities.runOnUIThread {
                progress?.dismiss()
                if (!InuHooks.isCurrentSlot(account, generation) || cancelled.get() || activity.isFinishing || activity.isDestroyed) {
                    stagedEntry?.parentFile?.deleteRecursively()
                    return@runOnUIThread
                }
                if (shareFile == null || !shareFile.exists()) {
                    if (onMissing != null && local == null) onMissing.run() else showError()
                    return@runOnUIThread
                }
                val uri = fileProviderUri(activity, shareFile)
                if (uri == null) {
                    stagedEntry?.parentFile?.deleteRecursively()
                    showError()
                    return@runOnUIThread
                }
                launchChooser(activity, shareFile, uri, resolveMimeType(message, shareFile))
            }
        }
    }

    /**
     * Hands several photos, videos or files to the share sheet as one share. Files already on the phone go
     * straight in; the rest are fetched the way a single share does it, and one that never arrives is left out.
     */
    @JvmStatic
    fun shareMessages(activity: Activity?, account: Int, messages: List<MessageObject>) {
        if (activity == null) return
        val items = messages.filter { canShareExternally(it) }
        if (items.isEmpty()) {
            showError()
            return
        }
        if (items.size == 1) {
            shareMessage(activity, account, items[0])
            return
        }
        val generation = InuHooks.slotGeneration(account)
        val cancelled = AtomicBoolean(false)
        val progress = AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER).apply {
            setCanCancel(true)
            setOnCancelListener { cancelled.set(true) }
            showDelayed(SPINNER_DELAY_MS)
        }
        RestrictedFeaturesHelper.restrictedForwardQueue.postRunnable {
            val temporaryFiles = ArrayList<File>()
            val current = { InuHooks.isCurrentSlot(account, generation) && !cancelled.get() }
            val sources = LinkedHashMap<MessageObject, File>()
            val missing = ArrayList<MessageObject>()
            if (current()) {
                for (message in items) {
                    val local = resolveLocalFile(account, message)
                    val plain = if (local == null) null else RestrictedFeaturesHelper.decryptToTemp(local, temporaryFiles)
                    if (plain != null) sources[message] = plain else missing.add(message)
                }
            }
            if (missing.isNotEmpty() && current()) {
                val fetched = RestrictedFeaturesHelper.awaitRestrictedMedia(
                    account,
                    missing,
                    temporaryFiles,
                    generation,
                    showForwardProgress = false,
                    isCancelled = { cancelled.get() },
                )
                for (message in missing) fetched[message]?.let { sources[message] = it }
            }
            val prepared = ArrayList<Pair<File, String>>()
            if (current()) {
                for ((message, source) in sources) {
                    if (!source.exists()) continue
                    val direct = source !in temporaryFiles && fileProviderUri(activity, source) != null
                    val shareFile = if (direct) source else stageForShare(activity.filesDir, source, preferredFileName(message, source))
                    if (shareFile != null) prepared.add(shareFile to resolveMimeType(message, shareFile))
                }
            }
            temporaryFiles.forEach { it.delete() }
            AndroidUtilities.runOnUIThread {
                progress.dismiss()
                if (!InuHooks.isCurrentSlot(account, generation) || cancelled.get() || activity.isFinishing || activity.isDestroyed) {
                    return@runOnUIThread
                }
                if (prepared.isEmpty()) {
                    showError()
                    return@runOnUIThread
                }
                launchMultipleChooser(activity, prepared)
            }
        }
    }

    @JvmStatic
    fun shareFile(activity: Activity?, file: File?, mimeType: String?): Boolean {
        if (activity == null || file == null || !file.exists() || file.length() <= 0L) return false
        val mime = mimeType?.takeIf { it.isNotBlank() } ?: mimeFromExtension(file.extension) ?: "image/jpeg"
        if (!file.name.endsWith(".enc")) {
            val directUri = fileProviderUri(activity, file)
            if (directUri != null) {
                launchChooser(activity, file, directUri, mime)
                return true
            }
        }
        Utilities.globalQueue.postRunnable {
            val temporaryFiles = ArrayList<File>()
            val plain = if (file.name.endsWith(".enc")) RestrictedFeaturesHelper.decryptToTemp(file, temporaryFiles) else file
            val staged = plain?.let { stageForShare(activity.filesDir, it, it.name.removeSuffix(".enc")) }
            temporaryFiles.forEach { it.delete() }
            AndroidUtilities.runOnUIThread {
                if (activity.isFinishing || activity.isDestroyed) {
                    staged?.parentFile?.deleteRecursively()
                    return@runOnUIThread
                }
                val uri = staged?.let { fileProviderUri(activity, it) }
                if (staged != null && uri != null) {
                    launchChooser(activity, staged, uri, mime)
                } else {
                    staged?.parentFile?.deleteRecursively()
                    showError()
                }
            }
        }
        return true
    }

    internal fun saveUncachedPhotosToGallery(
        fragment: BaseFragment,
        photos: List<MessageObject>,
        onDone: (Int) -> Unit,
    ) {
        val parent = fragment.parentActivity ?: run {
            onDone(0)
            return
        }
        val account = fragment.currentAccount
        val generation = InuHooks.slotGeneration(account)
        val cancelled = AtomicBoolean(false)
        val progress = AlertDialog(parent, AlertDialog.ALERT_TYPE_SPINNER).apply {
            setCanCancel(true)
            setOnCancelListener { cancelled.set(true) }
            showDelayed(SPINNER_DELAY_MS)
        }

        RestrictedFeaturesHelper.restrictedForwardQueue.postRunnable {
            val temporaryFiles = ArrayList<File>()
            val files = if (InuHooks.isCurrentSlot(account, generation) && !cancelled.get()) {
                RestrictedFeaturesHelper.awaitRestrictedMedia(
                    account,
                    photos,
                    temporaryFiles,
                    generation,
                    showForwardProgress = false,
                    isCancelled = { cancelled.get() },
                )
            } else {
                emptyMap()
            }

            val prepared = ArrayList<Triple<MessageObject, File, File?>>(files.size)
            if (InuHooks.isCurrentSlot(account, generation) && !cancelled.get()) {
                val externalCache = FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE)
                for (msg in photos) {
                    val source = files[msg] ?: continue
                    if (!source.exists()) continue
                    if (source in temporaryFiles || AndroidUtilities.isInternalUri(Uri.fromFile(source))) {
                        // entiny: MediaController.saveFile rejects internal app paths, so copy to external cache first
                        val ext = source.extension.ifEmpty { "jpg" }
                        val scratch = externalCache?.let { File(it, "inu_gallery_${UUID.randomUUID()}.$ext") } ?: continue
                        val copied = runCatching { source.copyTo(scratch, overwrite = true); true }.getOrDefault(false)
                        if (copied) prepared.add(Triple(msg, scratch, scratch)) else scratch.delete()
                    } else {
                        prepared.add(Triple(msg, source, null))
                    }
                }
            }
            temporaryFiles.forEach { it.delete() }

            AndroidUtilities.runOnUIThread {
                progress.dismiss()
                val activity = fragment.parentActivity
                if (!InuHooks.isCurrentSlot(account, generation) || cancelled.get() || activity == null) {
                    prepared.forEach { it.third?.delete() }
                    onDone(0)
                    return@runOnUIThread
                }
                for ((msg, file, scratch) in prepared) {
                    val name = SavedMediaNameHelper.name(msg, file.absolutePath, null, false)
                    MediaController.saveFile(
                        file.absolutePath,
                        activity,
                        0,
                        name,
                        null,
                        { scratch?.delete() },
                        false,
                    )
                    if (scratch != null) {
                        Utilities.globalQueue.postRunnable({ scratch.delete() }, GALLERY_SCRATCH_TTL_MS)
                    }
                }
                onDone(prepared.size)
            }
        }
    }

    private fun isDownloadable(message: MessageObject): Boolean {
        val media = message.messageOwner?.media ?: return false
        return media.photo is TLRPC.TL_photo || media.document is TLRPC.TL_document
    }

    private fun resolveLocalFile(account: Int, message: MessageObject): File? {
        val owner = message.messageOwner ?: return null
        val attach = owner.attachPath?.takeIf { it.isNotEmpty() }?.let(::File)
        if (attach != null && attach.exists() && attach.length() > 0L) return attach
        val loader = FileLoader.getInstance(account)
        val path = loader.getPathToMessage(owner)
        if (path != null && path.exists() && path.length() > 0L) return path
        if (path != null) {
            val cached = FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE)?.let { File(it, path.name) }
            if (cached != null && cached.exists() && cached.length() > 0L) return cached
        }
        val encrypted = loader.getPathToMessage(owner, true, true)
        if (encrypted != null && encrypted.exists() && encrypted.length() > 0L) return encrypted
        return null
    }

    private fun fileProviderUri(activity: Activity, file: File): Uri? = runCatching {
        FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", file)
    }.getOrNull()

    private fun resolveMimeType(message: MessageObject, file: File): String {
        if (!message.isLivePhoto) {
            message.document?.mime_type?.takeIf { it.isNotBlank() }?.let { return it }
        }
        if (message.isVideo || message.isRoundVideo) return "video/mp4"
        mimeFromExtension(file.extension)?.let { return it }
        if (message.isPhoto) return "image/jpeg"
        return message.mimeType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
    }

    private fun mimeFromExtension(ext: String): String? {
        val lower = ext.lowercase(Locale.US)
        if (lower.isEmpty()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(lower)
    }

    private fun preferredFileName(message: MessageObject, source: File): String {
        val doc = if (message.isLivePhoto) null else message.document
        val docName = doc?.let { FileLoader.getDocumentFileName(it) }?.takeIf { it.isNotBlank() }
        val raw = (docName ?: source.name.removeSuffix(".enc")).ifBlank { "media" }
        val clean = raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim('.', ' ')
        val base = clean.ifEmpty { "media" }
        if (base.contains('.')) return base
        val ext = FileLoader.getExtensionByMimeType(doc?.mime_type)
            ?.takeIf { it.isNotEmpty() }
            ?: if (message.isPhoto) ".jpg" else if (message.isVideo || message.isRoundVideo) ".mp4" else ""
        return base + ext
    }

    // entiny: stage under files/cache because stock provider_paths.xml exposes files-path /cache/ but not context.getCacheDir()
    private fun stageForShare(filesDir: File, source: File, fileName: String): File? {
        return runCatching {
            val root = File(filesDir, SHARE_DIR)
            if (!root.exists() && !root.mkdirs()) return@runCatching null
            pruneStale(root)
            pruneStale(File(filesDir, LEGACY_SHARE_DIR))
            val bucket = File(root, UUID.randomUUID().toString())
            if (!bucket.mkdirs()) return@runCatching null
            val target = File(bucket, fileName)
            source.copyTo(target, overwrite = true)
            Utilities.globalQueue.postRunnable({ bucket.deleteRecursively() }, STAGE_TTL_MS)
            target
        }.getOrNull()
    }

    private fun pruneStale(dir: File) {
        if (!dir.isDirectory) return
        val cutoff = System.currentTimeMillis() - STAGE_TTL_MS
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
    }

    private fun launchChooser(activity: Activity, file: File, uri: Uri, mime: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(activity.contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivityForResult(
                Intent.createChooser(intent, LocaleController.getString(R.string.ShareFile)),
                500,
            )
        }.onFailure {
            FileLog.e(it)
            showError()
        }
    }

    private fun launchMultipleChooser(activity: Activity, files: List<Pair<File, String>>) {
        runCatching {
            val uris = ArrayList<Uri>()
            for ((file, _) in files) fileProviderUri(activity, file)?.let { uris.add(it) }
            if (uris.isEmpty()) {
                showError()
                return
            }
            val kinds = files.map { it.second.substringBefore('/') }.distinct()
            val clip = ClipData.newUri(activity.contentResolver, "media", uris[0])
            for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
            val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = if (kinds.size == 1) kinds[0] + "/*" else "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivityForResult(
                Intent.createChooser(intent, LocaleController.getString(R.string.ShareFile)),
                500,
            )
        }.onFailure {
            FileLog.e(it)
            showError()
        }
    }

    private fun showError() {
        Toast.makeText(
            ApplicationLoader.applicationContext,
            R.string.ErrorOccurred,
            Toast.LENGTH_SHORT,
        ).show()
    }
}
