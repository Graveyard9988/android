package desu.inugram.helpers.media

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32

internal object MediaMetadataCleaner {
    private val videoBrands = setOf("isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "qt  ", "M4V ", "3gp4", "3gp5", "3gp6")
    private val containers = setOf("moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "meco", "moof", "traf")
    private val tags = setOf("udta", "meta", "uuid", "XMP_", "©xyz", "loci", "free", "skip")
    private val imageTags = setOf("XMP ", "tEXt", "zTXt", "iTXt", "tIME")
    private val imageData = setOf("IDAT", "VP8 ", "VP8L", "ANMF")
    private val extension = Regex("[a-z0-9]{1,8}")

    fun copy(source: File, cache: File, orientation: () -> Int): File {
        val header = ByteArray(12)
        val heif = source.extension.lowercase() in setOf("heic", "heif", "avif")
        if (source.length() < header.size) {
            require(!heif)
            return source
        }
        DataInputStream(source.inputStream()).use { it.readFully(header) }
        val ext = source.extension.lowercase()
        val kind = when {
            header[0] == (-1).toByte() && header[1] == 0xd8.toByte() -> "jpg"
            header.text(0, 8) == "\u0089PNG\r\n\u001a\n" -> "png"
            header.text(0) == "RIFF" && header.text(8) == "WEBP" -> "webp"
            heif || header.text(4) == "ftyp" && header.text(8) in setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "avif", "avis") -> "heif"
            header.text(4) == "ftyp" && (ext in setOf("mp4", "mov", "m4v", "3gp") ||
                ext !in setOf("m4a", "m4b", "heic", "heif", "avif") && header.text(8) in videoBrands) -> "mp4"
            ext == "mov" && header.text(4) in setOf("moov", "mdat", "wide", "free") -> "mp4"
            else -> return source
        }
        val out = File.createTempFile("inu_media_", ".${ext.takeIf(extension::matches) ?: kind}", cache)
        try {
            if (kind == "mp4" || kind == "heif") {
                source.inputStream().use { input -> out.outputStream().use { input.copyTo(it, 128 * 1024) } }
                RandomAccessFile(out, "rw").use { file ->
                    check(file.length() == source.length())
                    if (kind == "heif") HeifMetadata(file).clean()
                    else check(cleanBoxes(file, file.length(), 0, ByteArray(8192)))
                }
            } else {
                val rotation = orientation()
                DataInputStream(source.inputStream().buffered()).use { input ->
                    DataOutputStream(out.outputStream().buffered()).use { output ->
                        if (kind == "jpg") jpeg(input, output, rotation)
                        else chunks(input, output, kind == "webp", source.length(), rotation)
                    }
                }
                if (kind == "webp") RandomAccessFile(out, "rw").use {
                    it.seek(4)
                    it.writeInt(Integer.reverseBytes((it.length() - 8).toInt()))
                }
            }
            return out
        } catch (e: Exception) {
            out.delete()
            throw e
        }
    }

    private fun ByteArray.text(offset: Int, count: Int = 4) = String(this, offset, count, Charsets.ISO_8859_1)

    private fun tiff(rotation: Int) = byteArrayOf(
        77, 77, 0, 42, 0, 0, 0, 8, 0, 1, 1, 18, 0, 3, 0, 0, 0, 1, 0, rotation.toByte(), 0, 0, 0, 0, 0, 0,
    )

    private fun jpeg(input: DataInputStream, out: DataOutputStream, rotation: Int) {
        out.writeShort(input.readUnsignedShort())
        var pending = rotation in 2..8
        while (true) {
            check(input.readUnsignedByte() == 255)
            var marker = input.readUnsignedByte()
            while (marker == 255) marker = input.readUnsignedByte()
            if (pending && marker != 0xe0) {
                out.writeShort(0xffe1)
                out.writeShort(34)
                out.writeBytes("Exif\u0000\u0000")
                out.write(tiff(rotation))
                pending = false
            }
            if (marker == 0xda) {
                out.writeShort(0xffda)
                check(input.copyTo(out) > 0)
                return
            }
            val size = input.readUnsignedShort()
            check(size >= 2)
            val bytes = ByteArray(size - 2)
            input.readFully(bytes)
            val id = bytes.text(0, minOf(bytes.size, 12))
            val keep = when (marker) {
                0xe0 -> id.startsWith("JFIF")
                0xe2 -> id.startsWith("ICC_PROFILE")
                0xee -> id.startsWith("Adobe")
                in 0xe1..0xef, 0xfe -> false
                else -> true
            }
            if (keep) {
                out.writeShort(0xff00 or marker)
                out.writeShort(size)
                out.write(bytes)
            }
        }
    }

    private fun chunks(input: DataInputStream, out: DataOutputStream, webp: Boolean, size: Long, rotation: Int) {
        val buffer = ByteArray(32768)
        val start = if (webp) 12 else 8
        input.readFully(buffer, 0, start)
        out.write(buffer, 0, start)
        var remaining = size - start
        var image = false
        while (remaining > 0) {
            input.readFully(buffer, 0, 8)
            val type = buffer.text(if (webp) 0 else 4)
            val length = java.nio.ByteBuffer.wrap(buffer).getInt(if (webp) 4 else 0)
            val n = if (webp) Integer.reverseBytes(length) else length
            val count = n.toLong() + if (webp) n and 1 else 4
            remaining -= count + 8
            check(n >= 0 && remaining >= 0)
            val exif = if (webp) type == "EXIF" else type == "eXIf"
            val drop = exif || type in imageTags
            if (exif && rotation in 2..8) {
                val data = tiff(rotation)
                if (webp) out.writeBytes("EXIF")
                out.writeInt(if (webp) Integer.reverseBytes(data.size) else data.size)
                if (!webp) out.writeBytes("eXIf")
                out.write(data)
                if (!webp) {
                    val crc = CRC32()
                    crc.update("eXIf".toByteArray())
                    crc.update(data)
                    out.writeInt(crc.value.toInt())
                }
            }
            if (!drop) out.write(buffer, 0, 8)
            var left = count
            while (left > 0) {
                val part = minOf(left, buffer.size.toLong()).toInt()
                input.readFully(buffer, 0, part)
                if (webp && type == "VP8X" && left == count) {
                    buffer[0] = (buffer[0].toInt() and (if (rotation in 2..8) 0xfb else 0xf3)).toByte()
                }
                if (!drop) out.write(buffer, 0, part)
                left -= part
            }
            if (type in imageData) image = true
            if (!webp && type == "IEND") {
                check(image && n == 0)
                return
            }
        }
        check(webp && image)
    }

    private fun cleanBoxes(file: RandomAccessFile, end: Long, depth: Int, zeros: ByteArray): Boolean {
        check(depth <= 12)
        var movie = false
        val name = ByteArray(4)
        while (file.filePointer < end) {
            val start = file.filePointer
            check(end - start >= 8)
            val length = file.readInt().toLong() and 0xffffffffL
            file.readFully(name)
            val type = name.text(0)
            val size = when (length) {
                0L -> end - start
                1L -> file.readLong()
                else -> length
            }
            val payload = file.filePointer
            check(size in (payload - start)..(end - start))
            val next = start + size
            when {
                type in tags -> {
                    file.seek(start + 4)
                    file.writeBytes("free")
                    file.seek(payload)
                    while (file.filePointer < next) file.write(zeros, 0, minOf(next - file.filePointer, zeros.size.toLong()).toInt())
                }
                type == "mvhd" || type == "tkhd" || type == "mdhd" -> {
                    val version = file.readUnsignedByte()
                    val count = if (version == 1) 16 else 8
                    check(version <= 1 && next - payload >= 4 + count)
                    file.seek(payload + 4)
                    file.write(zeros, 0, count)
                }
                type in containers -> {
                    if (type == "moov") movie = true
                    cleanBoxes(file, next, depth + 1, zeros)
                }
            }
            file.seek(next)
        }
        return movie
    }
}
