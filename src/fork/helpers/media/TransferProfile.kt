package desu.inugram.helpers.media

import android.os.PowerManager
import android.os.SystemClock
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import java.util.ArrayDeque
import java.util.Locale

class TransferProfile private constructor(
    private val account: Int,
    private val upload: Boolean,
    private val mode: Int,
    private val fileSize: Long,
    private val route: String,
    private val meter: Meter,
    private val reduced: Boolean,
) {
    private val generation = InuHooks.slotGeneration(account)
    private val owner = UserConfig.getInstance(account).clientUserId
    private val custom = if (upload) mode == 4 else mode == 5
    val chunk = when {
        custom -> 262144 shl InuConfig.TRANSFER_CHUNK.value.coerceIn(0, 2)
        reduced || mode == 1 || mode == 6 -> 524288
        else -> 1048576
    }
    var slots = when {
        custom -> 2 shl (if (upload) InuConfig.TRANSFER_UL_SLOTS else InuConfig.TRANSFER_DL_SLOTS).value.coerceIn(0, 2)
        mode == 1 || mode == 6 || (upload && mode == 2) -> 4
        else -> 8
    }.coerceAtMost(if (reduced) 4 else 8)
        private set
    private val target = when {
        upload && custom -> InuConfig.TRANSFER_UL_REQUESTS.value.coerceIn(4, 16)
        custom -> InuConfig.TRANSFER_DL_REQUESTS.value.coerceIn(4, 32)
        upload -> if (mode == 1) 6 else 16
        mode == 6 -> 8
        else -> mode * 8
    }.coerceAtMost(if (!reduced) 32 else if (upload) 6 else 8)
    val countMode = !upload && !reduced && InuConfig.TRANSFER_COUNT.value
    private var ceiling = target
    private var requests = target
    private var previous = 0L
    private var windowStart = 0L
    private var windowBytes = 0L
    private var reference = 0.0
    private var probing = mode == 6 && !reduced
    private val started = SystemClock.elapsedRealtime()
    private val history = if (InuConfig.TRANSFER_HISTORY.value) Window() else null
    private var stalled = false
    private var total = 0L
    private var finished = false
    private var displayedRequests = 0
    private var layout = ""

    fun uploadSlots(nativeSlots: Int, capacity: Int): Int {
        if (!reduced && !custom && mode != 1) slots = maxOf(slots, nativeSlots)
        slots = minOf(slots, capacity)
        return slots
    }

    @Synchronized
    fun resize(chunkBytes: Int) {
        layout = "${chunkBytes / 1024} KiB"
        displayedRequests = 0
        resume()
    }

    @Synchronized
    fun fallback(chunkBytes: Int, limit: Int, connections: Int) {
        probing = false
        requests = limit
        ceiling = limit
        slots = connections
        resize(chunkBytes)
    }

    fun configure(nativeLimit: Int, chunkBytes: Int): Int {
        ceiling = when {
            upload && !custom && !reduced && mode != 1 -> maxOf(nativeLimit, target)
            upload -> target
            else -> minOf(if (mode == 6 && !reduced) 16 else target, if (countMode) 32 else nativeLimit)
        }.coerceAtLeast(1)
        requests = if (upload) ceiling else minOf(target, ceiling)
        layout = "${chunkBytes / 1024} KiB"
        return requests
    }

    @Synchronized
    fun resume() {
        previous = 0L
        windowStart = 0L
        reference = 0.0
    }

    @Synchronized
    fun progress(bytes: Int, waiting: Boolean): Int {
        if (finished || bytes <= 0 || !InuHooks.isCurrentSlot(account, generation)) return requests
        val now = SystemClock.elapsedRealtime()
        if (!upload) {
            if (!waiting && !stalled && previous != 0L && now - previous >= 30000 &&
                (mode == 6 || (custom && InuConfig.TRANSFER_ADAPTIVE.value))) {
                stalled = true
                requests = minOf(requests, maxOf(4, requests / 2))
                probing = false
            }
            if (waiting) resume()
            if (probing && !waiting) {
                if (windowStart == 0L) {
                    windowStart = now
                    windowBytes = 0
                } else {
                    windowBytes += bytes
                    if (now - windowStart >= 3000) {
                        val rate = windowBytes.toDouble() / (now - windowStart)
                        if (reference > 0 && rate < reference * 1.08) {
                            requests = maxOf(8, requests - 4).coerceAtMost(ceiling)
                            probing = false
                        } else if (requests >= ceiling) {
                            probing = false
                        } else {
                            reference = rate
                            requests = minOf(ceiling, requests + 4)
                        }
                        windowStart = now
                        windowBytes = 0
                    }
                }
            }
        }
        history?.record(bytes, now)
        total += bytes
        previous = if (waiting) 0L else now
        meter.record(this, bytes, now)
        return requests
    }

    @Synchronized
    fun finish(result: Int) {
        if (finished) return
        finished = true
        if (!InuHooks.isCurrentSlot(account, generation)) return
        meter.end(this, result, SystemClock.elapsedRealtime())
        if (history == null || !InuConfig.TRANSFER_HISTORY.value || (total == 0L && result == DONE)) return
        synchronized(historyLock) {
            val user = UserConfig.getInstance(account)
            if (owner == 0L || user.clientUserId != owner || !InuHooks.isCurrentSlot(account, generation)) return
            val prefs = user.preferences
            val key = historyKey(owner)
            val duration = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
            val line = "${System.currentTimeMillis()}|$result|${if (upload) "↑" else "↓"} $route · ${modeLabel()} · " +
                "${size(total)} / ${size(fileSize)} · ${duration / 1000}s · " +
                "${label(R.string.InuTransferAverage)} ${size(total * 1000 / duration)}/s · " +
                "${label(R.string.InuTransferPeak)} ${size(history.peak)}/s"
            val old = readHistory(prefs, key).orEmpty().lineSequence().filter { it.isNotBlank() }.take(19)
            prefs.edit().putString(key, (sequenceOf(line) + old).joinToString("\n")).apply()
        }
    }

    private fun modeLabel() = label(when {
        custom -> R.string.InuTransferCustom
        mode == 1 -> R.string.InuTransferBalanced
        mode == 2 -> if (upload) R.string.InuTransferFast else R.string.InuTransferExtreme
        mode == 6 -> R.string.InuTransferSmart
        mode == 3 && !upload -> R.string.InuTransferUltra
        else -> R.string.InuTransferMaximum
    })

    private class Window {
        private val samples = ArrayDeque<Pair<Long, Int>>()
        var peak = 0L
            private set
        private var rolling = 0L

        fun record(delta: Int, now: Long) {
            while (samples.isNotEmpty() && samples.first.first <= now - 1000) rolling -= samples.removeFirst().second
            samples.addLast(now to delta)
            rolling += delta
            peak = maxOf(peak, rolling)
        }

    }

    private class Meter {
        private var speed = Window()
        private val recent = ArrayDeque<Pair<Long, Int>>()
        private val failures = ArrayDeque<Long>()
        private val active = java.util.WeakHashMap<TransferProfile, Long>()
        private var bytes = 0L
        private var failed = 0
        private var completed = 0
        private var until = 0L
        private var last = ""

        @Synchronized fun cooling(now: Long) = InuConfig.TRANSFER_BACKOFF.value && now < until

        private fun trim(now: Long) {
            while (recent.isNotEmpty() && recent.first.first <= now - 2000) recent.removeFirst()
        }

        @Synchronized fun record(p: TransferProfile, delta: Int, now: Long) {
            trim(now)
            val first = active.put(p, now) == null
            bytes += delta
            recent.addLast(now to delta)
            speed.record(delta, now)
            if (first || last.isEmpty() || p.requests != p.displayedRequests) {
                p.displayedRequests = p.requests
                last = "${p.route} · ${p.modeLabel()} · ${p.layout} · ${p.requests} × ${p.slots}" +
                    if (p.reduced || p.stalled) " ↓" else ""
            }
        }

        @Synchronized fun end(p: TransferProfile, result: Int, now: Long) {
            active.remove(p)
            if (result == DONE && p.total > 0) completed++
            if (result != FAILED) return
            failed++
            while (failures.isNotEmpty() && failures.first <= now - 60000) failures.removeFirst()
            if (!InuConfig.TRANSFER_BACKOFF.value) {
                failures.clear()
                until = 0L
                return
            }
            failures.addLast(now)
            if (failures.size >= 3) {
                until = now + 300000
                failures.clear()
            }
        }

        @Synchronized fun resetProtection() {
            failures.clear()
            until = 0L
        }

        @Synchronized fun clear() {
            recent.clear()
            bytes = 0
            speed = Window()
            completed = 0
            failed = 0
            last = ""
        }

        @Synchronized fun report(now: Long): String = buildString {
            trim(now)
            appendLine("${size(recent.sumOf { it.second.toLong() } / 2)}/s · ${label(R.string.InuTransferPeak)} ${size(speed.peak)}/s")
            appendLine("${label(R.string.InuTransferSession)} ${size(bytes)} · ${label(R.string.InuTransferActive)} ${active.values.count { now - it < 30000 }}")
            appendLine("${label(R.string.InuTransferDone)} $completed · ${label(R.string.InuTransferFailed)} $failed")
            if (last.isNotEmpty()) appendLine(last)
            if (cooling(now)) appendLine("${label(R.string.InuTransferReduced)} ${(until - now + 999) / 1000}s")
        }
    }

    companion object {
        const val DONE = 0
        const val CANCELLED = 1
        const val FAILED = 2
        const val RESTART = 3
        private val historyLock = Any()
        private val meters = Array(UserConfig.MAX_ACCOUNT_COUNT) { arrayOf(Meter(), Meter()) }
        private fun historyKey(owner: Long) = "inu_transfer_history_$owner"
        private fun readHistory(prefs: android.content.SharedPreferences, key: String): String? = try {
            prefs.getString(key, null)
        } catch (_: ClassCastException) {
            null
        }
        private fun label(id: Int) = LocaleController.getString(id)
        private fun size(bytes: Long) = String.format(Locale.US, "%.2f MiB", bytes / 1048576.0)

        @JvmStatic
        fun select(account: Int, upload: Boolean, bytes: Long, streaming: Boolean): TransferProfile? {
            if (!InuConfig.TRANSFER_ENABLED.value || (streaming && !InuConfig.TRANSFER_STREAMING.value)) return null
            val minimum = if (upload) InuConfig.TRANSFER_UL_MIN.value.coerceIn(1, 50) else InuConfig.TRANSFER_DL_MIN.value.coerceIn(10, 250)
            if (bytes < minimum * 1048576L) return null
            val wifi = ApplicationLoader.isConnectedToWiFi()
            if (!wifi && InuConfig.TRANSFER_WIFI_ONLY.value) return null
            val roam = !wifi && ApplicationLoader.isRoaming()
            val mode = when {
                !InuConfig.TRANSFER_NETWORKS.value -> if (upload) InuConfig.TRANSFER_UL else InuConfig.TRANSFER_DL
                wifi -> if (upload) InuConfig.TRANSFER_WIFI_UL else InuConfig.TRANSFER_WIFI_DL
                roam -> if (upload) InuConfig.TRANSFER_ROAM_UL else InuConfig.TRANSFER_ROAM_DL
                else -> if (upload) InuConfig.TRANSFER_MOBILE_UL else InuConfig.TRANSFER_MOBILE_DL
            }.value
            if (account !in meters.indices || mode !in 1..(if (upload) 4 else 6)) return null
            val meter = meters[account][if (upload) 1 else 0]
            val saver = InuConfig.TRANSFER_POWER.value &&
                ApplicationLoader.applicationContext.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
            val network = if (wifi) "Wi-Fi" else label(if (roam) R.string.InuTransferRoaming else R.string.InuTransferMobile)
            return TransferProfile(account, upload, mode, bytes, network, meter, saver || meter.cooling(SystemClock.elapsedRealtime()))
        }

        internal fun resetSlot(account: Int) {
            meters[account] = arrayOf(Meter(), Meter())
        }

        fun resetProtection(account: Int) {
            meters[account].forEach { it.resetProtection() }
        }

        fun clear(account: Int) {
            meters[account].forEach { it.clear() }
            synchronized(historyLock) {
                val user = UserConfig.getInstance(account)
                user.preferences.edit().remove(historyKey(user.clientUserId)).apply()
            }
        }

        fun report(account: Int): String = buildString {
            val now = SystemClock.elapsedRealtime()
            appendLine("↓ " + meters[account][0].report(now))
            appendLine("↑ " + meters[account][1].report(now))
            appendLine(label(R.string.InuTransferNoHistory))
            if (!InuConfig.TRANSFER_HISTORY.value) return@buildString
            val user = UserConfig.getInstance(account)
            val history = readHistory(user.preferences, historyKey(user.clientUserId)) ?: return@buildString
            appendLine("\n" + label(R.string.InuTransferRecent))
            val results = listOf(R.string.InuTransferDone, R.string.InuTransferCancelled, R.string.InuTransferFailed, R.string.InuTransferRestart)
            val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
            for (line in history.lines()) {
                val parts = line.split('|')
                if (parts.size != 3) continue
                val date = parts[0].toLongOrNull() ?: continue
                val result = results.getOrNull(parts[1].toIntOrNull() ?: continue) ?: continue
                appendLine("${format.format(java.util.Date(date))} · ${label(result)}\n${parts[2]}")
            }
        }
    }
}
