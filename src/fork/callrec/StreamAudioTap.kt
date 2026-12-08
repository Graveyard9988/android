package desu.inugram.callrec

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

// entiny: a live stream plays in ExoPlayer, not in the webrtc audio device, so its audio is tapped at the sink
@UnstableApi
class StreamAudioTap(sink: AudioSink) : ForwardingAudioSink(sink) {
    private var sampleRate = 0
    private var channels = 0
    private var pcm16 = false

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        super.configure(audioSinkConfig)
        val format = audioSinkConfig.format
        sampleRate = format.sampleRate
        channels = format.channelCount
        pcm16 = format.pcmEncoding == C.ENCODING_PCM_16BIT
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val start = buffer.position()
        val consumed = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val end = buffer.position()
        if (pcm16 && end > start && sampleRate > 0 && channels > 0) {
            val copy = buffer.duplicate()
            copy.limit(end)
            copy.position(start)
            CallAudioTap.onPlayout(copy.slice(), end - start, sampleRate, channels)
        }
        return consumed
    }
}
