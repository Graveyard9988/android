package desu.inugram.helpers.translate.engine

import android.os.SystemClock
import org.telegram.messenger.AndroidUtilities
import org.telegram.tgnet.TLRPC
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal object TranslationQueue {
    data class Scope(val account: Int, val dialog: Long)
    data class Slot(val scope: Scope, val message: Int, val kind: Int, val field: Int = 0)
    data class Route(val scope: Scope, val provider: TranslationProvider, val language: String)
    private data class Key(val route: Route, val marked: String, val context: List<String>, val literal: List<Int>)
    private class Request(val slot: Slot, val key: Key, val priority: Int, val version: Long) {
        val listeners = mutableListOf<(String?, String?) -> Unit>()
        var segments: MutableMap<String, String>? = null
        var retries = 0
        var ready = 0L
        @Volatile var cancelled = false
        @Volatile var connection: HttpURLConnection? = null
    }

    private val workers = Executors.newFixedThreadPool(8) { Thread(it, "entiny-translate").apply { isDaemon = true } }
    private val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "entiny-translation-delay").apply { isDaemon = true } }
    private val running = ThreadLocal<List<Request>>()
    private val pending = mutableListOf<Request>()
    private val active = mutableMapOf<Slot, Request>()
    private val busy = mutableMapOf<Int, Int>()
    private val blocked = mutableMapOf<Int, Long>()
    private val failures = android.util.LruCache<Slot, Pair<Key, Long>>(256)
    private val cache = object : android.util.LruCache<Key, String>(512 * 1024) {
        override fun sizeOf(key: Key, value: String) = 128 + 2 * (key.marked.length + value.length + key.context.sumOf { it.length })
    }
    private var version = 0L
    private var wake: java.util.concurrent.ScheduledFuture<*>? = null
    private var wakeAt = Long.MAX_VALUE

    fun connect(connection: HttpURLConnection) {
        val group = running.get() ?: return
        group.forEach { it.connection = connection }
        if (group.all { it.cancelled }) {
            disconnect(connection)
            throw IOException("Cancelled")
        }
    }

    fun disconnect(connection: HttpURLConnection) {
        running.get()?.forEach { if (it.connection === connection) it.connection = null }
    }

    @Synchronized fun configurationChanged() {
        clearCache()
        blocked.clear()
        active.values.toList().forEach { job ->
            discard(job)
            AndroidUtilities.runOnUIThread { job.listeners.forEach { it(null, null) } }
        }
    }

    @Synchronized fun clearCache() {
        version++
        cache.evictAll()
        failures.evictAll()
    }

    fun cacheSize() = cache.size()

    @Synchronized fun contains(scope: Scope, message: Int, kind: Int) =
        active.keys.any { it.scope == scope && it.message == message && it.kind == kind }

    @Synchronized fun retry(scope: Scope, message: Int) {
        active.values.filter { it.slot.scope == scope && it.slot.message == message && it.slot.kind != TranslateEngine.DRAFT }.forEach { discard(it) }
        failures.snapshot().keys.filter { it.scope == scope && it.message == message }.forEach { failures.remove(it) }
    }

    @Synchronized fun cancelDraft(slot: Slot) {
        active[slot]?.let { discard(it) }
    }

    @Synchronized fun cancel(account: Int, dialog: Long? = null, includeDrafts: Boolean = false) {
        fun matches(slot: Slot) = slot.scope.account == account && (dialog == null || slot.scope.dialog == dialog) &&
            (includeDrafts || slot.kind != TranslateEngine.DRAFT)
        active.values.filter { matches(it.slot) }.forEach { job ->
            discard(job)
            if (job.slot.kind == TranslateEngine.DRAFT) {
                AndroidUtilities.runOnUIThread { job.listeners.forEach { it(null, null) } }
            }
        }
        failures.snapshot().keys.filter(::matches).forEach { failures.remove(it) }
        if (dialog == null) clearCache()
    }

    private fun discard(request: Request) {
        request.cancelled = true
        pending.remove(request)
        active.remove(request.slot)
        val connection = request.connection ?: return
        if (active.values.none { it.connection === connection }) timer.execute { connection.disconnect() }
    }

    @Synchronized fun submit(
        slot: Slot, route: Route, text: String, entities: List<TLRPC.MessageEntity>?, context: List<String>,
        priority: Int, deliver: (TLRPC.TL_textWithEntities?, String?) -> Unit,
    ) {
        val (marked, kept) = EntityKeeper.mark(text, entities)
        val literal = kept.indices.filter {
            val entity = kept[it]
            entity is TLRPC.TL_messageEntityPre || entity is TLRPC.TL_messageEntityCode || entity is TLRPC.TL_messageEntityCustomEmoji
        }
        val key = Key(route, marked, context, literal)
        val old = active[slot]
        if (old != null && (old.key != key || old.version != version)) discard(old)
        val listener = { value: String?, error: String? ->
            val result = value?.let {
                val (plain, spans) = EntityKeeper.unmark(it, kept)
                TLRPC.TL_textWithEntities().apply { this.text = plain; this.entities = spans }
            }
            deliver(result, error)
        }
        active[slot]?.let { it.listeners.add(listener); return }
        val job = Request(slot, key, priority, version)
        active[slot] = job
        job.listeners.add(listener)
        val now = SystemClock.elapsedRealtime()
        val fail = failures.get(slot)
        val hit = if (priority < 2) cache.get(key) else null
        when {
            text.isBlank() -> finish(job, text, null)
            hit != null -> finish(job, hit, null)
            (blocked[route.provider.id] ?: 0L) - now > 10000 -> finish(job, null, "HTTP 429")
            fail != null && fail.first == key && now - fail.second < 5000 -> finish(job, null, null)
            else -> {
                if (pending.size >= 200) {
                    val victim = pending.minByOrNull { it.priority }!!
                    if (victim.priority > priority) return finish(job, null, null)
                    pending.remove(victim)
                    finish(victim, null, null)
                }
                if (route.provider.supportsBatch && priority < 2) job.ready = now + 35
                pending.add(job)
                schedule(now)
            }
        }
    }

    private fun schedule(at: Long) {
        if (wakeAt <= at) return
        wake?.cancel(false)
        wakeAt = at
        wake = timer.schedule({ pump() }, (at - SystemClock.elapsedRealtime()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
    }

    private fun limit(provider: TranslationProvider) = when (provider) {
        MyMemoryProvider, OfflineProvider -> 1
        GoogleWebProvider, BingProvider, LlmProvider -> 2
        else -> 3
    }

    @Synchronized private fun pump() {
        wakeAt = Long.MAX_VALUE
        while (busy.values.sum() < 8) {
            val now = SystemClock.elapsedRealtime()
            var next = Long.MAX_VALUE
            val first = pending.asSequence().filter {
                val p = it.key.route.provider
                val due = maxOf(it.ready, blocked[p.id] ?: 0L)
                if (due > now) next = minOf(next, due)
                due <= now && (busy[p.id] ?: 0) < limit(p)
            }.maxByOrNull { it.priority }
            if (first == null) {
                if (next != Long.MAX_VALUE) schedule(next)
                return
            }
            val route = first.key.route
            val p = route.provider
            pending.remove(first)
            val group = mutableListOf(first)
            if (p.supportsBatch && first.key.context.isEmpty() && first.priority < 2 && first.retries == 0 && first.segments == null) {
                var size = first.key.marked.length
                val iterator = pending.iterator()
                while (iterator.hasNext() && group.size < 16) {
                    val other = iterator.next()
                    if (other.key.context.isNotEmpty()) continue
                    if (other.key.route != route || other.priority != first.priority || other.retries != 0 || other.segments != null) continue
                    if (size + other.key.marked.length > 12000) continue
                    size += other.key.marked.length
                    iterator.remove()
                    group.add(other)
                }
            }
            busy[p.id] = (busy[p.id] ?: 0) + 1
            workers.execute { execute(group, route) }
        }
    }

    private fun markerError() = org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.TranslationFailedAlert1)

    private fun execute(group: List<Request>, route: Route) {
        val provider = route.provider
        running.set(group)
        try {
            val inputs = group.map { EntityKeeper.protect(it.key.marked, it.key.literal) }
            val texts = inputs.map { it.first }
            val first = group.first()
            val segments = first.segments
            if (segments != null) {
                var partial = false
                val value = EntityKeeper.translateSegments(texts.first()) { part ->
                    if (first.cancelled) throw IOException("Cancelled")
                    segments[part] ?: try {
                        val translated = provider.translate(part, route.language, first.key.context).trim()
                        if (translated.isBlank() || EntityKeeper.MARKER_PATTERN.containsMatchIn(translated)) {
                            throw IOException("Invalid translation segment")
                        }
                        segments[part] = translated
                        translated
                    } catch (error: IOException) {
                        if (error is ProviderConfigException || error is ProviderRateLimitException ||
                            first.retries < 2 || first.slot.kind == TranslateEngine.DRAFT) throw error
                        partial = true
                        part
                    }
                }
                if (value == null || segments.isEmpty()) finish(first, null, markerError())
                else finish(first, EntityKeeper.restore(value, inputs.first().second), null, cacheable = !partial)
                return
            }
            val results = if (group.size == 1) listOf(provider.translate(texts.first(), route.language, group.first().key.context))
                else provider.batch(texts, route.language)
            if (results.size != group.size) throw IOException("Incomplete translation batch")
            group.forEachIndexed { index, job ->
                val input = inputs[index]
                if (results[index].isBlank()) {
                    retryOrFinish(job, IOException("Empty translation"), 0)
                    return@forEachIndexed
                }
                if (!EntityKeeper.validMarkers(input.first, results[index])) {
                    synchronized(this) {
                        if (!job.cancelled && pending.size < 200 && EntityKeeper.MARKER_PATTERN.containsMatchIn(input.first)) {
                            job.segments = mutableMapOf()
                            pending.add(job)
                        } else finish(job, null, markerError())
                    }
                    return@forEachIndexed
                }
                val value = EntityKeeper.restore(results[index], input.second)
                if (value.isBlank()) finish(job, null, "Empty translation")
                else finish(job, value, null)
            }
        } catch (error: Exception) {
            synchronized(this) {
                val delay = (error as? ProviderRateLimitException)?.delayMs ?: 0L
                if (delay > 0 && group.any { !it.cancelled }) {
                    blocked[provider.id] = maxOf(blocked[provider.id] ?: 0L, SystemClock.elapsedRealtime() + delay)
                }
                group.forEach { retryOrFinish(it, error, delay) }
            }
        } finally {
            running.remove()
            synchronized(this) {
                busy[provider.id] = busy.getValue(provider.id) - 1
                schedule(SystemClock.elapsedRealtime())
            }
        }
    }

    @Synchronized private fun retryOrFinish(job: Request, error: Exception, delay: Long) {
        if (job.cancelled) return
        if (job.retries < 2 && pending.size < 200 && error !is ProviderConfigException && delay <= 10000 &&
            (error is IOException || error is org.json.JSONException)) {
            job.ready = SystemClock.elapsedRealtime() + maxOf(delay, 1000L shl job.retries++)
            pending.add(job)
        } else finish(job, null, error.message ?: error.javaClass.simpleName)
    }

    @Synchronized private fun finish(job: Request, value: String?, error: String?, cacheable: Boolean = true) {
        if (job.cancelled) return
        if (value != null) failures.remove(job.slot)
        if (cacheable && job.version == version && job.priority < 2) {
            if (value != null) cache.put(job.key, value)
            else if (error != null) failures.put(job.slot, job.key to SystemClock.elapsedRealtime())
        }
        AndroidUtilities.runOnUIThread {
            synchronized(this) {
                if (active[job.slot] !== job) return@runOnUIThread
                active.remove(job.slot)
            }
            job.listeners.forEach { it(value, error) }
        }
    }
}
