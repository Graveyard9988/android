package desu.inugram.helpers

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

internal object Http {
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024

    data class Response(val code: Int, val body: String)

    class Cancellation {
        private val current = AtomicReference<HttpURLConnection?>()
        @Volatile var cancelled = false
            private set

        fun cancel(disconnect: (HttpURLConnection) -> Unit) {
            cancelled = true
            current.getAndSet(null)?.let(disconnect)
        }

        fun attach(conn: HttpURLConnection) {
            current.set(conn)
            checkActive()
        }

        fun detach(conn: HttpURLConnection) {
            current.compareAndSet(conn, null)
        }

        fun checkActive() {
            if (cancelled) throw InterruptedIOException("Request cancelled")
        }
    }

    fun readBody(conn: HttpURLConnection, code: Int, cancellation: Cancellation? = null): String {
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        return stream?.use {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                cancellation?.checkActive()
                val count = it.read(buffer)
                if (count < 0) break
                if (count > MAX_RESPONSE_BYTES - bytes.size()) throw IOException("Response exceeds 4 MiB (status $code)")
                bytes.write(buffer, 0, count)
            }
            bytes.toString("UTF-8")
        }.orEmpty()
    }

    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        connectTimeout: Int,
        readTimeout: Int,
        cancellation: Cancellation? = null,
    ): Response {
        cancellation?.checkActive()
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            if (headers.keys.any { it.equals("x-goog-api-key", true) || it.equals("Authorization", true) }) {
                conn.instanceFollowRedirects = false
            }
            conn.requestMethod = method
            conn.connectTimeout = connectTimeout
            conn.readTimeout = readTimeout
            if (body != null) conn.doOutput = true
            for ((name, value) in headers) conn.setRequestProperty(name, value)
            cancellation?.attach(conn)
            if (body != null) conn.outputStream.use { it.write(body) }
            cancellation?.checkActive()
            val code = conn.responseCode
            val text = readBody(conn, code, cancellation)
            cancellation?.checkActive()
            return Response(code, text)
        } finally {
            cancellation?.detach(conn)
            conn.disconnect()
        }
    }
}
