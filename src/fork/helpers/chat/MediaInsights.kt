package desu.inugram.helpers.chat

import android.media.MediaMetadataRetriever
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.exifinterface.media.ExifInterface
import org.telegram.messenger.FileLog
import java.io.File
import java.util.Locale

internal class MediaInsights(file: File, mime: String, audio: Boolean, video: Boolean) {
    companion object {
        fun supports(mime: String) = mime.startsWith("image/") || mime.startsWith("audio/") || mime.startsWith("video/")
    }

    val rows = ArrayList<Pair<String, String>>()
    var title: String? = null
        private set
    var artist: String? = null
        private set
    var audioBitrate = 0L
        private set
    var sampleRate = 0
        private set
    var bitDepth = 0
        private set
    var frameRate = 0f
        private set
    var captureRate = 0f
        private set

    private fun brand(file: File): String? = try {
        file.inputStream().use { input ->
            val head = ByteArray(12)
            if (input.read(head) < 12 || String(head, 4, 4, Charsets.US_ASCII) != "ftyp") null else String(head, 8, 4, Charsets.US_ASCII)
        }
    } catch (_: Throwable) {
        null
    }

    init {
        val type = if (audio || video || supports(mime)) mime else {
            val ext = file.extension.lowercase(Locale.US)
            when (ext) {
                "heic", "dng" -> "image/$ext"
                else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext).orEmpty()
            }
        }
        if (!audio && !video && type.startsWith("image/")) {
            try {
                val exif = ExifInterface(file.absolutePath)
                fun tag(label: String, key: String) = exif.getAttribute(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { rows.add(label to it) }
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
                exif.latLong?.let { rows.add("GPS" to String.format(Locale.US, "%.6f, %.6f", it[0], it[1])) }
                exif.getAltitude(Double.NaN).takeIf { !it.isNaN() }?.let { rows.add("Altitude" to String.format(Locale.US, "%.1f m", it)) }
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        } else if (audio || video || supports(type)) {
            try {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    readTags(retriever, audio, video)
                } finally {
                    retriever.release()
                }
            } catch (e: Exception) {
                FileLog.e(e)
            }
            brand(file)?.trim()?.takeIf { it.isNotEmpty() }?.let { rows.add("Container" to it) }
        }
    }

    private fun readTags(retriever: MediaMetadataRetriever, audio: Boolean, video: Boolean) {
        fun read(key: Int) = retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
        fun tag(label: String, key: Int) = read(key)?.let { rows.add(label to it) }

        if (audio) {
            title = read(MediaMetadataRetriever.METADATA_KEY_TITLE)
            artist = read(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: read(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            audioBitrate = read(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                sampleRate = read(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 0
                bitDepth = read(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull() ?: 0
            }
        } else {
            tag("Title", MediaMetadataRetriever.METADATA_KEY_TITLE)
            tag("Artist", MediaMetadataRetriever.METADATA_KEY_ARTIST)
        }
        if (video) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val frames = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull() ?: 0L
                val duration = read(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (frames > 0 && duration > 0) frameRate = (frames * 1000.0 / duration).toFloat()
            }
            captureRate = read(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
        } else {
            tag("Frame rate", MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
        }
        tag("Created", MediaMetadataRetriever.METADATA_KEY_DATE)
        tag("Location", MediaMetadataRetriever.METADATA_KEY_LOCATION)
        tag("Album", MediaMetadataRetriever.METADATA_KEY_ALBUM)
        tag("Author", MediaMetadataRetriever.METADATA_KEY_AUTHOR)
        tag("Composer", MediaMetadataRetriever.METADATA_KEY_COMPOSER)
        tag("Writer", MediaMetadataRetriever.METADATA_KEY_WRITER)
        tag("Genre", MediaMetadataRetriever.METADATA_KEY_GENRE)
        tag("Year", MediaMetadataRetriever.METADATA_KEY_YEAR)
    }
}
