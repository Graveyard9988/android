package desu.inugram.helpers.pillstack.custom

import android.net.Uri
import android.os.SystemClock
import android.util.JsonReader
import android.util.JsonToken
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.core.pillstack.PillTemplate
import desu.inugram.helpers.pillstack.ExchangeRates
import desu.inugram.helpers.pillstack.PillCurrencies
import desu.inugram.helpers.pillstack.WeatherLocationHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.UserConfig
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

internal fun InputStream.readPillText(limit: Int): String {
    val output = ByteArrayOutputStream()
    val bytes = ByteArray(8192)
    while (true) {
        val count = read(bytes)
        if (count < 0) break
        require(output.size() + count <= limit)
        output.write(bytes, 0, count)
    }
    return output.toString("UTF-8")
}

internal data class PillResponse(
    val status: Int,
    val latency: Long,
    val body: String,
    val json: Any?,
    val time: Long = System.currentTimeMillis() / 1000,
    val decoded: Boolean = true,
) {
    fun template() = PillTemplate(json, status, latency, time, body)

    val fields: List<Pair<String, String>> by lazy(LazyThreadSafetyMode.NONE) {
        val result = mutableListOf<Pair<String, String>>()
        fun add(path: String, value: Any?, groupSize: Int? = null) {
            if (path.length > 200 || result.size >= 100) return
            when (value) {
                is Map<*, *> -> for ((key, child) in value) {
                    val name = key.toString()
                    if (name.any { it in "\"{}|\r\n" }) continue
                    val next = if (plain.matches(name)) listOf(path, name).filter { it.isNotEmpty() }.joinToString(".")
                        else "$path[\"$name\"]"
                    add(next, child, groupSize)
                    if (result.size >= 100) return
                }
                is List<*> -> {
                    val item = value.firstOrNull { it != null }
                    if (item == null) result.add("$path[*]" to "[${value.size}]")
                    else add("$path[*]", item, value.size)
                    if (groupSize == null) value.take(12).forEachIndexed { i, child -> add("$path[$i]", child) }
                }
                null -> Unit
                else -> result.add(path.ifEmpty { "$" } to (groupSize?.let { "[$it]" } ?: value.toString().take(64)))
            }
        }
        add("", json)
        result
    }

    companion object {
        private val plain = Regex("[a-zA-Z_][a-zA-Z0-9_-]*")
    }
}

internal object PillRequest {
    private const val MAX_BODY = 512 * 1024
    private const val MAX_DECODED = 6
    private val workers = Executors.newFixedThreadPool(2)
    private data class Request(val account: Int, val generation: Long, val owner: Long, val url: String,
        val headers: Map<String, String>, val body: String?) {
        fun current() = InuConfig.PILL_STACK_ENABLED.value && UserConfig.selectedAccount == account &&
            InuHooks.isCurrentSlot(account, generation) && UserConfig.getInstance(account).clientUserId == owner
    }
    private class Pending {
        @Volatile var cancelled = false
        @Volatile var started = false
        val listeners = LinkedHashMap<Any, (PillResponse?) -> Unit>()
    }
    private data class Cached(val response: PillResponse?, val at: Long)
    private val cache = LinkedHashMap<Request, Cached>(32, 0.75f, true)
    private val pending = HashMap<Request, Pending>()

    fun clear() {
        cache.clear()
        val calls = pending.values.toList()
        pending.clear()
        for (call in calls) {
            call.cancelled = true
            call.listeners.values.toList().forEach { it(null) }
            call.listeners.clear()
        }
    }

    fun forget(spec: PillSpec, keys: Map<String, String>) {
        if (!spec.http) return
        val request = prepare(spec, keys) ?: return
        cache.remove(request)
        val call = pending.remove(request) ?: return
        call.cancelled = true
        call.listeners.values.forEach { it(null) }
        call.listeners.clear()
    }

    private fun remember(request: Request, response: PillResponse?, at: Long) {
        cache[request] = Cached(response, at)
        if (cache.size > CustomPills.MAX_COUNT) cache.remove(cache.keys.first())
        if (cache.size <= MAX_DECODED) return
        val old = cache.entries.elementAt(cache.size - MAX_DECODED - 1)
        val data = old.value.response ?: return
        if (data.json != null) old.setValue(Cached(data.copy(json = null, decoded = false), old.value.at))
    }

    fun unsubscribe(owner: Any) {
        val iterator = pending.values.iterator()
        while (iterator.hasNext()) {
            val call = iterator.next()
            if (call.listeners.remove(owner) != null && call.listeners.isEmpty() && !call.started) {
                call.cancelled = true
                iterator.remove()
            }
        }
    }

    fun fetch(owner: Any, spec: PillSpec, keys: Map<String, String>, force: Boolean, callback: (PillResponse?) -> Unit) {
        if (!InuConfig.PILL_STACK_ENABLED.value || !spec.http || !spec.validRequest()) return callback(null)
        val request = prepare(spec, keys) ?: return callback(null)
        cache.keys.removeAll { it.account != request.account || it.generation != request.generation || it.owner != request.owner }
        val saved = cache[request]
        var reuse: Cached? = null
        if (!force && saved != null) {
            val age = SystemClock.elapsedRealtime() - saved.at
            val ttl = if (saved.response == null) 60_000L else spec.refresh * 1000L
            if (age < ttl || (spec.refresh == 0 && saved.response != null)) {
                if (saved.response?.decoded != false) return callback(saved.response)
                reuse = saved
            }
        }
        pending[request]?.let { it.listeners[owner] = callback; return }
        if (pending.size >= 8) return callback(null)
        val call = Pending()
        call.listeners[owner] = callback
        pending[request] = call
        workers.execute {
            call.started = true
            val response = try {
                if (call.cancelled || !request.current()) null
                else reuse?.response?.let { it.copy(json = parseJson(it.body), decoded = true) } ?: execute(request)
            } catch (_: Exception) {
                null
            }
            AndroidUtilities.runOnUIThread {
                if (pending[request] !== call) return@runOnUIThread
                pending.remove(request)
                val current = request.current()
                if (current) remember(request, response, reuse?.at ?: SystemClock.elapsedRealtime())
                for (listener in call.listeners.values) listener(if (current) response else null)
            }
        }
    }

    private fun prepare(spec: PillSpec, keys: Map<String, String>): Request? {
        val account = UserConfig.selectedAccount
        val variables = spec.variables()
        if (spec.secretNames().any { keys[it].isNullOrEmpty() }) return null
        if (("lat" in variables || "lon" in variables) && !WeatherLocationHelper.hasFixedPoint()) return null
        val values = variables.associateWith {
            when (it) {
                "lang" -> LocaleController.getInstance().currentLocale.language
                "currency" -> ExchangeRates.resolveTargetCurrency(PillCurrencies.AUTO, account)
                "lat" -> WeatherLocationHelper.latitude().toString()
                "lon" -> WeatherLocationHelper.longitude().toString()
                else -> keys[it.removePrefix("secret.")].orEmpty()
            }
        }
        fun expand(input: String, encode: Boolean = false) = PillSpec.variable.replace(input) {
            val value = values[it.groupValues[1]].orEmpty()
            if (encode) Uri.encode(value) else value
        }
        val url = expand(spec.url, true)
        if (!PillSpec.validUrl(url)) return null
        val headers = spec.headers.mapValues { expand(it.value) }
        if (headers.values.any { '\r' in it || '\n' in it }) return null
        return Request(account, InuHooks.slotGeneration(account), UserConfig.getInstance(account).clientUserId, url, headers,
            if (spec.method == "POST") expand(spec.body) else null)
    }

    private fun execute(request: Request): PillResponse {
        val connection = URL(request.url).openConnection() as HttpURLConnection
        val start = SystemClock.elapsedRealtime()
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 8000
            connection.readTimeout = 10000
            for ((name, value) in request.headers) connection.setRequestProperty(name, value)
            request.body?.let {
                connection.requestMethod = "POST"
                connection.doOutput = true
                if (request.headers.keys.none { key -> key.equals("Content-Type", true) }) {
                    connection.setRequestProperty("Content-Type", "application/json")
                }
                connection.outputStream.use { stream -> stream.write(it.toByteArray()) }
            }
            val status = connection.responseCode
            require(connection.contentLength <= MAX_BODY)
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val body = stream?.use { it.readPillText(MAX_BODY) }.orEmpty()
            val elapsed = SystemClock.elapsedRealtime() - start
            val parsed = runCatching { parseJson(body) }.getOrNull()
            return PillResponse(status, elapsed, body, parsed)
        } finally {
            connection.disconnect()
        }
    }

    fun parseJson(text: String): Any? = JsonReader(StringReader(text)).use {
        val result = readValue(it, 0)
        require(it.peek() == JsonToken.END_DOCUMENT)
        result
    }

    private fun readValue(reader: JsonReader, depth: Int): Any? {
        require(depth <= 32)
        return when (reader.peek()) {
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                val list = ArrayList<Any?>()
                while (reader.hasNext()) {
                    require(list.size < 10000)
                    list.add(readValue(reader, depth + 1))
                }
                reader.endArray()
                list
            }
            JsonToken.BEGIN_OBJECT -> {
                reader.beginObject()
                val map = LinkedHashMap<String, Any?>()
                while (reader.hasNext()) {
                    require(map.size < 10000)
                    map[reader.nextName()] = readValue(reader, depth + 1)
                }
                reader.endObject()
                map
            }
            JsonToken.STRING -> reader.nextString()
            JsonToken.NUMBER -> reader.nextString().let { it.toLongOrNull() ?: it.toDoubleOrNull() }
            JsonToken.BOOLEAN -> reader.nextBoolean()
            JsonToken.NULL -> { reader.nextNull(); null }
            else -> error("JSON")
        }
    }
}
