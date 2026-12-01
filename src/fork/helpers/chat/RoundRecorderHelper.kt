package desu.inugram.helpers.chat

import android.media.MediaCodecList
import android.media.MediaFormat
import org.telegram.utils.recorder.round.RoundVideoSession
import org.telegram.utils.settings.SharedSettings
import android.util.Range
import android.util.Rational
import android.view.Gravity
import desu.inugram.helpers.vibration.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import desu.inugram.InuConfig
import desu.inugram.core.camera.ExposureEv
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Stories.recorder.FlashViews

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

    @JvmStatic
    fun outputResolution(default: RoundVideoSession.OutputResolution): RoundVideoSession.OutputResolution {
        // entiny: 512p — максимум, который сервер Telegram принимает как кружок (720p и выше конвертирует в обычное видео)
        if ((default == RoundVideoSession.OutputResolution.P720 || default == RoundVideoSession.OutputResolution.P512)
            && !avcEncoderSupports(default.size, 30)
        ) {
            return RoundVideoSession.OutputResolution.P480
        }
        return default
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

    private fun avcEncoderSupports(size: Int, fps: Int): Boolean = runCatching {
        val info = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { codec ->
            codec.isEncoder && codec.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
        } ?: return@runCatching false
        info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
            .areSizeAndRateSupported(size, size, fps.toDouble())
    }.getOrDefault(false)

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

    private fun updateAeButtonIcon(button: FlashViews.ImageViewInvertable, locked: Boolean) {
        val resId = if (locked) R.drawable.inu_camera_ae_locked else R.drawable.inu_camera_ae_unlocked
        button.setImageResource(resId)
    }

    private val EXPOSURE_EV_CANDIDATES = floatArrayOf(-2f, -1f, 0f, 1f, 2f)

    @JvmStatic
    fun exposureLevelsFor(range: Range<Int>?, step: Rational?): List<Float> {
        if (range == null || step == null) return listOf(0f)
        return EXPOSURE_EV_CANDIDATES
            .filter { ev -> ExposureEv.isRepresentable(ev, step.numerator, step.denominator, range.lower, range.upper) }
            .ifEmpty { listOf(0f) }
    }

    @JvmStatic
    fun attachExposureButtons(parent: FrameLayout, onLevel: Utilities.Callback<Float>): ExposureLevelButtonsView? {
        if (!InuConfig.ROUND_RECORDER_EXPOSURE_LEVELS.value) return null
        return addExposureButtons(parent, onLevel, 150f)
    }

    fun addExposureButtons(parent: FrameLayout, onLevel: Utilities.Callback<Float>, bottomMargin: Float): ExposureLevelButtonsView {
        val view = ExposureLevelButtonsView(parent.context)
        view.alpha = 0f
        view.visibility = View.GONE
        view.setDelegate(onLevel)
        parent.addView(
            view,
            LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, 30f,
                Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM,
                24f, 0f, 24f, bottomMargin,
            ),
        )
        return view
    }

    @JvmStatic
    fun setExposureButtonsVisible(buttons: ExposureLevelButtonsView?, visible: Boolean) {
        if (buttons == null) return
        buttons.animate().cancel()
        if (visible) {
            buttons.visibility = View.VISIBLE
            buttons.animate().alpha(1f).setDuration(180).start()
        } else {
            buttons.animate().alpha(0f).setDuration(180)
                .withEndAction { buttons.visibility = View.GONE }
                .start()
        }
    }

    fun interface RoundSessionProvider {
        fun get(): RoundVideoSession?
    }

    @JvmStatic
    fun isAeLocked(session: RoundVideoSession?): Boolean =
        session?.isAeLocked() ?: InuConfig.ROUND_RECORDER_LOCK_EXPOSURE.value

    @JvmStatic
    fun attachRoundAeLockButton(
        parent: LinearLayout,
        provider: RoundSessionProvider,
    ): FlashViews.ImageViewInvertable? {
        if (!InuConfig.ROUND_RECORDER_EXPOSURE_BUTTON.value) return null
        val button = FlashViews.ImageViewInvertable(parent.context)
        button.scaleType = ImageView.ScaleType.CENTER
        button.contentDescription = LocaleController.getString(R.string.InuRoundRecorderLockExposure)
        updateAeButtonIcon(button, isAeLocked(provider.get()))
        button.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val session = provider.get() ?: return@setOnClickListener
            session.setAeLocked(!session.isAeLocked())
            updateAeButtonIcon(button, session.isAeLocked())
        }
        parent.addView(button, LayoutHelper.createLinear(44, 44))
        return button
    }

    @JvmStatic
    fun syncAeButton(button: FlashViews.ImageViewInvertable?, session: RoundVideoSession?) {
        if (button == null) return
        updateAeButtonIcon(button, isAeLocked(session))
    }
}
