package desu.inugram.helpers.translate.engine

import android.util.Log
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.Bulletin
import org.json.JSONException
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

object OldEngine {

    private const val TAG = "EntinyTranslate"

    private const val KIND_TEXT = 0
    private const val KIND_TRANSCRIPTION = 1
    private const val KIND_POLL = 2
    private const val KIND_WEBPAGE = 3

    private const val FAIL_RETRY_WINDOW_MS = 5_000L
    private const val BULLETIN_COOLDOWN_MS = 60_000L

    private class JobKey(val dialogId: Long, val msgId: Int, val kind: Int) {
        override fun equals(other: Any?): Boolean =
            other is JobKey && other.dialogId == dialogId && other.msgId == msgId && other.kind == kind

        override fun hashCode(): Int {
            var h = dialogId.hashCode()
            h = h * 31 + msgId
            h = h * 31 + kind
            return h
        }
    }

    private interface Job {
        val key: JobKey
        val provider: TranslationProvider
        val epoch: Long

        fun run(): Any
        fun deliver(result: Any?)
    }

    private abstract class BaseJob(
        override val key: JobKey,
        override val provider: TranslationProvider,
        val toLang: String,
        override val epoch: Long,
    ) : Job

    private class TextJob(
        key: JobKey,
        provider: TranslationProvider,
        val text: String,
        val entities: List<TLRPC.MessageEntity>?,
        toLang: String,
        epoch: Long,
        val context: List<String>,
        val callback: Utilities.Callback4<Boolean, Int, TLRPC.TL_textWithEntities, String>,
    ) : BaseJob(key, provider, toLang, epoch) {

        private val transcription = key.kind == KIND_TRANSCRIPTION

        override fun run(): Any {
            val result = translateWithEntities(provider, text, entities, toLang, context)
            val twe = TLRPC.TL_textWithEntities().apply {
                this.text = result.first
                if (result.second.isNotEmpty()) this.entities = result.second
            }
            return twe
        }

        override fun deliver(result: Any?) {
            callback.run(transcription, key.msgId, result as? TLRPC.TL_textWithEntities, toLang)
        }
    }

    private const val MAX_ATTEMPTS = 2
    private const val RETRY_BASE_DELAY_MS = 1_000L
    private const val MAX_QUEUE = 200
    private const val MAX_FAILED = 512

    private val lock = Object()
    private val queue = ArrayDeque<Job>()
    private val inFlight = HashSet<JobKey>()
    private val failedAt = HashMap<JobKey, Long>()
    private val epochs = HashMap<Long, Long>()
    private var nextEpoch = 0L
    private var defaultEpoch = 0L
    private val bulletinsShown = HashMap<Long, Long>()
    private const val WORKER_COUNT = 8
    private val activeWorkers = AtomicInteger(0)

    private val worker = Executors.newFixedThreadPool(WORKER_COUNT) { r ->
        Thread(r, "entiny-translate").apply { isDaemon = true }
    }

    fun enqueueText(
        dialogId: Long,
        msgId: Int,
        transcription: Boolean,
        text: String,
        entities: List<TLRPC.MessageEntity>?,
        toLang: String,
        provider: TranslationProvider,
        context: List<String> = emptyList(),
        callback: Utilities.Callback4<Boolean, Int, TLRPC.TL_textWithEntities, String>,
    ): Boolean {
        val kind = if (transcription) KIND_TRANSCRIPTION else KIND_TEXT
        val key = JobKey(dialogId, msgId, kind)
        synchronized(lock) {
            if (inFlight.contains(key)) return true
            val epoch = currentEpoch(dialogId)
            val failedAtTs = failedAt[key]
            if (failedAtTs != null && System.currentTimeMillis() - failedAtTs < FAIL_RETRY_WINDOW_MS) {
                // entiny: still deliver the failure or the caller's "translating" state never clears
                deliverOnUiThread(dialogId, epoch) { callback.run(transcription, msgId, null, toLang) }
                return true
            }
            if (failedAtTs != null) failedAt.remove(key)
            if (text.isBlank()) {
                deliverOnUiThread(dialogId, epoch) {
                    callback.run(transcription, msgId, TLRPC.TL_textWithEntities().apply { this.text = "" }, toLang)
                }
                return true
            }
            beforeEnqueueLocked()
            inFlight.add(key)
            queue.addLast(TextJob(key, provider, text, entities, toLang, epoch, context, callback))
        }
        pump()
        return true
    }

    fun isInFlight(dialogId: Long, msgId: Int, transcription: Boolean): Boolean =
        synchronized(lock) {
            inFlight.contains(JobKey(dialogId, msgId, if (transcription) KIND_TRANSCRIPTION else KIND_TEXT))
        }

    fun cancelDialog(dialogId: Long) {
        synchronized(lock) {
            epochs[dialogId] = ++nextEpoch
            val it = queue.iterator()
            while (it.hasNext()) {
                val job = it.next()
                if (job.key.dialogId == dialogId) {
                    it.remove()
                    inFlight.remove(job.key)
                }
            }
        }
    }

    fun resetDialog(dialogId: Long) {
        synchronized(lock) {
            failedAt.keys.removeIf { it.dialogId == dialogId }
            bulletinsShown.remove(dialogId)
        }
    }

    fun resetAll() {
        synchronized(lock) {
            failedAt.clear()
            bulletinsShown.clear()
        }
    }

    fun cancelAll() {
        synchronized(lock) {
            defaultEpoch = ++nextEpoch
            epochs.clear()
            queue.clear()
            inFlight.clear()
            failedAt.clear()
        }
    }

    fun unfailMessage(dialogId: Long, msgId: Int, transcription: Boolean) {
        synchronized(lock) {
            failedAt.remove(JobKey(dialogId, msgId, if (transcription) KIND_TRANSCRIPTION else KIND_TEXT))
        }
    }

    private fun pump() {
        synchronized(lock) {
            // entiny: cap workers to queue depth, pump() never dequeues so isNotEmpty() would spawn them all
            val toSpawn = minOf(queue.size, WORKER_COUNT - activeWorkers.get())
            repeat(toSpawn) {
                activeWorkers.incrementAndGet()
                worker.execute { loop() }
            }
        }
    }

    private fun beforeEnqueueLocked() {
        if (failedAt.size > MAX_FAILED) {
            val cutoff = System.currentTimeMillis() - FAIL_RETRY_WINDOW_MS
            failedAt.entries.removeIf { it.value < cutoff }
            if (failedAt.size > MAX_FAILED) failedAt.clear()
        }
        // entiny: drop the oldest job but deliver its failure so the "translating" state clears
        while (queue.size >= MAX_QUEUE) {
            val dropped = queue.removeFirst()
            inFlight.remove(dropped.key)
            deliverOnUiThread(dropped.key.dialogId, dropped.epoch) { dropped.deliver(null) }
        }
    }

    private fun loop() {
        while (true) {
            val job: Job = synchronized(lock) {
                if (queue.isEmpty()) {
                    activeWorkers.decrementAndGet()
                    return
                }
                queue.removeFirst()
            }

            if (synchronized(lock) { job.epoch != currentEpoch(job.key.dialogId) }) {
                finish(job, null)
                continue
            }

            val result: Any?
            try {
                result = job.run()
            } catch (e: Exception) {
                val error = e.message ?: e.javaClass.simpleName
                Log.d(TAG, "FAIL dialog=${job.key.dialogId} msg=${job.key.msgId} provider=${job.provider.id} error=$error", e)
                finish(job, null, error)
                continue
            }

            finish(job, result)
        }
    }

    private fun currentEpoch(dialogId: Long): Long = epochs[dialogId] ?: defaultEpoch

    private fun deliverOnUiThread(dialogId: Long, epoch: Long, deliver: () -> Unit) {
        AndroidUtilities.runOnUIThread {
            if (synchronized(lock) { epoch == currentEpoch(dialogId) }) deliver()
        }
    }

    private fun finish(job: Job, result: Any?, error: String? = null) {
        val dialogId = job.key.dialogId
        synchronized(lock) {
            // entiny: cancelAll clears inFlight, so an older job may no longer own its key
            if (job.epoch < defaultEpoch) return
            inFlight.remove(job.key)
            if (job.epoch != currentEpoch(dialogId)) return
            if (error == null) failedAt.remove(job.key)
            else failedAt[job.key] = System.currentTimeMillis()
        }
        if (error != null) notifyFailure(dialogId, job.epoch, error)
        deliverOnUiThread(dialogId, job.epoch) { job.deliver(result) }
    }

    private fun notifyFailure(dialogId: Long, epoch: Long, error: String) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (epoch != currentEpoch(dialogId)) return
            val last = bulletinsShown[dialogId]
            if (last != null && now - last < BULLETIN_COOLDOWN_MS) return
            bulletinsShown[dialogId] = now
        }
        val message = LocaleController.formatString(R.string.InuTranslateProviderFailed, error)
        deliverOnUiThread(dialogId, epoch) {
            NotificationCenter.getGlobalInstance().postNotificationName(
                NotificationCenter.showBulletin,
                Bulletin.TYPE_ERROR,
                message,
            )
        }
    }

    private fun translateWithEntities(
        provider: TranslationProvider,
        text: String,
        entities: List<TLRPC.MessageEntity>?,
        toLang: String,
        context: List<String> = emptyList(),
    ): Pair<String, ArrayList<TLRPC.MessageEntity>> {
        var attempt = 0
        while (true) {
            try {
                val (marked, kept) = OldEntity.mark(text, entities)
                // entiny: restore runs before unmark so entity spans are measured against the final text
                val (guarded, vault) = OldEntity.protect(marked)
                val translated = OldEntity.restore(provider.translate(guarded, toLang, context), vault)
                val (resultText, resultEntities) = OldEntity.unmark(translated, kept)
                if (resultText.isBlank()) throw IOException("Provider returned empty translation")
                return resultText to resultEntities
            } catch (e: ProviderRateLimitException) {
                attempt++
                if (attempt > MAX_ATTEMPTS) throw e
                sleepBackoff(attempt)
            } catch (e: ProviderConfigException) {
                throw e
            } catch (e: JSONException) {
                attempt++
                if (attempt > MAX_ATTEMPTS) throw IOException("Unexpected response from the translation service")
                sleepBackoff(attempt)
            } catch (e: IOException) {
                attempt++
                if (attempt > MAX_ATTEMPTS) throw e
                sleepBackoff(attempt)
            }
        }
    }

    private fun translateField(
        provider: TranslationProvider,
        text: String,
        entities: List<TLRPC.MessageEntity>?,
        toLang: String,
        onSuccess: () -> Unit,
    ): Pair<String, ArrayList<TLRPC.MessageEntity>> {
        return try {
            translateWithEntities(provider, text, entities, toLang).also { onSuccess() }
        } catch (e: Exception) {
            Log.d(TAG, "field translate failed, keeping original: ${e.message}")
            text to ArrayList(entities ?: emptyList())
        }
    }

    private fun sleepBackoff(attempt: Int) {
        try {
            Thread.sleep(RETRY_BASE_DELAY_MS * attempt)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
