package desu.inugram.callrec

import android.content.Context
import android.media.MediaMetadataRetriever
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CallRecordingStorage {
    class Recording(val file: File, val peerName: String, val date: Long, val size: Long, val peerAccount: Int, val peerId: Long) {
        val durationMs: Long get() = durationOf(file)
        val isVideo: Boolean get() = file.name.endsWith(".$VIDEO_EXTENSION")
        val mimeType: String get() = mimeOf(file)
    }

    val KEEP_DAYS_OPTIONS = intArrayOf(0, 7, 30, 90)

    const val EXTENSION = "m4a"
    const val VIDEO_EXTENSION = "mp4"
    const val OPUS_EXTENSION = "ogg"
    private const val FOLDER = "call_recordings"
    private const val PARTIAL = ".partial"
    private const val DATE_FORMAT = "yyyy-MM-dd HH.mm"
    private const val DURATIONS_PREF = "call_rec_durations"
    private const val PEERS_PREF = "call_rec_peers"
    private val stampPattern = Regex(" (\\d{4}-\\d{2}-\\d{2}) (\\d{2})\\.(\\d{2})( \\d+)?$")

    val directory: File
        get() = File(ApplicationLoader.getFilesDirFixed(), FOLDER).also { it.mkdirs() }

    val partialDirectory: File
        get() = File(directory, PARTIAL).also { it.mkdirs() }

    fun newPartialFile(extension: String): File = File(partialDirectory, "${System.currentTimeMillis()}-${(Math.random() * 1e6).toInt()}.$extension")

    fun finalFile(peerName: String, date: Long, extension: String = EXTENSION): File {
        val name = sanitize(peerName).ifEmpty { "Call" }
        val stamp = SimpleDateFormat(DATE_FORMAT, Locale.US).format(Date(date))
        var candidate = File(directory, "$name $stamp.$extension")
        var n = 2
        while (candidate.exists()) {
            candidate = File(directory, "$name $stamp $n.$extension")
            n++
        }
        return candidate
    }

    fun mimeOf(file: File): String = when (file.extension) {
        VIDEO_EXTENSION -> "video/mp4"
        OPUS_EXTENSION -> "audio/ogg"
        else -> "audio/mp4"
    }

    private fun isRecordingFile(f: File): Boolean =
        f.isFile && (f.name.endsWith(".$EXTENSION") || f.name.endsWith(".$VIDEO_EXTENSION") || f.name.endsWith(".$OPUS_EXTENSION"))

    private fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "").trim().take(60)

    fun list(): List<Recording> {
        val files = directory.listFiles { f -> isRecordingFile(f) } ?: return emptyList()
        val peers = peerPrefs().all
        return files.map { f ->
            val base = f.name.substringBeforeLast('.')
            val m = stampPattern.find(base)
            val peer = if (m != null) base.substring(0, m.range.first).trim().ifEmpty { base } else base
            val date = if (m != null) parseStamp(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: f.lastModified() else f.lastModified()

            val ids = (peers[f.name] as? String)?.split(':')
            val peerAccount = ids?.getOrNull(0)?.toIntOrNull() ?: 0
            val peerId = ids?.getOrNull(1)?.toLongOrNull() ?: 0L
            Recording(f, peer, date, f.length(), peerAccount, peerId)
        }.sortedByDescending { it.date }
    }

    private fun parseStamp(day: String, hour: String, minute: String): Long? = try {
        SimpleDateFormat(DATE_FORMAT, Locale.US).parse("$day $hour.$minute")?.time
    } catch (e: Exception) {
        null
    }

    fun totalSize(): Long = list().sumOf { it.size }

    fun prune(): Int {
        val days = InuConfig.CALL_REC_KEEP_DAYS.value
        if (days <= 0) return 0
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val old = list().filter { it.date < cutoff }
        old.forEach { delete(it) }
        if (old.isNotEmpty()) FileLog.d("CallRecording: pruned ${old.size} recordings older than $days days")
        CallRecordingMirror.prune(cutoff)
        return old.size
    }

    fun count(): Int = directory.listFiles { f -> isRecordingFile(f) }?.size ?: 0

    private fun shareFile(file: File): File {
        val folder = File(ApplicationLoader.getFilesDirFixed(), "cache/call-share")
        val key = java.util.UUID.nameUUIDFromBytes((file.name + ":" + file.lastModified()).toByteArray())
        return File(folder, "$key.${file.extension}")
    }

    @Synchronized
    fun shareUri(file: File): android.net.Uri {
        require(file.canonicalFile.parentFile == directory.canonicalFile && isRecordingFile(file))
        val selected = shareFile(file)
        selected.parentFile?.mkdirs()
        if (!selected.exists()) android.system.Os.link(file.absolutePath, selected.absolutePath)
        val context = ApplicationLoader.applicationContext
        return androidx.core.content.FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", selected)
    }

    @Synchronized
    fun delete(recording: Recording): Boolean {
        shareFile(recording.file).delete()
        forgetDuration(recording.file)
        peerPrefs().edit().remove(recording.file.name).apply()
        return recording.file.delete()
    }

    private fun peerPrefs() = ApplicationLoader.applicationContext.getSharedPreferences(PEERS_PREF, Context.MODE_PRIVATE)

    fun rememberPeer(file: File, account: Int, userId: Long) {
        if (userId == 0L) return
        peerPrefs().edit().putString(file.name, "$account:$userId").apply()
    }

    fun deleteAll() {
        list().forEach { delete(it) }
    }

    fun recover() {
        partialDirectory.listFiles { f -> f.isFile && (f.name.endsWith(".$VIDEO_EXTENSION") || f.name.endsWith(".$OPUS_EXTENSION")) }?.forEach { stale ->
            if (!CallAudioRecorder.isWriting(stale)) stale.delete()
        }
        val leftovers = partialDirectory.listFiles { f -> f.isFile && f.name.endsWith(".aac") } ?: return
        for (aac in leftovers) {
            if (CallAudioRecorder.isWriting(aac)) continue
            try {
                val target = finalFile("Call", aac.lastModified())
                if (aac.length() > 0 && AacRemux.toM4a(aac, target)) {
                    FileLog.d("CallRecording: recovered ${target.name}")
                }
            } catch (e: Exception) {
                FileLog.e(e)
            }
            aac.delete()
        }
    }

    private val durationCache = HashMap<String, Long>()

    private fun durationPrefs() = ApplicationLoader.applicationContext.getSharedPreferences(DURATIONS_PREF, Context.MODE_PRIVATE)

    fun rememberDuration(file: File, ms: Long) {
        synchronized(durationCache) { durationCache[file.name] = ms }
        durationPrefs().edit().putLong(file.name, ms).apply()
    }

    private fun forgetDuration(file: File) {
        synchronized(durationCache) { durationCache.remove(file.name) }
        durationPrefs().edit().remove(file.name).apply()
    }

    fun durationOf(file: File): Long {
        synchronized(durationCache) { durationCache[file.name]?.let { return it } }
        val stored = durationPrefs().getLong(file.name, -1L)
        if (stored >= 0) {
            synchronized(durationCache) { durationCache[file.name] = stored }
            return stored
        }
        val measured = try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(file.absolutePath)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally {
                r.release()
            }
        } catch (e: Exception) {
            0L
        }
        rememberDuration(file, measured)
        return measured
    }
}
