package desu.inugram.callrec

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.SystemClock
import org.telegram.messenger.FileLog
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections

class CallAudioRecorder(
    private val partial: File,
    private val finalFileFor: (extension: String) -> File,
    private val isMicMuted: () -> Boolean,
    private val opus: Boolean = false,
) : org.webrtc.audio.CallPcmTap() {
    interface AacSink {
        fun onAacFormat(format: MediaFormat)
        fun onAacFrame(data: ByteBuffer, info: MediaCodec.BufferInfo)
    }

    @Volatile var aacSink: AacSink? = null

    @Volatile var timelineStartNs = -1L
        private set

    sealed class Result {
        class Saved(val file: File, val durationMs: Long) : Result()
        object Nothing : Result()
        class Failed(val reason: String) : Result()
    }

    private val mic = PcmRing(RING_FRAMES)
    private val playout = PcmRing(RING_FRAMES)
    private val micConverter = ToMono48k()
    private val playoutConverter = ToMono48k()

    @Volatile private var running = false
    @Volatile private var stopRequested = false
    @Volatile private var failure: String? = null
    private var thread: Thread? = null

    @Volatile var producedFrames = 0L
        private set

    val durationMs: Long get() = producedFrames * 1000 / SAMPLE_RATE

    private val pauseLock = Any()
    private var pausedAtNs = 0L
    private var pausedTotalNs = 0L

    @Volatile var paused = false
        private set

    private var muxer: MediaMuxer? = null
    private var muxerTrack = -1
    private var muxerStarted = false

    fun pause() {
        synchronized(pauseLock) {
            if (!running || paused) return
            pausedAtNs = SystemClock.elapsedRealtimeNanos()
            paused = true
        }
    }

    fun resume() {
        synchronized(pauseLock) {
            if (!paused) return
            pausedTotalNs += SystemClock.elapsedRealtimeNanos() - pausedAtNs
            paused = false
        }
    }

    fun pausedNs(): Long = synchronized(pauseLock) {
        pausedTotalNs + if (paused) SystemClock.elapsedRealtimeNanos() - pausedAtNs else 0L
    }

    private fun clockNs(): Long = synchronized(pauseLock) {
        val raw = SystemClock.elapsedRealtimeNanos()
        raw - pausedTotalNs - if (paused) raw - pausedAtNs else 0L
    }

    private val localQueue = PcmQueue()
    private val remoteQueue = PcmQueue()

    override fun copy(mic: Boolean, pcm: ByteBuffer, offset: Int, bytes: Int, rate: Int, channels: Int) {
        if (!running || paused || mic && isMicMuted()) return
        (if (mic) localQueue else remoteQueue).offer(pcm, offset, bytes, rate, channels)
    }

    fun start() {
        check(thread == null) { "started twice" }
        val out = if (opus) null else BufferedOutputStream(FileOutputStream(partial), 64 * 1024)
        if (opus) muxer = MediaMuxer(partial.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        synchronized(writing) { writing.add(partial.absolutePath) }
        running = true
        attach()
        thread = Thread({
            val codec = try {
                createEncoder()
            } catch (e: Throwable) {
                FileLog.e(e)
                failure = e.javaClass.simpleName
                running = false
                detach()
                try {
                    out?.close()
                } catch (ignored: Exception) {
                }
                releaseMuxer()
                return@Thread
            }
            work(codec, out)
        }, "entiny-call-rec").also {
            it.priority = Thread.NORM_PRIORITY + 1
            it.start()
        }
    }

    private fun createEncoder(): MediaCodec {
        val mime = if (opus) MediaFormat.MIMETYPE_AUDIO_OPUS else MediaFormat.MIMETYPE_AUDIO_AAC
        val codec = MediaCodec.createEncoderByType(mime)
        val format = MediaFormat.createAudioFormat(mime, SAMPLE_RATE, 1)
        if (opus) {
            format.setInteger(MediaFormat.KEY_BIT_RATE, OPUS_BIT_RATE)
        } else {
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            format.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
        }
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_FRAMES * 2 * 4)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        return codec
    }

    private fun startMuxer(format: MediaFormat) {
        val m = muxer ?: return
        muxerTrack = m.addTrack(format)
        m.start()
        muxerStarted = true
    }

    private fun releaseMuxer() {
        val m = muxer ?: return
        muxer = null
        try {
            if (muxerStarted) m.stop()
        } catch (e: Throwable) {
            FileLog.e(e)
            failure = failure ?: e.javaClass.simpleName
        }
        muxerStarted = false
        try {
            m.release()
        } catch (ignored: Exception) {
        }
    }

    fun stop(videoFile: File?, onDone: (Result) -> Unit) {
        if (stopRequested) return
        stopRequested = true
        detach()
        val worker = thread
        Thread({
            try {
                worker?.join(8_000)
            } catch (ignored: InterruptedException) {
            }
            val result = finish(videoFile)
            org.telegram.messenger.AndroidUtilities.runOnUIThread { onDone(result) }
        }, "entiny-call-rec-finish").start()
    }

    private fun finish(videoFile: File?): Result {
        synchronized(writing) { writing.remove(partial.absolutePath) }
        failure?.let {
            partial.delete()
            videoFile?.delete()
            return Result.Failed(it)
        }
        val duration = durationMs
        if (producedFrames < SAMPLE_RATE / 2 || partial.length() == 0L) {
            partial.delete()
            videoFile?.delete()
            return Result.Nothing
        }
        if (opus) {
            val target = finalFileFor(CallRecordingStorage.OPUS_EXTENSION)
            return if (partial.renameTo(target)) {
                CallRecordingStorage.rememberDuration(target, duration)
                Result.Saved(target, duration)
            } else {
                target.delete()
                partial.delete()
                Result.Failed("rename")
            }
        }
        if (videoFile != null && videoFile.length() > 0) {
            val target = finalFileFor("mp4")
            if (videoFile.renameTo(target)) {
                partial.delete()
                CallRecordingStorage.rememberDuration(target, duration)
                return Result.Saved(target, duration)
            }

            videoFile.delete()
        }
        val target = finalFileFor(CallRecordingStorage.EXTENSION)
        return try {
            if (AacRemux.toM4a(partial, target)) {
                partial.delete()
                CallRecordingStorage.rememberDuration(target, duration)
                Result.Saved(target, duration)
            } else {
                target.delete()
                Result.Failed("remux")
            }
        } catch (e: Exception) {
            FileLog.e(e)
            target.delete()
            Result.Failed(e.javaClass.simpleName)
        }
    }

    private fun work(codec: MediaCodec, out: BufferedOutputStream?) {
        val info = MediaCodec.BufferInfo()
        val pcm = ByteBuffer.allocateDirect(CHUNK_FRAMES * 2).order(ByteOrder.LITTLE_ENDIAN)
        val mixed = ShortArray(CHUNK_FRAMES)
        var startedAt = -1L
        var ended = false
        try {
            codec.start()
            while (!ended) {
                if (!stopRequested) {
                    try {
                        Thread.sleep(TICK_MS)
                    } catch (ignored: InterruptedException) {
                    }
                }
                if (!attached() && !stopRequested) {
                    failure = "Audio tap detached"
                    break
                }
                localQueue.drain(micConverter, mic, paused)
                remoteQueue.drain(playoutConverter, playout, paused)
                if (paused && !stopRequested) {
                    mic.drop(mic.available())
                    playout.drop(playout.available())
                    continue
                }
                val now = clockNs()
                if (startedAt < 0) {
                    if (mic.available() == 0 && playout.available() == 0) {
                        if (stopRequested) break
                        continue
                    }
                    startedAt = now
                    timelineStartNs = now
                }
                val due = ((now - startedAt - PRIME_MS * 1_000_000L).coerceAtLeast(0) * SAMPLE_RATE / 1_000_000_000L)
                var need = (due - producedFrames).coerceAtMost(MAX_CATCH_UP_FRAMES.toLong()).toInt()
                if (stopRequested) {
                    need = maxOf(need, maxOf(mic.available(), playout.available()))
                    ended = true
                }
                val muted = isMicMuted()
                while (need > 0) {
                    val n = minOf(need, CHUNK_FRAMES)
                    mix(mixed, n, muted)
                    encode(codec, info, out, pcm, mixed, n, false)
                    producedFrames += n
                    need -= n
                }
                trim(mic)
                trim(playout)
                if (ended) {
                    encode(codec, info, out, pcm, mixed, 0, true)
                }
            }
        } catch (e: Throwable) {
            FileLog.e(e)
            failure = e.javaClass.simpleName
        } finally {
            running = false
            detach()
            try {
                out?.flush()
                out?.close()
            } catch (ignored: Exception) {
            }
            try {
                codec.stop()
            } catch (ignored: Exception) {
            }
            try {
                codec.release()
            } catch (ignored: Exception) {
            }
            releaseMuxer()
        }
    }

    private fun mix(outBuf: ShortArray, n: Int, muted: Boolean) {
        for (i in 0 until n) {
            val far = if (playout.available() > 0) playout.pop().toInt() else 0
            val nearRaw = if (mic.available() > 0) mic.pop().toInt() else 0
            val near = if (muted) 0 else nearRaw
            var v = far + near
            if (v > Short.MAX_VALUE) v = Short.MAX_VALUE.toInt()
            if (v < Short.MIN_VALUE) v = Short.MIN_VALUE.toInt()
            outBuf[i] = v.toShort()
        }
    }

    private fun trim(ring: PcmRing) {
        if (ring.available() > LEAD_HIGH_FRAMES) {
            ring.drop(ring.available() - LEAD_LOW_FRAMES)
        }
    }

    private fun encode(codec: MediaCodec, info: MediaCodec.BufferInfo, out: BufferedOutputStream?, pcm: ByteBuffer, samples: ShortArray, n: Int, end: Boolean) {
        var queued = false
        while (!queued) {
            val index = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (index >= 0) {
                val input = codec.getInputBuffer(index) ?: continue
                input.clear()
                if (end) {
                    codec.queueInputBuffer(index, 0, 0, presentationUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                } else {
                    pcm.clear()
                    for (i in 0 until n) pcm.putShort(samples[i])
                    pcm.flip()
                    input.put(pcm)
                    codec.queueInputBuffer(index, 0, n * 2, presentationUs(), 0)
                }
                queued = true
            } else {
                drain(codec, info, out, false)
            }
        }
        drain(codec, info, out, end)
    }

    private fun presentationUs(): Long = producedFrames * 1_000_000L / SAMPLE_RATE

    private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo, out: BufferedOutputStream?, untilEnd: Boolean) {
        val header = ByteArray(ADTS_HEADER)

        var waits = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (untilEnd) CODEC_TIMEOUT_US * 10 else 0)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (untilEnd && ++waits <= 30) continue else return
            }
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (opus) startMuxer(codec.outputFormat) else aacSink?.onAacFormat(codec.outputFormat)
                continue
            }
            if (index < 0) continue
            val buffer = codec.getOutputBuffer(index)
            if (buffer != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                if (opus) {
                    if (muxerStarted) muxer?.writeSampleData(muxerTrack, buffer, info)
                } else {
                    adtsHeader(header, info.size + ADTS_HEADER)
                    out?.write(header)
                    val bytes = ByteArray(info.size)
                    buffer.get(bytes)
                    out?.write(bytes)
                    aacSink?.let { sink ->
                        val copy = ByteBuffer.wrap(bytes)
                        val ci = MediaCodec.BufferInfo()
                        ci.set(0, bytes.size, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                        sink.onAacFrame(copy, ci)
                    }
                }
            }
            codec.releaseOutputBuffer(index, false)
            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
        }
    }

    private fun adtsHeader(h: ByteArray, frameLength: Int) {
        h[0] = 0xFF.toByte()
        h[1] = 0xF1.toByte()
        h[2] = (((AAC_LC - 1) shl 6) or (FREQ_INDEX_48K shl 2) or (CHANNELS shr 2)).toByte()
        h[3] = (((CHANNELS and 3) shl 6) or (frameLength shr 11)).toByte()
        h[4] = ((frameLength and 0x7FF) shr 3).toByte()
        h[5] = (((frameLength and 7) shl 5) or 0x1F).toByte()
        h[6] = 0xFC.toByte()
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        private const val BIT_RATE = 64_000
        private const val OPUS_BIT_RATE = 32_000
        private const val CHANNELS = 1
        private const val AAC_LC = 2
        private const val FREQ_INDEX_48K = 3
        private const val ADTS_HEADER = 7
        private const val TICK_MS = 10L
        private const val CHUNK_FRAMES = 1024
        private const val CODEC_TIMEOUT_US = 10_000L

        const val PRIME_MS = 120L
        private const val RING_FRAMES = SAMPLE_RATE * 2
        private const val LEAD_HIGH_FRAMES = SAMPLE_RATE * 400 / 1000
        private const val LEAD_LOW_FRAMES = SAMPLE_RATE * 150 / 1000

        private const val MAX_CATCH_UP_FRAMES = SAMPLE_RATE

        private val writing: MutableSet<String> = Collections.synchronizedSet(HashSet())

        fun isWriting(file: File): Boolean = synchronized(writing) { writing.contains(file.absolutePath) }

        fun opusAvailable(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
            return try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
                    codec.isEncoder && codec.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_AUDIO_OPUS, ignoreCase = true) }
                }
            } catch (e: Throwable) {
                false
            }
        }
    }
}

internal class PcmRing(private val capacity: Int) {
    private val data = ShortArray(capacity)
    @Volatile private var head = 0L
    @Volatile private var tail = 0L

    fun available(): Int = (head - tail).toInt()

    fun push(value: Short) {
        if (head - tail >= capacity) return
        data[(head % capacity).toInt()] = value
        head++
    }

    fun pop(): Short {
        val v = data[(tail % capacity).toInt()]
        tail++
        return v
    }

    fun drop(n: Int) {
        tail += n
    }
}

internal class ToMono48k {
    private var rate = 0
    private var last = 0f
    private var hasLast = false
    private var frac = 0.0

    fun feed(buffer: ByteBuffer, bytes: Int, channels: Int, sampleRate: Int, out: PcmRing) {
        if (bytes <= 0 || channels <= 0 || sampleRate <= 0) return
        if (sampleRate != rate) {
            rate = sampleRate
            frac = 0.0
            hasLast = false
        }
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        val frames = bytes / 2 / channels
        val step = sampleRate.toDouble() / CallAudioRecorder.SAMPLE_RATE
        for (f in 0 until frames) {
            var sum = 0
            val base = f * channels
            for (c in 0 until channels) sum += buffer.getShort((base + c) * 2).toInt()
            val next = (sum / channels).toFloat()
            if (!hasLast) {
                last = next
                hasLast = true
                out.push(next.toInt().toShort())
                frac = step
                continue
            }
            while (frac < 1.0) {
                val v = last + (next - last) * frac.toFloat()
                out.push(v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                frac += step
            }
            frac -= 1.0
            last = next
        }
    }
}
