package desu.inugram.helpers.proxy

import android.util.Base64
import org.telegram.utils.proxy.ProxySettings
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Native tgnet only speaks SOCKS5 and MTProto. HTTP and HTTPS proxies are reached through this
 * bridge: a SOCKS5 server on 127.0.0.1 that turns every CONNECT request into an HTTP CONNECT
 * towards the real proxy (over TLS for HTTPS). The bridge asks for a random user and password,
 * so other apps on the device cannot use it as an open relay.
 */
class HttpProxyBridge(private val upstream: ProxySettings) : Closeable {
    val user = randomToken(12)
    val password = randomToken(16)

    @Volatile
    var port = 0
        private set

    @Volatile
    private var server: ServerSocket? = null
    private var closed = false
    private val connections = HashSet<Socket>()
    private val threadId = AtomicInteger()
    private val pool = Executors.newCachedThreadPool(ThreadFactory { r ->
        Thread(r, "inu-http-bridge-${threadId.incrementAndGet()}").apply { isDaemon = true }
    })

    val running: Boolean get() = server?.isClosed == false

    /** Returns the local port, or 0 when it could not be opened. */
    fun start(): Int {
        if (running) return port
        return try {
            val socket = ServerSocket(0, 50, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
            server = socket
            port = socket.localPort
            pool.execute { acceptLoop(socket) }
            port
        } catch (_: Throwable) {
            close()
            0
        }
    }

    override fun close() {
        try {
            server?.close()
        } catch (_: Throwable) {
        }
        port = 0
        val open = synchronized(connections) {
            closed = true
            connections.toList().also { connections.clear() }
        }
        open.forEach { closeQuietly(it) }
        pool.shutdownNow()
    }

    fun matches(settings: ProxySettings) = upstream == settings

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: Throwable) {
                break
            }
            try {
                track(client)
                pool.execute { serve(client) }
            } catch (_: Throwable) {
                untrack(client)
            }
        }
    }

    private fun track(socket: Socket) {
        synchronized(connections) {
            if (closed) {
                closeQuietly(socket)
                throw IOException("bridge closed")
            }
            connections.add(socket)
        }
    }

    private fun untrack(socket: Socket) {
        synchronized(connections) { connections.remove(socket) }
        closeQuietly(socket)
    }

    private fun serve(client: Socket) {
        var remote: Socket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = DataInputStream(client.getInputStream())
            val output = client.getOutputStream()

            // greeting: only user/password is accepted
            if (input.readUnsignedByte() != 5) return
            val methods = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
            if (!methods.contains(0x02)) {
                output.write(byteArrayOf(5, 0xff.toByte()))
                return
            }
            output.write(byteArrayOf(5, 2))

            // RFC 1929 auth
            if (input.readUnsignedByte() != 1) return
            val givenUser = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
            val givenPassword = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
            val ok = java.security.MessageDigest.isEqual(givenUser, user.toByteArray()) &&
                java.security.MessageDigest.isEqual(givenPassword, password.toByteArray())
            output.write(byteArrayOf(1, (if (ok) 0 else 1).toByte()))
            if (!ok) return

            // request
            if (input.readUnsignedByte() != 5) return
            val command = input.readUnsignedByte()
            input.readUnsignedByte()
            val host = when (input.readUnsignedByte()) {
                1 -> ByteArray(4).also { input.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress }
                4 -> ByteArray(16).also { input.readFully(it) }.let { "[" + InetAddress.getByAddress(it).hostAddress + "]" }
                3 -> String(ByteArray(input.readUnsignedByte()).also { input.readFully(it) }, Charsets.US_ASCII)
                else -> {
                    reply(output, 8)
                    return
                }
            }
            val targetPort = input.readUnsignedShort()
            if (command != 1) {
                reply(output, 7)
                return
            }

            val out = try {
                openTunnel(host!!, targetPort)
            } catch (_: Throwable) {
                reply(output, 5)
                return
            }
            remote = out
            reply(output, 0)
            client.soTimeout = 0

            pool.execute {
                pipe(out.getInputStream(), output)
                untrack(client)
                untrack(out)
            }
            pipe(input, out.getOutputStream())
        } catch (_: Throwable) {
        } finally {
            untrack(client)
            remote?.let { untrack(it) }
        }
    }

    internal fun openTunnel(targetHost: String, targetPort: Int): Socket {
        var socket: Socket? = null
        try {
            val plain = Socket()
            socket = plain
            track(plain)
            plain.tcpNoDelay = true
            plain.connect(InetSocketAddress(upstream.address, upstream.port), CONNECT_TIMEOUT_MS)
            plain.soTimeout = HANDSHAKE_TIMEOUT_MS
            var tunnel: Socket = plain
            if (upstream.type == ProxySettings.Type.HTTPS) {
                val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                    .createSocket(plain, upstream.address, upstream.port, true) as SSLSocket
                socket = tls
                synchronized(connections) {
                    connections.remove(plain)
                    track(tls)
                }
                tls.startHandshake()
                // entiny: the default factory does not check the host name for a raw socket
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(upstream.address, tls.session)) {
                    throw IOException("certificate does not match ${upstream.address}")
                }
                tunnel = tls
            }

            require(targetHost.isNotEmpty() && targetHost.none { it.isWhitespace() || it.isISOControl() })
            val host = if (':' in targetHost) "[" + targetHost.removeSurrounding("[", "]") + "]" else targetHost
            val target = "$host:$targetPort"
            val request = StringBuilder("CONNECT $target HTTP/1.1\r\nHost: $target\r\n")
            if (upstream.user.isNotEmpty() || upstream.password.isNotEmpty()) {
                val credentials = "${upstream.user}:${upstream.password}".toByteArray(Charsets.UTF_8)
                request.append("Proxy-Authorization: Basic ").append(Base64.encodeToString(credentials, Base64.NO_WRAP)).append("\r\n")
            }
            request.append("Proxy-Connection: Keep-Alive\r\n\r\n")
            tunnel.getOutputStream().apply {
                write(request.toString().toByteArray(Charsets.US_ASCII))
                flush()
            }

            val status = readHeaders(tunnel.getInputStream())
            val code = status.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull()
            if (code == null || code !in 200..299) throw IOException("proxy answered $code")
            tunnel.soTimeout = 0
            return tunnel
        } catch (t: Throwable) {
            socket?.let { untrack(it) }
            throw t
        }
    }

    /** Reads byte by byte so that nothing after the blank line is consumed. */
    private fun readHeaders(input: InputStream): String {
        val buffer = StringBuilder()
        while (!buffer.endsWith("\r\n\r\n")) {
            val b = input.read()
            if (b < 0) throw IOException("proxy closed the connection")
            buffer.append(b.toChar())
            if (buffer.length > MAX_HEADERS) throw IOException("proxy headers too large")
        }
        return buffer.toString()
    }

    private fun reply(output: OutputStream, code: Int) {
        // a single write: the native side reads each answer with one recv
        output.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
        output.flush()
    }

    private fun pipe(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val read = from.read(buffer)
                if (read < 0) break
                to.write(buffer, 0, read)
                to.flush()
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val HANDSHAKE_TIMEOUT_MS = 15_000
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val MAX_HEADERS = 16 * 1024
        private const val CHECK_LIFETIME_MS = 45_000L
        private val random = SecureRandom()
        private val timer: ScheduledExecutorService by lazy {
            Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "inu-http-bridge-timer").apply { isDaemon = true } }
        }
        private var current: HttpProxyBridge? = null

        private fun randomToken(bytes: Int): String {
            val data = ByteArray(bytes).also(random::nextBytes)
            return data.joinToString("") { "%02x".format(it) }
        }

        private fun closeQuietly(socket: Socket) {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        fun isBridged(settings: ProxySettings?): Boolean {
            val type = settings?.type
            return type == ProxySettings.Type.HTTP || type == ProxySettings.Type.HTTPS
        }

        /** The bridge that carries the real traffic; reused while the settings stay the same. */
        @JvmStatic
        @Synchronized
        fun active(settings: ProxySettings): HttpProxyBridge? {
            current?.let { if (it.running && it.matches(settings)) return it }
            current?.close()
            val bridge = HttpProxyBridge(settings)
            if (bridge.start() == 0) {
                current = null
                return null
            }
            current = bridge
            return bridge
        }

        @JvmStatic
        @Synchronized
        fun stopActive() {
            current?.close()
            current = null
        }

        /** A short-lived bridge for the "check proxy" button; the caller closes it, a timer is the fallback. */
        @JvmStatic
        fun forCheck(settings: ProxySettings): HttpProxyBridge? {
            val bridge = HttpProxyBridge(settings)
            if (bridge.start() == 0) return null
            timer.schedule(Runnable { bridge.close() }, CHECK_LIFETIME_MS, TimeUnit.MILLISECONDS)
            return bridge
        }
    }
}
