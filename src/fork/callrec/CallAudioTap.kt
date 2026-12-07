package desu.inugram.callrec

import java.nio.ByteBuffer

// entiny: called on the realtime audio threads, so a sink only copies and never blocks
object CallAudioTap {
    interface Sink {
        fun onMic(buffer: ByteBuffer, bytes: Int, sampleRate: Int, channels: Int)
        fun onPlayout(buffer: ByteBuffer, bytes: Int, sampleRate: Int, channels: Int)
    }

    @Volatile
    private var sink: Sink? = null

    fun attach(sink: Sink) {
        this.sink = sink
    }

    fun detach(sink: Sink) {
        if (this.sink === sink) this.sink = null
    }

    @JvmStatic
    fun onMic(buffer: ByteBuffer, bytes: Int, sampleRate: Int, channels: Int) {
        val s = sink ?: return
        try {
            s.onMic(buffer, bytes, sampleRate, channels)
        } catch (ignored: Throwable) {
        }
    }

    @JvmStatic
    fun onPlayout(buffer: ByteBuffer, bytes: Int, sampleRate: Int, channels: Int) {
        val s = sink ?: return
        try {
            s.onPlayout(buffer, bytes, sampleRate, channels)
        } catch (ignored: Throwable) {
        }
    }
}
