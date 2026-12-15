package desu.inugram.helpers.chat

import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import org.telegram.messenger.FileLog
import java.io.File
import java.util.Locale

// entiny: what a shared file says about where it came from: exif of pictures sent as files, container tags of video and audio, the container brand and the camera's file naming; telegram strips this from compressed photos, so only files carry it
object MediaInsights {
    enum class Os { IOS, ANDROID }

    class Guess(val os: Os, val reason: String)

    private val IOS_NAMES = listOf(
        Regex("^IMG_\\d{4}\\.(HEIC|heic|JPG|jpg|PNG|png|MOV|mov|MP4|mp4)$"),
        Regex("^IMG_E\\d{4}\\."),
        Regex("\\.(HEIC|heic|HEIF|heif|MOV|mov)$"),
        Regex("^RPReplay_Final\\d+"),
        Regex("^ScreenRecording_\\d{2}-\\d{2}-\\d{4}"),
        Regex("^New Recording( \\d+)?\\.m4a$"),
    )
    private val ANDROID_NAMES = listOf(
        Regex("^(IMG|VID)_\\d{8}_\\d{6}"),
        Regex("^PXL_\\d{8}_\\d+"),
        Regex("^Screenshot_\\d{8}[-_]\\d{6}"),
        Regex("^Screenshot_\\d{4}-\\d{2}-\\d{2}"),
        Regex("^(IMG|VID)-\\d{8}-WA\\d{4}"),
        Regex("^\\d{8}_\\d{6}\\.(jpg|mp4)$"),
        Regex("^Record(ing)?_\\d{8}"),
    )

    @JvmStatic
    fun fromName(name: String?): Guess? {
        if (name.isNullOrBlank()) return null
        if (ANDROID_NAMES.any { it.containsMatchIn(name) }) return Guess(Os.ANDROID, name)
        if (IOS_NAMES.any { it.containsMatchIn(name) }) return Guess(Os.IOS, name)
        return null
    }

    private fun fromMake(make: String?, model: String?): Guess? {
        val m = listOfNotNull(make, model).joinToString(" ").trim()
        if (m.isEmpty()) return null
        return if (m.contains("apple", true) || m.contains("iphone", true) || m.contains("ipad", true)) Guess(Os.IOS, m) else Guess(Os.ANDROID, m)
    }

    // entiny: iphones write quicktime containers ("qt  "); android cameras and telegram's own compression write iso mp4 brands
    private fun brand(file: File): String? = try {
        file.inputStream().use { input ->
            val head = ByteArray(12)
            if (input.read(head) < 12 || String(head, 4, 4, Charsets.US_ASCII) != "ftyp") null else String(head, 8, 4, Charsets.US_ASCII)
        }
    } catch (_: Throwable) {
        null
    }

    @JvmStatic
    fun rows(file: File, mime: String?): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val lower = file.name.lowercase(Locale.US)
        val isImage = mime?.startsWith("image/") == true || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".heic") || lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".dng")
        if (isImage) {
            try {
                val exif = ExifInterface(file.absolutePath)
                fun tag(label: String, key: String) = exif.getAttribute(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(label to it) }
                tag("Make", ExifInterface.TAG_MAKE)
                tag("Model", ExifInterface.TAG_MODEL)
                tag("Software", ExifInterface.TAG_SOFTWARE)
                tag("Lens", ExifInterface.TAG_LENS_MODEL)
                tag("Taken", ExifInterface.TAG_DATETIME_ORIGINAL)
                tag("Offset", ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
                tag("Exposure", ExifInterface.TAG_EXPOSURE_TIME)
                tag("F-number", ExifInterface.TAG_F_NUMBER)
                tag("ISO", ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                tag("Focal length", ExifInterface.TAG_FOCAL_LENGTH)
                tag("Artist", ExifInterface.TAG_ARTIST)
                tag("Copyright", ExifInterface.TAG_COPYRIGHT)
                tag("Description", ExifInterface.TAG_IMAGE_DESCRIPTION)
                exif.latLong?.let { out.add("GPS" to String.format(Locale.US, "%.6f, %.6f", it[0], it[1])) }
                exif.getAltitude(Double.NaN).takeIf { !it.isNaN() }?.let { out.add("Altitude" to String.format(Locale.US, "%.1f m", it)) }
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        } else {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                fun tag(label: String, key: Int) = retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(label to it) }
                tag("Created", MediaMetadataRetriever.METADATA_KEY_DATE)
                tag("Location", MediaMetadataRetriever.METADATA_KEY_LOCATION)
                tag("Title", MediaMetadataRetriever.METADATA_KEY_TITLE)
                tag("Artist", MediaMetadataRetriever.METADATA_KEY_ARTIST)
                tag("Album", MediaMetadataRetriever.METADATA_KEY_ALBUM)
                tag("Author", MediaMetadataRetriever.METADATA_KEY_AUTHOR)
                tag("Composer", MediaMetadataRetriever.METADATA_KEY_COMPOSER)
                tag("Writer", MediaMetadataRetriever.METADATA_KEY_WRITER)
                tag("Genre", MediaMetadataRetriever.METADATA_KEY_GENRE)
                tag("Year", MediaMetadataRetriever.METADATA_KEY_YEAR)
                tag("Frame rate", MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
            } catch (e: Throwable) {
                FileLog.e(e)
            } finally {
                runCatching { retriever.release() }
            }
            brand(file)?.let { out.add("Container" to it.trim()) }
        }
        return out
    }

    @JvmStatic
    fun guess(file: File?, name: String?, rows: List<Pair<String, String>>): Guess? {
        fromMake(rows.firstOrNull { it.first == "Make" }?.second, rows.firstOrNull { it.first == "Model" }?.second)?.let { return it }
        if (rows.firstOrNull { it.first == "Container" }?.second == "qt") return Guess(Os.IOS, "QuickTime")
        return fromName(name) ?: fromName(file?.name)
    }
}
