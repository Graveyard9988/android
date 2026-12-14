package desu.inugram.helpers.proxy

import android.os.SystemClock
import org.telegram.messenger.FileLog
import java.io.Closeable
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

class WsTunnel(private val secret: ByteArray, private val onDied: (WsTunnel) -> Unit) {
    @Volatile private var server: ServerSocket? = null
    @Volatile var isRunning = false
        private set
    private val threadId = AtomicInteger()
    private val pool = Executors.newCachedThreadPool(ThreadFactory { r ->
        Thread(r, "inu-ws-tunnel-${threadId.incrementAndGet()}").apply { isDaemon = true }
    })
    private val open = ConcurrentHashMap.newKeySet<Closeable>()
    private val routes = ConcurrentHashMap<Int, Route>()
    private val wsStreams = AtomicInteger()
    private val tcpStreams = AtomicInteger()
    val hasWebSocket: Boolean get() = wsStreams.get() > 0
    val hasTcp: Boolean get() = tcpStreams.get() > 0
    @Volatile var connectionFailed = false
        private set

    private class Route {
        @Volatile var preferred = 0
        @Volatile var wsBlockedUntil = 0L
    }

    val port: Int get() = if (isRunning) server?.localPort ?: 0 else 0

    fun start(preferredPort: Int): Int {
        server?.let { return it.localPort }
        val srv = ServerSocket()
        srv.reuseAddress = true
        try {
            srv.bind(InetSocketAddress(InetAddress.getByName(HOST), preferredPort))
        } catch (_: Throwable) {
            try {
                srv.bind(InetSocketAddress(InetAddress.getByName(HOST), 0))
            } catch (t: Throwable) {
                closeQuietly(srv)
                throw t
            }
        }
        server = srv
        isRunning = true
        pool.execute { acceptLoop(srv) }
        pool.execute { watchdog() }
        return srv.localPort
    }

    fun stop() {
        isRunning = false
        closeQuietly(server)
        server = null
        for (c in open) closeQuietly(c)
        open.clear()
        pool.shutdownNow()
    }

    private fun acceptLoop(srv: ServerSocket) {
        while (isRunning && !srv.isClosed) {
            val client = try {
                srv.accept()
            } catch (_: Throwable) {
                break
            }
            track(client)
            try {
                pool.execute {
                    try {
                        handle(client)
                    } catch (_: Throwable) {
                        release(client)
                    }
                }
            } catch (_: Throwable) {
                release(client)
            }
        }
        if (isRunning) {
            isRunning = false
            onDied(this)
        }
    }

    private fun watchdog() {
        try {
            while (isRunning) {
                Thread.sleep(WATCHDOG_INTERVAL_MS)
                val now = SystemClock.elapsedRealtime()
                for (c in open) {
                    if (c is WsClient && c.writingSince != 0L && now - c.writingSince > WRITE_STALL_MS) release(c)
                }
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun handle(client: Socket) {
        client.tcpNoDelay = true
        val input = DataInputStream(client.getInputStream())
        val init = ByteArray(Obfuscated2.INIT_LEN)
        val session = try {
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            input.readFully(init)
            client.soTimeout = 0
            Obfuscated2.acceptClient(init, secret)
        } catch (_: Throwable) {
            null
        }
        if (session == null) {
            release(client)
            return
        }
        val dc = abs(session.dc).let { DC_ALIASES[it] ?: it }
        val media = session.dc < 0
        val upstream = Obfuscated2.connectServer(session.tag, session.dc)
        val ws = openWs(dc, media)
        if (ws != null) {
            track(ws)
            bridgeWs(client, input, session, upstream, ws)
        } else {
            bridgeTcp(client, input, session, upstream, dc, if (media) -dc else dc)
        }
    }

    private fun openWs(dc: Int, media: Boolean): WsClient? {
        if (dc !in 1..5) return null
        val route = routes.getOrPut(if (media) -dc else dc) { Route() }
        if (SystemClock.elapsedRealtime() < route.wsBlockedUntil) return null
        val hosts = if (media) arrayOf("kws$dc-1.$WS_DOMAIN", "kws$dc.$WS_DOMAIN") else arrayOf("kws$dc.$WS_DOMAIN", "kws$dc-1.$WS_DOMAIN")
        val first = route.preferred
        val deadline = SystemClock.elapsedRealtime() + CONNECT_TIMEOUT_MS + WS_HANDSHAKE_TIMEOUT_MS
        for (attempt in hosts.indices) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (!isRunning || remaining < 500) return null
            val index = (first + attempt) % hosts.size
            val host = hosts[index]
            try {
                return WsClient.connect(host, "/apiws", minOf(CONNECT_TIMEOUT_MS, remaining.toInt() / 2),
                    minOf(WS_HANDSHAKE_TIMEOUT_MS, remaining.toInt() / 2)).also {
                    route.preferred = index
                    route.wsBlockedUntil = 0L
                }
            } catch (e: Exception) {
                FileLog.d("inu ws tunnel: $host failed: ${e.message}")
                route.preferred = 1 - index
            }
        }
        route.wsBlockedUntil = SystemClock.elapsedRealtime() + WS_COOLDOWN_MS
        return null
    }

    private fun bridgeWs(client: Socket, input: InputStream, session: Obfuscated2.Session, upstream: Obfuscated2.Outgoing, ws: WsClient) {
        val out = try {
            client.getOutputStream()
        } catch (t: Throwable) {
            release(ws)
            throw t
        }
        pool.execute {
            var received = false
            try {
                while (true) {
                    val frame = ws.receive() ?: break
                    if (frame.isEmpty()) continue
                    if (!received) {
                        wsStreams.incrementAndGet()
                        received = true
                        connectionFailed = false
                    }
                    out.write(session.encrypt.process(upstream.decrypt.process(frame)))
                    out.flush()
                }
            } catch (_: Throwable) {
            } finally {
                if (received) wsStreams.decrementAndGet()
                release(ws)
                release(client)
            }
        }
        try {
            ws.send(upstream.header)
            val packets = DataInputStream(input.buffered(BUFFER_SIZE))
            while (isRunning) {
                ws.send(upstream.encrypt.process(readPacket(packets, session)))
            }
        } catch (_: Throwable) {
        } finally {
            release(ws)
            release(client)
        }
    }

    private fun bridgeTcp(client: Socket, input: InputStream, session: Obfuscated2.Session, upstream: Obfuscated2.Outgoing, dc: Int, routeKey: Int) {
        val ip = DC_IPS[dc]
        if (ip == null) {
            release(client)
            return
        }
        val remote = Socket(Proxy.NO_PROXY)
        track(remote)
        val remoteOut: OutputStream
        val remoteIn: InputStream
        val clientOut: OutputStream
        try {
            remote.connect(InetSocketAddress(ip, 443), CONNECT_TIMEOUT_MS)
            remote.tcpNoDelay = true
            remoteOut = remote.getOutputStream()
            remoteIn = remote.getInputStream()
            clientOut = client.getOutputStream()
            remoteOut.write(upstream.header)
            remoteOut.flush()
        } catch (t: Throwable) {
            FileLog.d("inu ws tunnel: tcp dc$dc failed: ${t.message}")
            connectionFailed = true
            routes[routeKey]?.wsBlockedUntil = 0L
            release(remote)
            release(client)
            return
        }
        pool.execute { pump(remoteIn, clientOut, upstream.decrypt, session.encrypt, client, remote, true) }
        pump(input, remoteOut, session.decrypt, upstream.encrypt, client, remote)
    }

    private fun pump(from: InputStream, to: OutputStream, dec: Obfuscated2.Ctx, enc: Obfuscated2.Ctx, a: Socket, b: Socket, incoming: Boolean = false) {
        var received = false
        try {
            val buf = ByteArray(BUFFER_SIZE)
            while (true) {
                val n = from.read(buf)
                if (n < 0) break
                if (incoming && !received) {
                    tcpStreams.incrementAndGet()
                    received = true
                    connectionFailed = false
                }
                to.write(enc.process(dec.process(buf, 0, n)))
                to.flush()
            }
        } catch (_: Throwable) {
        } finally {
            if (received) tcpStreams.decrementAndGet()
            release(a)
            release(b)
        }
    }

    private fun track(c: Closeable) {
        open.add(c)
        if (!isRunning) release(c)
    }

    private fun release(c: Closeable) {
        open.remove(c)
        closeQuietly(c)
    }

    private fun readPacket(input: DataInputStream, session: Obfuscated2.Session): ByteArray {
        fun read(count: Int): ByteArray = session.decrypt.process(ByteArray(count).also { input.readFully(it) })
        val header: ByteArray
        val length: Int
        if (session.tag == Obfuscated2.TAG_ABRIDGED) {
            val first = read(1)
            val words = first[0].toInt() and 0x7f
            header = if (words == 0x7f) first + read(3) else first
            length = if (words < 0x7f) words * 4 else 4 * ((header[1].toInt() and 255) or
                ((header[2].toInt() and 255) shl 8) or ((header[3].toInt() and 255) shl 16))
        } else {
            header = read(4)
            length = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN).int and Int.MAX_VALUE
        }
        if (length !in 1..MAX_PACKET) throw java.io.IOException("invalid packet length: $length")
        return header + read(length)
    }

    companion object {
        const val HOST = "127.0.0.1"
        private const val WS_DOMAIN = "web.telegram.org"
        private const val MAX_PACKET = 16 * 1024 * 1024
        private const val CONNECT_TIMEOUT_MS = 3000
        private const val WS_HANDSHAKE_TIMEOUT_MS = 3500
        private const val HANDSHAKE_TIMEOUT_MS = 10000
        private const val WS_COOLDOWN_MS = 60_000L
        private const val WATCHDOG_INTERVAL_MS = 10_000L
        private const val WRITE_STALL_MS = 30_000L
        private const val BUFFER_SIZE = 64 * 1024
        private val DC_ALIASES = mapOf(203 to 2)
        private val DC_IPS = mapOf(
            1 to "149.154.175.53",
            2 to "149.154.167.51",
            3 to "149.154.175.100",
            4 to "149.154.167.91",
            5 to "91.108.56.130",
        )

        private fun closeQuietly(c: Closeable?) {
            try {
                c?.close()
            } catch (_: Throwable) {
            }
        }
    }
}
