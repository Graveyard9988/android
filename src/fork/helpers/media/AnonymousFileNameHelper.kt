package desu.inugram.helpers.media

import desu.inugram.InuConfig
import java.util.Locale

object AnonymousFileNameHelper {
    private val imageExtensions = setOf(
        "jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "gif",
        "bmp", "tif", "tiff", "dng", "raw", "arw", "cr2", "cr3", "nef", "orf", "rw2",
    )
    private val videoExtensions = setOf(
        "mp4", "m4v", "mov", "mkv", "webm", "avi", "3gp", "3g2",
        "flv", "wmv", "mts", "m2ts", "mpeg", "mpg",
    )

    @JvmStatic
    fun resolve(ext: String?, forceDocument: Boolean, keyboardSticker: Boolean): String? {
        if (!InuConfig.ANONYMOUS_FILE_NAMES.value || keyboardSticker || ext.isNullOrEmpty()) return null
        val lower = ext.lowercase(Locale.ROOT)
        // entiny: keep animated GIFs and WebP stickers on the stock path unless explicitly sent as files
        if (!forceDocument && (lower == "gif" || lower == "webp")) return null
        return when (lower) {
            in imageExtensions -> "photo.$lower"
            in videoExtensions -> "video.$lower"
            else -> null
        }
    }
}
