package desu.inugram.callrec

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

internal class PcmQueue {
    private class Block {
        val bytes = ByteArray(4096)
        val buffer = ByteBuffer.wrap(bytes)
        var length = 0
        var rate = 0
        var channels = 0
    }

    private val blocks = Array(32) { Block() }
    private val writing = AtomicBoolean()
    @Volatile private var read = 0
    @Volatile private var write = 0

    fun offer(source: ByteBuffer, offset: Int, bytes: Int, rate: Int, channels: Int) {
        if (!writing.compareAndSet(false, true)) return
        val old = source.position()
        try {
            require(rate > 0 && channels in 1..32 && offset >= 0 && bytes in 0..source.limit() - offset)
            val frame = channels * 2
            source.position(offset)
            var remaining = bytes
            while (remaining >= frame) {
                val next = (write + 1) % blocks.size
                if (next == read) return
                val block = blocks[write]
                val count = minOf(remaining, block.bytes.size) / frame * frame
                source.get(block.bytes, 0, count)
                block.length = count
                block.rate = rate
                block.channels = channels
                write = next
                remaining -= count
            }
        } finally {
            source.position(old)
            writing.set(false)
        }
    }

    fun drain(converter: ToMono48k, output: PcmRing, discard: Boolean) {
        val end = write
        while (read != end) {
            val block = blocks[read]
            if (!discard) converter.feed(block.buffer, block.length, block.channels, block.rate, output)
            read = (read + 1) % blocks.size
        }
    }
}
