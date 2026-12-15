package desu.inugram.helpers

import java.net.HttpURLConnection
import java.net.URL

internal object Http {

    data class Response(val code: Int, val body: String)

    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        connectTimeout: Int,
        readTimeout: Int,
        maxChars: Int = 0,
        followRedirects: Boolean = true,
    ): Response {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            if (!followRedirects) conn.instanceFollowRedirects = false
            conn.requestMethod = method
            conn.connectTimeout = connectTimeout
            conn.readTimeout = readTimeout
            if (body != null) conn.doOutput = true
            for ((name, value) in headers) conn.setRequestProperty(name, value)
            if (body != null) conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            // entiny: maxChars > 0 stops reading one char past the limit, so a huge body is never held in memory whole
            val text = stream?.bufferedReader()?.use { if (maxChars > 0) readLimited(it, maxChars) else it.readText() } ?: ""
            return Response(code, text)
        } finally {
            conn.disconnect()
        }
    }

    private fun readLimited(reader: java.io.Reader, limit: Int): String {
        val out = StringBuilder()
        val buffer = CharArray(8192)
        while (out.length <= limit) {
            val read = reader.read(buffer, 0, minOf(buffer.size, limit + 1 - out.length))
            if (read < 0) break
            out.append(buffer, 0, read)
        }
        return out.toString()
    }
}
