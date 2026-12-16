package desu.inugram.helpers

import java.io.IOException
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
        maxChars: Int = Int.MAX_VALUE,
        followRedirects: Boolean = true,
    ): Response {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            if (!followRedirects || headers.keys.any { it.equals("x-goog-api-key", true) || it.equals("Authorization", true) }) {
                conn.instanceFollowRedirects = false
            }
            conn.requestMethod = method
            conn.connectTimeout = connectTimeout
            conn.readTimeout = readTimeout
            if (body != null) conn.doOutput = true
            for ((name, value) in headers) conn.setRequestProperty(name, value)
            if (body != null) conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        if (n > maxChars - out.length) throw IOException("Provider response too large")
                        out.append(buffer, 0, n)
                    }
                    out.toString()
                } ?: ""
            return Response(code, text)
        } finally {
            conn.disconnect()
        }
    }
}
