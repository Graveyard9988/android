package desu.inugram.helpers.calls

import android.os.Environment
import desu.inugram.InuConfig
import org.telegram.messenger.FileLog
import org.telegram.messenger.voip.VoIPService
import org.webrtc.audio.PrivateCallTap
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

object PrivateCallAudio {
    private var active: Session? = null

    private fun eligible(service: VoIPService) =
        InuConfig.PRIVATE_CALL_AUDIO.value && service === VoIPService.getSharedInstance() &&
            service.privateCall != null && service.user != null && service.chat == null &&
            service.groupCall == null && service.conference == null

    @JvmStatic
    @Synchronized
    fun state(service: VoIPService, state: Int) {
        if (!eligible(service) || state != VoIPService.STATE_ESTABLISHED && state != VoIPService.STATE_RECONNECTING) {
            stop(service)
            return
        }
        if (state != VoIPService.STATE_ESTABLISHED || active?.service === service) return
        active?.close()
        val session = Session(service)
        active = session
        session.start()
    }

    @JvmStatic
    @Synchronized
    fun stop(service: VoIPService) {
        if (active?.service !== service) return
        active?.close()
        active = null
    }

    private class Session(val service: VoIPService) : PrivateCallTap() {
        private val mic = Frames()
        private val remote = Frames()

        fun start() {
            attach()
            Thread({
                try {
                    record()
                } catch (error: Exception) {
                    FileLog.e(error)
                } finally {
                    detach()
                    synchronized(PrivateCallAudio) {
                        if (active === this) active = null
                    }
                }
            }, "entiny-call-audio").start()
        }

        fun close() = detach()

        override fun copy(mic: Boolean, pcm: ByteBuffer, bytes: Int, channels: Int) {
            if (!eligible(service)) {
                detach()
                return
            }
            if (mic && service.isMicMute) return
            (if (mic) this.mic else remote).offer(pcm, bytes, channels)
        }

        private fun record() {
            val music = checkNotNull(service.getExternalFilesDir(Environment.DIRECTORY_MUSIC))
            val dir = File(music, "Calls")
            check(dir.isDirectory || dir.mkdirs())
            val file = File.createTempFile("call-${System.currentTimeMillis()}-", ".wav", dir)
            val block = ByteBuffer.allocate(320).order(ByteOrder.LITTLE_ENDIAN)
            var size = 0
            try {
                RandomAccessFile(file, "rw").use { out ->
                    out.seek(44)
                    try {
                        while (size <= Int.MAX_VALUE - 380) {
                            val live = attached() && eligible(service)
                            val left = mic.peek()
                            val right = remote.peek()
                            if (left == null && right == null) {
                                if (!live) break
                                Thread.sleep(5)
                                continue
                            }
                            val time = minOf(left?.time ?: Long.MAX_VALUE, right?.time ?: Long.MAX_VALUE)
                            if (live && (left == null || right == null) && System.nanoTime() - time < 20000000L) {
                                Thread.sleep(5)
                                continue
                            }
                            val local = left?.takeIf { it.time - time < 15000000L }
                            val peer = right?.takeIf { it.time - time < 15000000L }
                            block.clear()
                            for (i in 0 until 160) {
                                val sum = (local?.sample(i) ?: 0) + (peer?.sample(i) ?: 0)
                                block.putShort((sum / 2).toShort())
                            }
                            if (local != null) mic.pop()
                            if (peer != null) remote.pop()
                            out.write(block.array())
                            size += block.capacity()
                        }
                    } finally {
                        out.seek(0)
                        out.write(ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                            .put("RIFF".toByteArray()).putInt(size + 36).put("WAVEfmt ".toByteArray())
                            .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000)
                            .putShort(2).putShort(16).put("data".toByteArray()).putInt(size).array())
                    }
                }
            } finally {
                if (size == 0) file.delete()
            }
        }
    }

    private class Frame {
        val data = ByteArray(3840)
        private val pcm = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var channels = 0
        var samples = 0
        var time = 0L

        // WebRTC delivers 10 ms blocks. Average source samples into 160 mono samples.
        fun sample(i: Int): Int {
            val start = i * samples / 160
            val end = maxOf(start + 1, (i + 1) * samples / 160)
            var sum = 0
            for (j in start * channels until end * channels) sum += pcm.getShort(j * 2).toInt()
            return sum / ((end - start) * channels)
        }
    }

    private class Frames {
        private val frames = Array(32) { Frame() }
        private val writing = AtomicBoolean()
        @Volatile private var read = 0
        @Volatile private var write = 0

        fun offer(buffer: ByteBuffer, bytes: Int, channels: Int) {
            if (!writing.compareAndSet(false, true)) return
            try {
                val next = (write + 1) % frames.size
                if (next == read) return
                val frame = frames[write]
                require(channels in 1..2 && bytes in 2 * channels..frame.data.size && bytes % (2 * channels) == 0)
                val position = buffer.position()
                try {
                    buffer.position(0)
                    buffer.get(frame.data, 0, bytes)
                } finally {
                    buffer.position(position)
                }
                frame.time = System.nanoTime()
                frame.channels = channels
                frame.samples = bytes / (channels * 2)
                write = next
            } finally {
                writing.set(false)
            }
        }

        fun peek() = if (read == write) null else frames[read]
        fun pop() { read = (read + 1) % frames.size }
    }
}
