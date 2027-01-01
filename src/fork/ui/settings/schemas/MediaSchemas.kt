package desu.inugram.ui.settings.schemas

import android.os.Build
import desu.inugram.InuConfig
import desu.inugram.ui.settings.*
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R

internal object MediaSchemas {
    val MEDIA = schema("media-calls", R.string.InuMediaAndCalls, R.drawable.entiny_media_hub) {
        section {
            toggle(InuConfig.ULTRA_LITE, R.string.InuUltraLite, R.string.InuUltraLiteInfo,
                onChange = { _, _ -> desu.inugram.helpers.media.UltraLite.changed() })
            link(R.string.InuUltraEssential, R.drawable.inu_ultra_leaf, slug = "ultra-lite-essential") { UltraEssentialActivity() }
            toggle(InuConfig.ULTRA_LITE_BUTTON, R.string.InuUltraButton)
        }
        section {
            link(R.string.InuMediaPhotosVideo, R.drawable.entiny_photo_video, slug = "media-photos-video-open") { SchemaPageActivity(MEDIA_PHOTOS_VIDEO) }
            link(R.string.InuCameraSound, R.drawable.entiny_camera, slug = "camera-sound-open") { CameraSoundSettingsActivity() }
            link(R.string.InuMediaVoiceMusic, R.drawable.entiny_voice_to_text, slug = "media-voice-music-open") { SchemaPageActivity(MEDIA_VOICE_MUSIC) }
            link(R.string.InuCallsSection, R.drawable.entiny_phone, slug = "media-calls-open") { SchemaPageActivity(MEDIA_CALLS) }
        }
    }

    val MEDIA_PHOTOS_VIDEO = schema("media-photos-video", R.string.InuMediaPhotosVideo, R.drawable.entiny_photo_video, R.string.InuMediaAndCalls) {
        section(R.string.InuSettingsSectionSending) {
            toggle(InuConfig.RENAME_DOCUMENTS, R.string.InuRenameDocuments)
            toggle(InuConfig.BEST_STORY_POSTS, R.string.InuBestStoryPosts, R.string.InuBestStoryPostsInfo)
            toggle(InuConfig.ALWAYS_SEND_VIDEOS_HD, R.string.InuAlwaysSendVideosHd, R.string.InuAlwaysSendVideosHdInfo)
            toggle(InuConfig.SEND_VIDEO_2K, R.string.InuSendVideo2k, R.string.InuSendVideo2kInfo)
            toggle(InuConfig.SEND_MP4_DOCUMENT_AS_VIDEO, R.string.InuSendMp4DocumentAsVideo, R.string.InuSendMp4DocumentAsVideoInfo)
            toggle(InuConfig.SMART_LONG_CAPTIONS, R.string.InuLongCaptions, R.string.InuLongCaptionsInfo)
            toggle(InuConfig.ATTACH_SAVED_MESSAGES, R.string.InuAttachSavedMessages, R.string.InuAttachSavedMessagesInfo)
        }
        section(R.string.InuMediaVideoGif) {
            toggle(InuConfig.PLAY_VIDEO_FILES, R.string.InuPlayVideoFiles, R.string.InuPlayVideoFilesInfo)
            toggle(InuConfig.GIF_SEEKBAR, R.string.InuGifSeekbar, R.string.InuGifSeekbarInfo)
            toggle(InuConfig.ALTERNATIVE_GIF_BEHAVIOR, R.string.InuAlternativeGifBehavior, R.string.InuAlternativeGifBehaviorInfo)
            toggle(InuConfig.BEST_STORY_PLAYBACK, R.string.InuBestStoryPlayback, R.string.InuBestStoryPlaybackInfo)
            toggle(InuConfig.PLAY_ORIGINAL_VIDEO, R.string.InuPlayOriginalVideo, R.string.InuPlayOriginalVideoInfo)
            toggle(
                InuConfig.PLAY_ORIGINAL_VIDEO_INLINE,
                R.string.InuPlayOriginalVideoInline, R.string.InuPlayOriginalVideoInlineInfo,
                visible = { InuConfig.PLAY_ORIGINAL_VIDEO.value },
            )
            toggle(InuConfig.DISABLE_VOLUME_PLAY_VIDEO, R.string.InuDisableVolumePlayVideo, R.string.InuDisableVolumePlayVideoInfo)
        }
        section(R.string.InuCategoryAppearance) {
            toggle(InuConfig.VIEWER_FORCE_ROTATION, R.string.InuViewerForceRotation, R.string.InuViewerForceRotationInfo)
            toggle(
                InuConfig.TRANSFER_PROGRESS_TEXT, R.string.InuTransferProgressText, R.string.InuTransferProgressTextInfo,
                onChange = { _, _ -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface) },
            )
            toggle(
                InuConfig.HDR_IMAGES, R.string.InuHdrImages, R.string.InuHdrImagesInfo,
                visible = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            )
            toggle(InuConfig.DISABLE_MOTION_PHOTOS, R.string.InuDisableMotionPhotos, R.string.InuDisableMotionPhotosInfo)
            toggle(InuConfig.SHARED_MEDIA_RANGE, R.string.InuSharedMediaRange)
        }
        section(R.string.InuMediaSaving) {
            toggle(InuConfig.SAVE_SELECTED_FILES, R.string.InuSaveSelectedFiles, R.string.InuSaveSelectedFilesInfo)
            toggle(InuConfig.DISABLE_QUICK_SHARE, R.string.InuDisableQuickShare, R.string.InuDisableQuickShareInfo)
        }
    }

    val MEDIA_VOICE_MUSIC = schema("media-voice-music", R.string.InuMediaVoiceMusic, R.drawable.entiny_voice_to_text, R.string.InuMediaAndCalls) {
        section(R.string.InuVoiceMessages) {
            toggle(InuConfig.KEEP_SCREEN_ON_RECORDING, R.string.InuKeepScreenOnRecording, R.string.InuKeepScreenOnRecordingInfo)
            toggle(InuConfig.QUIET_VOICE_WHEN_LOCKED, R.string.InuQuietVoiceWhenLocked, R.string.InuQuietVoiceWhenLockedInfo)
            toggle(InuConfig.STREAM_VOICE_MESSAGES, R.string.InuStreamVoiceMessages)
            toggle(InuConfig.VOICE_ENHANCE, R.string.InuVoiceEnhance, R.string.InuVoiceEnhanceInfo)
            toggle(InuConfig.VOICE_SKIP_IN_SESSION, R.string.InuVoiceSkipInSession, R.string.InuVoiceSkipInSessionInfo)
            toggle(InuConfig.REMEMBER_SHORT_POSITION, R.string.InuRememberShortPosition, R.string.InuRememberShortPositionInfo)
        }
        section(R.string.InuMediaVoice) {
            toggle(InuConfig.DISABLE_NEXT_VOICE_AUTOPLAY, R.string.InuDisableNextVoiceAutoplay, R.string.InuDisableNextVoiceAutoplayInfo)
            toggle(InuConfig.DISABLE_NEXT_MUSIC_AUTOPLAY, R.string.InuDisableNextMusicAutoplay, R.string.InuDisableNextMusicAutoplayInfo)
            toggle(InuConfig.DISABLE_NEXT_AUDIO_PRELOAD, R.string.InuDisableNextAudioPreload, R.string.InuDisableNextAudioPreloadInfo)
            toggle(InuConfig.DISABLE_PROFILE_MUSIC_AUTOPLAY, R.string.InuDisableProfileMusicAutoplay, R.string.InuDisableProfileMusicAutoplayInfo)
        }
    }

    val MEDIA_CALLS = schema("media-calls-settings", R.string.InuCallsSection, R.drawable.entiny_phone, R.string.InuMediaAndCalls) {
        section(R.string.InuCallsSection) {
            toggle(InuConfig.HD_BLUETOOTH_CALL_AUDIO, R.string.InuHdBluetoothCallAudio, R.string.InuHdBluetoothCallAudioInfo)
            toggle(InuConfig.CALL_ROTATION, R.string.InuCallRotation, R.string.InuCallRotationInfo)
            toggle(InuConfig.DISABLE_CALL_PROXIMITY, R.string.InuDisableCallProximity, R.string.InuDisableCallProximityInfo)
            toggle(InuConfig.DISABLE_CALL_DEBUG_UPLOAD, R.string.InuDisableCallDebugUpload, R.string.InuDisableCallDebugUploadInfo)
            toggle(InuConfig.DISABLE_CALL_RATING, R.string.InuDisableCallRating, R.string.InuDisableCallRatingInfo)
            toggle(InuConfig.CALL_INSIGHTS, R.string.InuCallInfo, R.string.InuCallInfoSettingInfo)
        }
    }
}
