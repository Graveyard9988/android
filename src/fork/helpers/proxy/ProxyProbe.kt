package desu.inugram.helpers.proxy

import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal object ProxyProbe {
    fun target(raw: String): URI? = runCatching {
        val uri = URI(URI(raw).toASCIIString())
        require(uri.scheme?.lowercase() in listOf("http", "https"))
        require(!uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawFragment == null)
        require(uri.port == -1 || uri.port in 1..65535)
        require(uri.host.length <= 255 && !uri.rawAuthority.endsWith(":"))
        uri
    }.getOrNull()

    fun measure(uri: URI, tunnel: (String, Int) -> Socket): Long {
        val secure = uri.scheme.equals("https", true)
        val port = if (uri.port > 0) uri.port else if (secure) 443 else 80
        val start = System.nanoTime()
        tunnel(uri.host, port).use { raw ->
            raw.soTimeout = 15_000
            val socket = if (secure) {
                val host = uri.host.removeSurrounding("[", "]")
                val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                    .createSocket(raw, host, port, true) as SSLSocket
                tls.startHandshake()
                require(HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.session))
                tls
            } else raw
            socket.use {
                val path = uri.rawPath.ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
                val request = "GET $path HTTP/1.1\r\nHost: ${uri.rawAuthority}\r\nConnection: close\r\n\r\n"
                it.getOutputStream().apply { write(request.toByteArray(Charsets.US_ASCII)); flush() }
                val status = ByteArray(12)
                DataInputStream(it.getInputStream()).readFully(status)
                require(String(status, Charsets.US_ASCII).matches(Regex("""HTTP/1\.[01] [23][0-9]{2}""")))
                return ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            }
        }
    }

    fun socks(address: String, port: Int, user: String, password: String, host: String, destination: Int): Socket {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(address, port), 15_000)
            socket.soTimeout = 15_000
            val input = DataInputStream(socket.getInputStream())
            val out = socket.getOutputStream()
            val auth = user.isNotEmpty() || password.isNotEmpty()
            out.write(if (auth) byteArrayOf(5, 2, 0, 2) else byteArrayOf(5, 1, 0))
            require(input.readUnsignedByte() == 5)
            val method = input.readUnsignedByte()
            if (auth && method == 2) {
                val u = user.toByteArray()
                val p = password.toByteArray()
                require(u.size <= 255 && p.size <= 255)
                out.write(byteArrayOf(1, u.size.toByte()) + u + byteArrayOf(p.size.toByte()) + p)
                require(input.readUnsignedShort() == 0x0100)
            } else require(method == 0)
            val name = host.removeSurrounding("[", "]").toByteArray(Charsets.US_ASCII)
            require(name.size in 1..255)
            out.write(byteArrayOf(5, 1, 0, 3, name.size.toByte()) + name +
                byteArrayOf((destination shr 8).toByte(), destination.toByte()))
            require(input.readUnsignedShort() == 0x0500 && input.readUnsignedByte() == 0)
            val size = when (input.readUnsignedByte()) {
                1 -> 4
                3 -> input.readUnsignedByte()
                4 -> 16
                else -> error("Invalid SOCKS reply")
            }
            input.readFully(ByteArray(size + 2))
            return socket
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }
}
