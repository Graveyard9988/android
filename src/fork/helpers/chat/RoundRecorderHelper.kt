package desu.inugram.helpers.chat

import android.media.MediaCodecList
import android.media.MediaFormat
import org.telegram.utils.recorder.round.RoundVideoSession
import org.telegram.utils.settings.SharedSettings
import desu.inugram.InuConfig

object RoundRecorderHelper {
    @JvmStatic
    fun shouldMirrorFront(isFrontface: Boolean): Boolean =
        isFrontface && InuConfig.ROUND_RECORDER_MIRROR_FRONT.value

    @JvmStatic
    fun mirroredVertexMatrix(m: FloatArray): FloatArray {
        val out = m.clone()
        out[0] = -out[0]
        out[4] = -out[4]
        out[8] = -out[8]
        out[12] = -out[12]
        return out
    }

    @JvmStatic
    fun videoBitrate(defaultBps: Int): Int = SharedSettings.roundVideoVideoBitrate.get().let { if (it == RoundBitrateBudget.AUTO) RoundBitrateBudget.START_BPS else it.takeIf { v -> v > 0 } ?: defaultBps }

    // entiny: the server turns a 720p round into a plain video
    fun roundSafeResolution(resolution: RoundVideoSession.OutputResolution): RoundVideoSession.OutputResolution =
        if (resolution == RoundVideoSession.OutputResolution.P720) RoundVideoSession.OutputResolution.P512 else resolution

    @JvmStatic
    fun outputResolution(default: RoundVideoSession.OutputResolution): RoundVideoSession.OutputResolution {
        val resolution = roundSafeResolution(default)
        if (resolution == RoundVideoSession.OutputResolution.P512 && !avcEncoderSupports(resolution.size, 30)) {
            return RoundVideoSession.OutputResolution.P480
        }
        return resolution
    }

    @JvmStatic
    fun frameRate(
        resolution: RoundVideoSession.OutputResolution,
        default: RoundVideoSession.FrameRate,
    ): RoundVideoSession.FrameRate {
        if ((resolution == RoundVideoSession.OutputResolution.P720 || resolution == RoundVideoSession.OutputResolution.P512)
            && default == RoundVideoSession.FrameRate.FPS_60
            && !avcEncoderSupports(resolution.size, 60)
        ) return RoundVideoSession.FrameRate.FPS_30
        return default
    }

    private val avcCapabilities by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { codec ->
                codec.isEncoder && codec.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
            }?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
        }.getOrNull()
    }

    private fun avcEncoderSupports(size: Int, fps: Int): Boolean =
        avcCapabilities?.areSizeAndRateSupported(size, size, fps.toDouble()) == true

    @JvmStatic
    fun audioBitrate(defaultBps: Int): Int =
        InuConfig.ROUND_AUDIO_BITRATE.value.takeIf { it > 0 }?.times(1000) ?: defaultBps

    @JvmStatic
    fun audioSource(defaultSource: Int): Int = when (InuConfig.ROUND_AUDIO_SOURCE.value) {
        1 -> android.media.MediaRecorder.AudioSource.DEFAULT
        2 -> android.media.MediaRecorder.AudioSource.MIC
        3 -> android.media.MediaRecorder.AudioSource.CAMCORDER
        4 -> if (android.os.Build.VERSION.SDK_INT >= 24) android.media.MediaRecorder.AudioSource.UNPROCESSED else android.media.MediaRecorder.AudioSource.MIC
        else -> defaultSource
    }

    fun interface RoundSessionProvider {
        fun get(): RoundVideoSession?
    }

}
