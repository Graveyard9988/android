package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.chat.RoundRecorderHelper
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.MessagesController
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Stories.recorder.DualCameraView
import org.telegram.utils.recorder.round.RoundVideoSession
import org.telegram.utils.settings.SharedSettings

class CameraSoundSettingsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuCameraSound)

    override fun onResume() {
        super.onResume()
        listView?.adapter?.update(true)
    }

    private fun storyDualEnabled() = MessagesController.getGlobalMainSettings()
        .getBoolean("dualcam", DualCameraView.dualAvailableDefault(context, false))

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        if (DualCameraView.dualAvailableStatic(context)) {
            items.add(mkTwoLineCheckItem(
                TOGGLE_STORY_DUAL, R.string.InuStoryDual, R.string.InuStoryDualInfo, storyDualEnabled()
            ))
            items.add(UItem.asShadow(null))
        }
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuRoundVideos)))
        items.add(
            UItem.asButton(
                BUTTON_ROUND_DEFAULT_CAMERA,
                R.drawable.entiny_camera,
                LocaleController.getString(R.string.InuRoundDefaultCamera),
                when (InuConfig.ROUND_DEFAULT_CAMERA.value) {
                    2 -> LocaleController.getString(R.string.InuRoundCameraRear)
                    3 -> LocaleController.getString(R.string.InuRoundCameraAsk)
                    else -> LocaleController.getString(R.string.InuRoundCameraFront)
                }
            )
        )
        if (DualCameraView.roundDualAvailableStatic(this.context)) {
            items.add(
                mkTwoLineCheckItem(
                    TOGGLE_ROUND_RECORDER_DUAL_CAMERA,
                    R.string.InuRoundRecorderDualCamera,
                    R.string.InuRoundRecorderDualCameraInfo,
                    InuConfig.ROUND_RECORDER_DUAL_CAMERA.value
                )
            )
        }
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_ROUND_RECORDER_MIRROR_FRONT,
                R.string.InuRoundRecorderMirrorFront,
                R.string.InuRoundRecorderMirrorFrontInfo,
                InuConfig.ROUND_RECORDER_MIRROR_FRONT.value
            )
        )
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_ROUND_RECORDER_ZOOM_SLIDER,
                R.string.InuRoundRecorderZoomSlider,
                R.string.InuRoundRecorderZoomSliderInfo,
                InuConfig.ROUND_RECORDER_ZOOM_SLIDER.value
            )
        )
        items.add(UItem.asCheck(TOGGLE_ROUND_PORTRAIT_BLUR, LocaleController.getString(R.string.InuRoundPortraitBlur)).setChecked(InuConfig.ROUND_PORTRAIT_BLUR.value))
        items.add(UItem.asCheck(TOGGLE_ROUND_STUDIO_LIGHT, LocaleController.getString(R.string.InuRoundStudioLight)).setChecked(InuConfig.ROUND_STUDIO_LIGHT.value))
        items.add(
            UItem.asCheck(TOGGLE_ROUND_COMPOSITION, LocaleController.getString(R.string.RoundVideoCompositionEnabled))
                .setChecked(SharedSettings.roundVideoComposition.get())
        )
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.AccDescrVideoQuality)))
        items.add(
            UItem.asButton(
                BUTTON_ROUND_VIDEO_RESOLUTION,
                LocaleController.getString(R.string.RoundVideoOutputResolution),
                RoundRecorderHelper.roundSafeResolution(SharedSettings.roundVideoOutputResolution.get()).size.toString() + "p",
            )
        )
        items.add(UItem.asButton(BUTTON_ROUND_CAMERA_RESOLUTION, LocaleController.getString(R.string.RoundVideoCameraResolution), roundCameraResolutionLabel(SharedSettings.roundVideoCameraResolution.get())))
        items.add(
            UItem.asButton(
                BUTTON_ROUND_FRAME_RATE,
                LocaleController.getString(R.string.RoundVideoFrameRate),
                SharedSettings.roundVideoFrameRate.get().value.toString() + " FPS",
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_ROUND_BITRATE,
                LocaleController.getString(R.string.RoundVideoBitrate),
                formatRoundBitrate(SharedSettings.roundVideoVideoBitrate.get()),
            )
        )
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.Sound)))
        items.add(UItem.asButton(BUTTON_ROUND_AUDIO_BITRATE, LocaleController.getString(R.string.InuRoundAudioBitrate), roundAudioBitrateLabel()))
        items.add(UItem.asButton(BUTTON_ROUND_AUDIO_SOURCE, LocaleController.getString(R.string.InuRoundAudioSource), roundAudioSourceLabels()[InuConfig.ROUND_AUDIO_SOURCE.value.coerceIn(0, 4)]))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuAttachCamera)))
        items.add(UItem.asCheck(TOGGLE_SHUTTER, LocaleController.getString(R.string.InuMuteCameraShutter)).setChecked(InuConfig.MUTE_CAMERA_SHUTTER.value))
        items.add(
            UItem.asButton(
                BUTTON_ATTACH_CAMERA_MODE,
                LocaleController.getString(R.string.InuAttachCameraMode),
                attachCameraModeLabel(InuConfig.ATTACH_CAMERA_MODE.value),
            )
        )
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_ATTACH_CAMERA_SQUARE,
                R.string.InuAttachCameraSquare,
                R.string.InuAttachCameraSquareInfo,
                InuConfig.ATTACH_CAMERA_SQUARE.value,
            )
        )
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_ATTACH_CAMERA_MIRROR_FRONT,
                R.string.InuAttachCameraMirrorFront,
                R.string.InuAttachCameraMirrorFrontInfo,
                InuConfig.ATTACH_CAMERA_MIRROR_FRONT.value,
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_ATTACH_CAMERA_RESOLUTION,
                LocaleController.getString(R.string.InuAttachCameraResolution),
                attachResolutionLabel(),
            )
        )
        if (InuConfig.ATTACH_CAMERA_MODE.value != InuConfig.AttachCameraModeItem.FAB) {
            items.add(
                mkTwoLineCheckItem(
                    TOGGLE_CHAT_VOICE_IN_ATTACH,
                    R.string.InuChatVoiceInAttach,
                    R.string.InuChatVoiceInAttachInfo,
                    InuConfig.CHAT_VOICE_IN_ATTACH.value,
                    experimental = true,
                )
            )
        }
        items.add(
            UItem.asButton(
                BUTTON_ATTACH_HIDE_MENU,
                LocaleController.getString(R.string.InuAttachHideMenu),
                LocaleController.getString(R.string.InuAttachHideMenuInfo),
            )
        )
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            BUTTON_ATTACH_CAMERA_MODE -> RadioItemOptions.show(
                this, view,
                listOf(
                    LocaleController.getString(R.string.InuAttachCameraModeInstant),
                    LocaleController.getString(R.string.InuAttachCameraModeStatic),
                    LocaleController.getString(R.string.InuAttachCameraModeFab),
                    LocaleController.getString(R.string.InuAttachCameraModeTab),
                ),
                InuConfig.ATTACH_CAMERA_MODE.value,
            ) { which ->
                InuConfig.ATTACH_CAMERA_MODE.value = which
                listView.adapter.update(true)
            }

            TOGGLE_CHAT_VOICE_IN_ATTACH -> view.updateSettingsCheck(InuConfig.CHAT_VOICE_IN_ATTACH.toggle())
            TOGGLE_ATTACH_CAMERA_SQUARE -> view.updateSettingsCheck(InuConfig.ATTACH_CAMERA_SQUARE.toggle())
            TOGGLE_ATTACH_CAMERA_MIRROR_FRONT -> view.updateSettingsCheck(InuConfig.ATTACH_CAMERA_MIRROR_FRONT.toggle())
            BUTTON_ATTACH_HIDE_MENU -> presentFragment(MenuItemVisibilityActivity(InuConfig.ATTACH_HIDDEN.key))
            BUTTON_ATTACH_CAMERA_RESOLUTION -> RadioItemOptions.show(
                this, view,
                listOf(LocaleController.getString(R.string.InuRoundBitrateDefault), "720p", "1080p"),
                InuConfig.ATTACH_CAMERA_RESOLUTION.value.coerceIn(0, 2),
            ) { which ->
                InuConfig.ATTACH_CAMERA_RESOLUTION.value = which
                listView.adapter.update(true)
            }
            BUTTON_ROUND_DEFAULT_CAMERA -> RadioItemOptions.show(
                this, view,
                listOf(
                    LocaleController.getString(R.string.InuRoundCameraFront),
                    LocaleController.getString(R.string.InuRoundCameraRear),
                    LocaleController.getString(R.string.InuRoundCameraAsk),
                ),
                (InuConfig.ROUND_DEFAULT_CAMERA.value - 1).coerceIn(0, 2),
            ) { which ->
                InuConfig.ROUND_DEFAULT_CAMERA.value = which + 1
            }

            TOGGLE_ROUND_COMPOSITION -> (view as? TextCheckCell)?.isChecked = SharedSettings.roundVideoComposition.toggle()
            BUTTON_ROUND_VIDEO_RESOLUTION -> {
                // entiny: Sort the popup choices without changing persisted enum ordinals.
                val resolutions = RoundVideoSession.OutputResolution.values()
                    .filter { it != RoundVideoSession.OutputResolution.P720 }
                    .sortedByDescending { it.size }
                RadioItemOptions.show(
                    this, view,
                    resolutions.map { it.size.toString() + "p" },
                    resolutions.indexOf(RoundRecorderHelper.roundSafeResolution(SharedSettings.roundVideoOutputResolution.get())),
                ) { which ->
                    SharedSettings.roundVideoOutputResolution.set(resolutions[which])
                    listView.adapter.update(true)
                }
            }
            BUTTON_ROUND_CAMERA_RESOLUTION -> RadioItemOptions.show(
                this, view,
                RoundVideoSession.CameraResolution.values().map { roundCameraResolutionLabel(it) },
                SharedSettings.roundVideoCameraResolution.get().ordinal,
            ) { which ->
                SharedSettings.roundVideoCameraResolution.set(RoundVideoSession.CameraResolution.values()[which])
                listView.adapter.update(true)
            }
            BUTTON_ROUND_FRAME_RATE -> RadioItemOptions.show(
                this, view, listOf("30 FPS", "60 FPS"),
                if (SharedSettings.roundVideoFrameRate.get() == RoundVideoSession.FrameRate.FPS_30) 0 else 1,
            ) { which ->
                SharedSettings.roundVideoFrameRate.set(if (which == 0) RoundVideoSession.FrameRate.FPS_30 else RoundVideoSession.FrameRate.FPS_60)
                listView.adapter.update(true)
            }
            BUTTON_ROUND_BITRATE -> RadioItemOptions.show(
                this, view, roundBitrates().map { formatRoundBitrate(it) },
                roundBitrates().indexOf(SharedSettings.roundVideoVideoBitrate.get()).coerceAtLeast(0),
            ) { which ->
                SharedSettings.roundVideoVideoBitrate.set(roundBitrates()[which])
                listView.adapter.update(true)
            }
            BUTTON_ROUND_AUDIO_BITRATE -> RadioItemOptions.show(
                this, view, roundAudioBitrates.map { if (it == 0) LocaleController.getString(R.string.InuRoundBitrateDefault) else "$it kbps" },
                roundAudioBitrates.indexOf(InuConfig.ROUND_AUDIO_BITRATE.value).coerceAtLeast(0),
            ) { which ->
                InuConfig.ROUND_AUDIO_BITRATE.value = roundAudioBitrates[which]
                listView.adapter.update(true)
            }
            BUTTON_ROUND_AUDIO_SOURCE -> RadioItemOptions.show(
                this, view, roundAudioSourceLabels(), InuConfig.ROUND_AUDIO_SOURCE.value.coerceIn(0, 4),
            ) { which ->
                InuConfig.ROUND_AUDIO_SOURCE.value = which
                listView.adapter.update(true)
            }
            TOGGLE_STORY_DUAL -> {
                if (DualCameraView.dualAvailableStatic(context)) {
                    val enabled = !storyDualEnabled()
                    MessagesController.getGlobalMainSettings().edit().putBoolean("dualcam", enabled).apply()
                    view.updateSettingsCheck(enabled)
                }
            }
            TOGGLE_SHUTTER -> (view as? TextCheckCell)?.isChecked = InuConfig.MUTE_CAMERA_SHUTTER.toggle()
            TOGGLE_ROUND_RECORDER_MIRROR_FRONT ->
                view.updateSettingsCheck(InuConfig.ROUND_RECORDER_MIRROR_FRONT.toggle())
            TOGGLE_ROUND_RECORDER_DUAL_CAMERA -> view.updateSettingsCheck(InuConfig.ROUND_RECORDER_DUAL_CAMERA.toggle())
            TOGGLE_ROUND_RECORDER_ZOOM_SLIDER -> view.updateSettingsCheck(InuConfig.ROUND_RECORDER_ZOOM_SLIDER.toggle())
            TOGGLE_ROUND_STUDIO_LIGHT -> view.updateSettingsCheck(InuConfig.ROUND_STUDIO_LIGHT.toggle())
            TOGGLE_ROUND_PORTRAIT_BLUR -> view.updateSettingsCheck(InuConfig.ROUND_PORTRAIT_BLUR.toggle())
        }
    }

    private fun attachResolutionLabel(): String = when (InuConfig.ATTACH_CAMERA_RESOLUTION.value) {
        1 -> "720p"
        2 -> "1080p"
        else -> LocaleController.getString(R.string.InuRoundBitrateDefault)
    }

    companion object {
        private val BUTTON_ATTACH_CAMERA_MODE = InuUtils.generateId()
        private val TOGGLE_CHAT_VOICE_IN_ATTACH = InuUtils.generateId()
        private val TOGGLE_ATTACH_CAMERA_SQUARE = InuUtils.generateId()
        private val TOGGLE_ATTACH_CAMERA_MIRROR_FRONT = InuUtils.generateId()
        private val BUTTON_ATTACH_CAMERA_RESOLUTION = InuUtils.generateId()
        private val BUTTON_ATTACH_HIDE_MENU = InuUtils.generateId()
        private val BUTTON_ROUND_DEFAULT_CAMERA = InuUtils.generateId()
        private val TOGGLE_ROUND_COMPOSITION = InuUtils.generateId()
        private val BUTTON_ROUND_VIDEO_RESOLUTION = InuUtils.generateId()
        private val BUTTON_ROUND_CAMERA_RESOLUTION = InuUtils.generateId()
        private val BUTTON_ROUND_FRAME_RATE = InuUtils.generateId()
        private val BUTTON_ROUND_BITRATE = InuUtils.generateId()
        private val BUTTON_ROUND_AUDIO_BITRATE = InuUtils.generateId()
        private val BUTTON_ROUND_AUDIO_SOURCE = InuUtils.generateId()
        private val TOGGLE_SHUTTER = InuUtils.generateId()
        private val TOGGLE_ROUND_RECORDER_MIRROR_FRONT = InuUtils.generateId()
        private val TOGGLE_STORY_DUAL = InuUtils.generateId()
        private val TOGGLE_ROUND_RECORDER_DUAL_CAMERA = InuUtils.generateId()
        private val TOGGLE_ROUND_RECORDER_ZOOM_SLIDER = InuUtils.generateId()
        private val TOGGLE_ROUND_STUDIO_LIGHT = InuUtils.generateId()
        private val TOGGLE_ROUND_PORTRAIT_BLUR = InuUtils.generateId()

        private val roundAudioBitrates = listOf(0, 32, 64, 96, 128, 192)

        private fun roundBitrates(): List<Int> = listOf(desu.inugram.helpers.chat.RoundBitrateBudget.AUTO, 750_000, 1_000_000, 1_200_000, 2_000_000)

        private fun roundAudioBitrateLabel(): String =
            InuConfig.ROUND_AUDIO_BITRATE.value.let { if (it == 0) LocaleController.getString(R.string.InuRoundBitrateDefault) else "$it kbps" }

        private fun roundAudioSourceLabels(): List<String> = listOf(
            LocaleController.getString(R.string.InuRoundBitrateDefault),
            LocaleController.getString(R.string.InuRoundAudioSourceStandard),
            LocaleController.getString(R.string.InuRoundAudioSourceMic),
            LocaleController.getString(R.string.InuRoundAudioSourceCamcorder),
            LocaleController.getString(R.string.InuRoundAudioSourceUnprocessed),
        )

        private fun formatRoundBitrate(bitrate: Int): String = when {
            bitrate == desu.inugram.helpers.chat.RoundBitrateBudget.AUTO -> LocaleController.getString(R.string.InuRoundBitrateAuto)
            bitrate % 1_000_000 == 0 -> "${bitrate / 1_000_000} Mbps"
            bitrate > 1_000_000 -> String.format(java.util.Locale.US, "%.1f Mbps", bitrate / 1_000_000f)
            else -> "${bitrate / 1_000} kbps"
        }

        private fun roundCameraResolutionLabel(resolution: RoundVideoSession.CameraResolution): String = LocaleController.getString(
            when (resolution) {
                RoundVideoSession.CameraResolution.HIGH -> R.string.RoundVideoCameraResolutionHigh
                RoundVideoSession.CameraResolution.MEDIUM -> R.string.RoundVideoCameraResolutionMedium
                else -> R.string.RoundVideoCameraResolutionLow
            }
        )

        private fun attachCameraModeLabel(value: Int): String = when (value) {
            InuConfig.AttachCameraModeItem.INSTANT -> LocaleController.getString(R.string.InuAttachCameraModeInstant)
            InuConfig.AttachCameraModeItem.FAB -> LocaleController.getString(R.string.InuAttachCameraModeFab)
            InuConfig.AttachCameraModeItem.TAB -> LocaleController.getString(R.string.InuAttachCameraModeTab)
            else -> LocaleController.getString(R.string.InuAttachCameraModeStatic)
        }

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "camera-sound",
            titleRes = R.string.InuCameraSound,
            iconRes = R.drawable.entiny_camera,
            factory = ::CameraSoundSettingsActivity,
            aliases = listOf("camera", "round video", "voice", "round-new-recorder"),
            parentTitleRes = R.string.InuMediaAndCalls,
            entries = listOf(
                SearchRegistry.Entry("attach-hide-menu", R.string.InuAttachHideMenu, BUTTON_ATTACH_HIDE_MENU),
                SearchRegistry.Entry("attach-camera-mode", R.string.InuAttachCameraMode, BUTTON_ATTACH_CAMERA_MODE),
                SearchRegistry.Entry("chat-voice-in-attach", R.string.InuChatVoiceInAttach, TOGGLE_CHAT_VOICE_IN_ATTACH),
                SearchRegistry.Entry("attach-camera-square", R.string.InuAttachCameraSquare, TOGGLE_ATTACH_CAMERA_SQUARE),
                SearchRegistry.Entry("attach-camera-mirror-front", R.string.InuAttachCameraMirrorFront, TOGGLE_ATTACH_CAMERA_MIRROR_FRONT),
                SearchRegistry.Entry("attach-camera-resolution", R.string.InuAttachCameraResolution, BUTTON_ATTACH_CAMERA_RESOLUTION),
                SearchRegistry.Entry("round-default-camera", R.string.InuRoundDefaultCamera, BUTTON_ROUND_DEFAULT_CAMERA),
                SearchRegistry.Entry("round-output-resolution", R.string.RoundVideoOutputResolution, BUTTON_ROUND_VIDEO_RESOLUTION),
                SearchRegistry.Entry("round-camera-resolution", R.string.RoundVideoCameraResolution, BUTTON_ROUND_CAMERA_RESOLUTION),
                SearchRegistry.Entry("round-frame-rate", R.string.RoundVideoFrameRate, BUTTON_ROUND_FRAME_RATE),
                SearchRegistry.Entry("round-bitrate", R.string.RoundVideoBitrate, BUTTON_ROUND_BITRATE),
                SearchRegistry.Entry("round-audio-bitrate", R.string.InuRoundAudioBitrate, BUTTON_ROUND_AUDIO_BITRATE),
                SearchRegistry.Entry("round-audio-source", R.string.InuRoundAudioSource, BUTTON_ROUND_AUDIO_SOURCE),
                SearchRegistry.Entry("round-composition", R.string.RoundVideoCompositionEnabled, TOGGLE_ROUND_COMPOSITION),
                SearchRegistry.Entry("story-dual-camera", R.string.InuStoryDual, TOGGLE_STORY_DUAL,
                    visible = { DualCameraView.dualAvailableStatic(ApplicationLoader.applicationContext) }),
                SearchRegistry.Entry("mute-camera-shutter", R.string.InuMuteCameraShutter, TOGGLE_SHUTTER),
                SearchRegistry.Entry("round-recorder-mirror-front", R.string.InuRoundRecorderMirrorFront, TOGGLE_ROUND_RECORDER_MIRROR_FRONT),
                SearchRegistry.Entry("round-recorder-zoom-slider", R.string.InuRoundRecorderZoomSlider, TOGGLE_ROUND_RECORDER_ZOOM_SLIDER),
                SearchRegistry.Entry("round-studio-light", R.string.InuRoundStudioLight, TOGGLE_ROUND_STUDIO_LIGHT),
                SearchRegistry.Entry("round-portrait-blur", R.string.InuRoundPortraitBlur, TOGGLE_ROUND_PORTRAIT_BLUR),
                SearchRegistry.Entry("round-recorder-dual-camera", R.string.InuRoundRecorderDualCamera, TOGGLE_ROUND_RECORDER_DUAL_CAMERA),
            ),
        )
    }
}
