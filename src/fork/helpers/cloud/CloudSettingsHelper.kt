package desu.inugram.helpers.cloud

import android.content.SharedPreferences
import android.os.Looper
import android.util.Base64
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

object CloudSettingsHelper {
    data class CloudSession(val account: Int, val userId: Long, val isTestBackend: Boolean, val generation: Long)

    class CloudOp internal constructor(val session: CloudSession, private val onCancel: (() -> Unit)? = null) {
        @Volatile
        var cancelled: Boolean = false
            private set
        private var done: Boolean = false
        internal var cancelInFlight: (() -> Unit)? = null

        fun alive(): Boolean = !cancelled && !done && isSessionValid(session)

        fun cancel() {
            if (cancelled || done) return
            cancelled = true
            val abort = cancelInFlight
            cancelInFlight = null
            unregisterOp(this)
            abort?.invoke()
            onCancel?.invoke()
        }

        internal fun finish() {
            if (done) return
            done = true
            cancelInFlight = null
            unregisterOp(this)
        }
    }

    private data class BackupManifest(val syncId: String?, val numChunks: Int) {
        val chunkPrefix: String
            get() = if (syncId != null) "$GEN_CHUNK_PREFIX${syncId}_" else CHUNK_KEY_PREFIX
    }

    private const val KEY_PREFIX = "inu_settings"
    private const val CHUNK_KEY_PREFIX = "${KEY_PREFIX}_"
    private const val GEN_CHUNK_PREFIX = "${KEY_PREFIX}_chunk_"
    private const val UPDATED_AT_KEY = "${CHUNK_KEY_PREFIX}updated_at"
    private const val ENCODING_KEY = "${CHUNK_KEY_PREFIX}encoding"
    private const val ENCODING_GZIP_BASE64_V1 = "gzip_base64_v1"
    private const val MAX_CHUNK_CHARS = 3000
    private const val MAX_SYNC_CHUNKS = 2048
    private const val MAX_PAYLOAD_CHARS = MAX_SYNC_CHUNKS * MAX_CHUNK_CHARS
    private const val MAX_DECOMPRESSED_BYTES = 16L * 1024 * 1024
    private const val RESTORE_BATCH_SIZE = 50
    private const val AUTO_SYNC_DEBOUNCE_MS = 5000L

    private val META_KEYS = arrayOf(KEY_PREFIX, ENCODING_KEY)

    private val restoringDepth = AtomicInteger(0)
    private val listenerLock = Any()

    @Volatile
    private var listenerAttached = false
    private var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    // entiny: cloud op state lives on main thread; volatile only lets background beginRestoring() cancel the queued runnable at once
    @Volatile
    private var pendingAutoSync: Runnable? = null
    private var autoSyncOp: CloudOp? = null
    private var dirtyDuringSync = false
    private var activeOps: ArrayList<CloudOp>? = null

    val isRestoring: Boolean
        get() = restoringDepth.get() > 0

    fun beginRestoring() {
        restoringDepth.incrementAndGet()
        cancelPendingAutoSync()
    }

    fun endRestoring() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            decrementRestoring()
            return
        }
        // entiny: background commit() posts OnSharedPreferenceChangeListener to main Looper; release after it drains
        if (ApplicationLoader.applicationHandler?.post { decrementRestoring() } != true) {
            decrementRestoring()
        }
    }

    private fun decrementRestoring() {
        restoringDepth.updateAndGet { if (it > 0) it - 1 else 0 }
    }

    private inline fun runOnMain(crossinline action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else AndroidUtilities.runOnUIThread { action() }
    }

    fun cancelPendingAutoSync() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            pendingAutoSync?.let(AndroidUtilities::cancelRunOnUIThread)
        }
        runOnMain {
            pendingAutoSync?.let(AndroidUtilities::cancelRunOnUIThread)
            dirtyDuringSync = false
            val op = autoSyncOp
            autoSyncOp = null
            op?.cancel()
        }
    }

    internal fun resetSlot(account: Int) {
        if (activeOps == null && autoSyncOp == null && pendingAutoSync == null) return
        runOnMain {
            val pending = pendingAutoSync
            if (pending != null) {
                val resolved = resolveSession(InuConfig.CLOUD_SYNC_ACCOUNT_ID.value)
                if (resolved == null || resolved.account == account || autoSyncOp?.session?.account == account) {
                    AndroidUtilities.cancelRunOnUIThread(pending)
                }
            }
            val ops = activeOps ?: return@runOnMain
            for (op in ops.filter { it.session.account == account }) op.cancel()
        }
    }

    private val exportableInuKeys: Set<String> by lazy {
        InuConfig.items.mapNotNullTo(HashSet()) { if (it.exportable) it.key else null }
    }

    private fun runAutoSync() {
        if (isRestoring || !InuConfig.CLOUD_SYNC_AUTO.value) return
        val session = resolveSession(InuConfig.CLOUD_SYNC_ACCOUNT_ID.value) ?: return
        val running = autoSyncOp
        if (running != null && running.alive() && running.session == session) {
            dirtyDuringSync = true
            return
        }
        running?.cancel()
        dirtyDuringSync = false
        val op = syncToCloud(session, onCancel = { autoSyncOp = null; dirtyDuringSync = false }) { _, _ ->
            autoSyncOp = null
            if (dirtyDuringSync && !isRestoring && InuConfig.CLOUD_SYNC_AUTO.value) {
                dirtyDuringSync = false
                onSettingsChanged()
            }
        }
        if (op.alive()) autoSyncOp = op
    }

    fun syncAutoSyncListener() {
        if (!InuConfig.CLOUD_SYNC_AUTO.value && !listenerAttached) return
        synchronized(listenerLock) {
            if (InuConfig.CLOUD_SYNC_AUTO.value) {
                if (listenerAttached) return
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
                    if (key == null) return@OnSharedPreferenceChangeListener
                    val matters = if (prefs === InuConfig.prefs) key in exportableInuKeys
                    else key in SettingsBackupHelper.STOCK_KEYS
                    if (matters) onSettingsChanged()
                }
                prefsListener = listener
                InuConfig.prefs.registerOnSharedPreferenceChangeListener(listener)
                SettingsBackupHelper.stockPrefs().registerOnSharedPreferenceChangeListener(listener)
                listenerAttached = true
            } else {
                val listener = prefsListener
                prefsListener = null
                if (listenerAttached && listener != null) {
                    InuConfig.prefs.unregisterOnSharedPreferenceChangeListener(listener)
                    SettingsBackupHelper.stockPrefs().unregisterOnSharedPreferenceChangeListener(listener)
                }
                listenerAttached = false
                cancelPendingAutoSync()
                runOnMain { if (!InuConfig.CLOUD_SYNC_AUTO.value) pendingAutoSync = null }
            }
        }
    }

    private fun onSettingsChanged() {
        if (isRestoring || !InuConfig.CLOUD_SYNC_AUTO.value) return
        if (resolveSession(InuConfig.CLOUD_SYNC_ACCOUNT_ID.value) == null) return
        val runnable = pendingAutoSync ?: Runnable { runAutoSync() }.also { pendingAutoSync = it }
        AndroidUtilities.cancelRunOnUIThread(runnable)
        AndroidUtilities.runOnUIThread(runnable, AUTO_SYNC_DEBOUNCE_MS)
    }

    fun sessionForAccount(account: Int): CloudSession? {
        if (account !in 0 until UserConfig.MAX_ACCOUNT_COUNT) return null
        val generation = InuHooks.slotGeneration(account)
        val config = UserConfig.getInstance(account)
        val userId = config.clientUserId
        if (!config.isClientActivated || userId == 0L) return null
        val isTest = ConnectionsManager.getInstance(account).isTestBackend()
        if (!InuHooks.isCurrentSlot(account, generation)) return null
        return CloudSession(account, userId, isTest, generation)
    }

    fun resolveSession(userId: Long): CloudSession? {
        if (userId == 0L) return null
        var testFallback: CloudSession? = null
        for (i in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val u = UserConfig.getInstance(i)
            if (!u.isClientActivated || u.clientUserId != userId) continue
            val session = sessionForAccount(i) ?: continue
            if (session.userId != userId) continue
            if (!session.isTestBackend) return session
            if (testFallback == null) testFallback = session
        }
        return testFallback
    }

    fun isSessionValid(session: CloudSession): Boolean {
        val account = session.account
        if (account !in 0 until UserConfig.MAX_ACCOUNT_COUNT) return false
        if (!InuHooks.isCurrentSlot(account, session.generation)) return false
        val config = UserConfig.getInstance(account)
        return config.isClientActivated &&
            config.clientUserId == session.userId &&
            ConnectionsManager.getInstance(account).isTestBackend() == session.isTestBackend &&
            InuHooks.isCurrentSlot(account, session.generation)
    }

    private fun startOp(session: CloudSession, onCancel: (() -> Unit)? = null): CloudOp =
        CloudOp(session, onCancel).also { (activeOps ?: ArrayList<CloudOp>(2).also { activeOps = it }).add(it) }

    private fun unregisterOp(op: CloudOp) {
        val list = activeOps ?: return
        list.remove(op)
        if (list.isEmpty()) activeOps = null
    }

    private fun postForOp(op: CloudOp, block: () -> Unit) {
        if (op.cancelled) return
        AndroidUtilities.runOnUIThread { if (!op.alive()) op.cancel() else block() }
    }

    private fun parseManifest(raw: String?): BackupManifest? {
        if (raw.isNullOrEmpty()) return null
        val colon = raw.indexOf(':')
        val syncId = if (colon >= 0) raw.substring(0, colon) else null
        val count = (if (colon >= 0) raw.substring(colon + 1) else raw).toIntOrNull()
        if (count == null || count <= 0) return null
        return BackupManifest(syncId, count)
    }

    fun syncToCloud(session: CloudSession, onCancel: (() -> Unit)? = null, callback: (Boolean, String?) -> Unit): CloudOp {
        val op = startOp(session, onCancel)
        if (!op.alive()) {
            op.cancel()
            return op
        }
        Utilities.globalQueue.postRunnable {
            if (op.cancelled) return@postRunnable
            val payload = try {
                gzipBase64Encode(SettingsBackupHelper.export())
            } catch (e: Exception) {
                postForOp(op) { op.finish(); callback(false, e.message) }
                return@postRunnable
            }
            postForOp(op) {
                val numChunks = (payload.length + MAX_CHUNK_CHARS - 1) / MAX_CHUNK_CHARS
                if (numChunks > MAX_SYNC_CHUNKS) {
                    op.finish()
                    callback(false, "backup too large")
                    return@postForOp
                }
                syncChunk(op, payload, newSyncId(), 0, numChunks, callback)
            }
        }
        return op
    }

    private fun newSyncId(): String = UUID.randomUUID().toString().replace("-", "")

    private fun syncChunk(
        op: CloudOp,
        data: String,
        syncId: String,
        idx: Int,
        numChunks: Int,
        callback: (Boolean, String?) -> Unit,
    ) {
        if (idx >= numChunks) {
            CloudStorageHelper.getItem(op, KEY_PREFIX) { previous, _ ->
                CloudStorageHelper.setItem(op, KEY_PREFIX, "$syncId:$numChunks") { _, error ->
                    op.finish()
                    if (error != null) return@setItem callback(false, error)
                    finishPostSync(op.session, previous)
                    callback(true, null)
                }
            }
            return
        }
        val start = idx * MAX_CHUNK_CHARS
        val end = minOf(start + MAX_CHUNK_CHARS, data.length)
        CloudStorageHelper.setItem(op, "$GEN_CHUNK_PREFIX${syncId}_$idx", data.substring(start, end)) { _, error ->
            if (error != null) {
                op.finish()
                removeChunks(startOp(op.session), "$GEN_CHUNK_PREFIX${syncId}_", idx + 1)
                callback(false, error)
            } else {
                syncChunk(op, data, syncId, idx + 1, numChunks, callback)
            }
        }
    }

    private fun finishPostSync(session: CloudSession, previous: String?) {
        val postOp = startOp(session)
        CloudStorageHelper.setItem(postOp, UPDATED_AT_KEY, System.currentTimeMillis().toString()) { _, _ ->
            CloudStorageHelper.setItem(postOp, ENCODING_KEY, ENCODING_GZIP_BASE64_V1) { _, _ ->
                cleanupPreviousBackup(postOp, previous)
            }
        }
    }

    private fun cleanupPreviousBackup(op: CloudOp, raw: String?) {
        val manifest = parseManifest(raw)
        if (manifest == null || manifest.numChunks > MAX_SYNC_CHUNKS) {
            op.finish()
            return
        }
        removeChunks(op, manifest.chunkPrefix, manifest.numChunks)
    }

    private fun removeChunks(op: CloudOp, prefix: String, count: Int, offset: Int = 0) {
        if (offset >= count) {
            op.finish()
            return
        }
        val size = minOf(RESTORE_BATCH_SIZE, count - offset)
        val keys = Array(size) { prefix + (offset + it) }
        CloudStorageHelper.removeItems(op, keys) { _, _ -> removeChunks(op, prefix, count, offset + size) }
    }

    fun restoreFromCloud(
        session: CloudSession,
        onCancel: (() -> Unit)? = null,
        callback: (SettingsBackupHelper.ParseResult.Ok?, String?) -> Unit,
    ): CloudOp = startOp(session, onCancel).also { restoreFromCloud(it, retry = true, callback = callback) }

    private fun restoreFromCloud(
        op: CloudOp,
        retry: Boolean,
        callback: (SettingsBackupHelper.ParseResult.Ok?, String?) -> Unit,
    ) {
        fun done(ok: SettingsBackupHelper.ParseResult.Ok?, err: String?) {
            op.finish()
            callback(ok, err)
        }
        CloudStorageHelper.getItems(op, META_KEYS) { meta, error ->
            if (error != null || meta == null) return@getItems done(null, error)
            val manifest = parseManifest(meta[KEY_PREFIX]) ?: return@getItems done(null, null)
            if (manifest.numChunks > MAX_SYNC_CHUNKS) return@getItems done(null, "backup too large")
            val encoded = manifest.syncId != null || meta[ENCODING_KEY] == ENCODING_GZIP_BASE64_V1
            val buffer = StringBuilder(minOf(manifest.numChunks, 16) * MAX_CHUNK_CHARS)
            fetchChunks(op, manifest.numChunks, 0, manifest.chunkPrefix, buffer) { payload, fetchError ->
                if (payload == null) {
                    if (retry) restoreFromCloud(op, retry = false, callback = callback) else done(null, fetchError)
                    return@fetchChunks
                }
                Utilities.globalQueue.postRunnable {
                    if (op.cancelled) return@postRunnable
                    val parsed = try {
                        val json = if (encoded) gzipBase64Decode(payload) else payload
                        SettingsBackupHelper.parse(json)
                    } catch (e: Exception) {
                        postForOp(op) { done(null, e.message) }
                        return@postRunnable
                    }
                    postForOp(op) {
                        when (parsed) {
                            is SettingsBackupHelper.ParseResult.Ok -> done(parsed, null)
                            SettingsBackupHelper.ParseResult.BadFormat ->
                                done(null, LocaleController.getString(R.string.InuBackupImportBadFormat))
                        }
                    }
                }
            }
        }
    }

    private fun fetchChunks(
        op: CloudOp,
        numChunks: Int,
        offset: Int,
        chunkPrefix: String,
        sb: StringBuilder,
        callback: (String?, String?) -> Unit,
    ) {
        if (sb.length > MAX_PAYLOAD_CHARS) {
            callback(null, "backup too large")
            return
        }
        if (offset >= numChunks) {
            callback(sb.toString(), null)
            return
        }
        val end = minOf(offset + RESTORE_BATCH_SIZE, numChunks)
        val keys = Array(end - offset) { chunkPrefix + (offset + it) }
        CloudStorageHelper.getItems(op, keys) { res, error ->
            if (error != null || res == null) {
                callback(null, error)
                return@getItems
            }
            for (i in offset until end) {
                val chunk = res[chunkPrefix + i]
                if (chunk == null) {
                    callback(null, "missing chunk $i")
                    return@getItems
                }
                sb.append(chunk)
            }
            fetchChunks(op, numChunks, end, chunkPrefix, sb, callback)
        }
    }

    fun deleteCloudBackup(session: CloudSession, onCancel: (() -> Unit)? = null, callback: (Boolean, String?) -> Unit): CloudOp {
        val op = startOp(session, onCancel)
        fun done(ok: Boolean, err: String?) { op.finish(); callback(ok, err) }
        CloudStorageHelper.getKeys(op) { keys, error ->
            if (error != null) return@getKeys done(false, error)
            val ours = keys?.filter { it.startsWith(KEY_PREFIX) }?.toTypedArray()
            if (ours.isNullOrEmpty()) return@getKeys done(false, null)
            CloudStorageHelper.removeItems(op, ours) { _, err -> done(err == null, err) }
        }
        return op
    }

    private fun gzipBase64Encode(input: String): String {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(input.toByteArray(Charsets.UTF_8)) }
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun gzipBase64Decode(input: String): String {
        if (input.length > MAX_PAYLOAD_CHARS) throw IOException("backup too large")
        val compressed = Base64.decode(input, Base64.DEFAULT)
        val baos = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gz ->
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val read = gz.read(buf)
                if (read == -1) break
                total += read
                if (total > MAX_DECOMPRESSED_BYTES) throw IOException("backup too large")
                baos.write(buf, 0, read)
            }
        }
        return baos.toString(Charsets.UTF_8.name())
    }

    fun fetchCloudTimestamp(session: CloudSession, onCancel: (() -> Unit)? = null, callback: (Long) -> Unit): CloudOp =
        startOp(session, onCancel).also { op ->
            CloudStorageHelper.getItem(op, UPDATED_AT_KEY) { res, _ ->
                op.finish()
                callback(res?.toLongOrNull() ?: 0L)
            }
        }
}
