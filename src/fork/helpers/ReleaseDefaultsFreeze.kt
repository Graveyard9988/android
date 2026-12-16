package desu.inugram.helpers

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.ContextCompat
import desu.inugram.InuConfig
import desu.inugram.helpers.archive.ArchiveMediaHelper
import java.io.File

object ReleaseDefaultsFreeze {
    private const val TAG = "ReleaseDefaultsFreeze"

    private val FORK_PREFS_FILES = arrayOf(
        "inugram_passcode.xml",
        "inugram_hidden.xml",
        "inugram_wallet.xml",
        "inupremium_local.xml",
        "inu_device_pin.xml",
        "inu_local_names.xml",
        "inu_local_edits.xml",
        "inu_local_reactions.xml",
        "inugram_folder_tags.xml",
        "inu_auto_saved_stories.xml",
        "inugram_notifications.xml",
        "inugram_packless_stickers.xml",
    )

    internal val defaults: Map<String, Any> by lazy {
        mapOf(
            InuConfig.ATTACH_CAMERA_SQUARE.key to true,
            InuConfig.DISABLE_BG_PARALLAX.key to true,
            InuConfig.DISABLE_CHAT_BUBBLES.key to true,
            InuConfig.DISABLE_INTRO_STICKER.key to true,
            InuConfig.DISABLE_MOTION_PHOTOS.key to true,
            InuConfig.DISABLE_PROFILE_SCROLL_SNAP.key to true,
            InuConfig.DISABLE_PULL_TO_NEXT.key to true,
            InuConfig.DISABLE_QUICK_SHARE.key to true,
            InuConfig.DISABLE_ROUNDING.key to false,
            InuConfig.DISABLE_SWIPE_TO_UNARCHIVE.key to true,
            InuConfig.DISABLE_VOLUME_PLAY_VIDEO.key to true,
            InuConfig.DONT_AUTOPLAY_WIDGETS.key to true,
            InuConfig.FASTER_DOWNLOADS.key to true,
            InuConfig.FASTER_UPLOADS.key to true,
            InuConfig.HIDE_CALL_ACTION_BUTTON.key to true,
            InuConfig.HIDE_KEYBOARD_ON_SCROLL.key to true,
            InuConfig.HIDE_MY_PHONE_NUMBER.key to true,
            InuConfig.HIDE_TRENDING_STICKERS.key to true,
            InuConfig.PROFILE_PREFER_MEDIA_TAB.key to true,
            InuConfig.REDUCE_MENU_MOTION.key to true,
            InuConfig.REDUCE_PROFILE_MOTION.key to true,
            InuConfig.SHOW_SECONDS.key to false,
            InuConfig.NOTIFICATION_ICON.key to InuConfig.NotificationIconItem.TELEGRAM,
        )
    }

    fun applyIfNeeded(context: Context, prefs: SharedPreferences) {
        try {
            val markerKey = InuConfig.RELEASE1_DEFAULTS_FROZEN.key
            val snapshot = prefs.all
            if (snapshot[markerKey] == true) return
            val existing = snapshot.keys.any { it != markerKey } || hasAuxiliaryForkPrefs(context)
            val editor = prefs.edit()
            if (existing) {
                for ((key, value) in defaults) {
                    if (key in snapshot) continue
                    when (value) {
                        is Boolean -> editor.putBoolean(key, value)
                        is Int -> editor.putInt(key, value)
                    }
                }
            }
            // entiny: fresh install still writes the marker so launch 2 ignores center_title_dialogs written on launch 1
            if (!existing && InuConfig.ARCHIVE_MEDIA_QUOTA_GB.key !in snapshot && !ArchiveMediaHelper.hasSavedArchive(context)) {
                editor.putInt(InuConfig.ARCHIVE_MEDIA_QUOTA_GB.key, 5)
            }
            editor.putBoolean(markerKey, true)
            if (!editor.commit()) {
                Log.w(TAG, "commit failed, retrying on next start")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "failed to freeze release.1 defaults", t)
        }
    }

    private fun hasAuxiliaryForkPrefs(context: Context): Boolean {
        val dir = File(ContextCompat.getDataDir(context) ?: return false, "shared_prefs")
        return FORK_PREFS_FILES.any { File(dir, it).exists() }
    }
}
