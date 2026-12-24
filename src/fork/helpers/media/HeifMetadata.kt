package desu.inugram.helpers.media

import java.io.RandomAccessFile

internal class HeifMetadata(private val file: RandomAccessFile) {
    private class Box(val type: String, val start: Long, val end: Long)
    private val zeros = ByteArray(8192)

    private fun number(bytes: Int): Long {
        require(bytes in 0..8)
        var value = 0L
        repeat(bytes) { value = (value shl 8) or file.readUnsignedByte().toLong() }
        return value.also { require(it >= 0) }
    }

    private fun tag() = String(ByteArray(4).also { file.readFully(it) }, Charsets.ISO_8859_1)

    private fun boxes(start: Long, end: Long): List<Box> {
        val result = ArrayList<Box>()
        var pos = start
        while (pos < end) {
            require(end - pos >= 8 && result.size < 65536)
            file.seek(pos)
            val size = number(4)
            val type = tag()
            val length = when (size) {
                0L -> end - pos
                1L -> number(8)
                else -> size
            }
            require(length in (file.filePointer - pos)..(end - pos))
            pos += length
            result.add(Box(type, file.filePointer, pos))
        }
        require(pos == end)
        return result
    }

    private fun erase(start: Long, end: Long) {
        file.seek(start)
        while (file.filePointer < end) {
            file.write(zeros, 0, minOf(end - file.filePointer, zeros.size.toLong()).toInt())
        }
    }

    private fun scrub(entries: List<Box>, depth: Int = 0) {
        require(depth < 12)
        for (box in entries) when (box.type) {
            "meco", "moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "moof", "traf", "iprp", "ipco" ->
                scrub(boxes(box.start, box.end), depth + 1)
            "hdlr" -> {
                require(box.end - box.start >= 24)
                erase(box.start + 24, box.end)
            }
            "XMP_", "uuid", "xml ", "bxml", "udta", "free", "skip", "XMP ", "Exif", "meta", "loci", "©xyz", "name", "©nam", "©day" ->
                erase(box.start, box.end)
        }
    }

    private fun redactName(end: Long) {
        val start = file.filePointer
        require(start < end)
        while (file.filePointer < end) {
            if (file.readUnsignedByte() == 0) {
                val length = file.filePointer - start - 1
                require(length <= 65535)
                file.seek(start)
                file.write(ByteArray(length.toInt()) { 32 })
                return
            }
            require(file.filePointer - start <= 65535)
        }
        error("Unterminated HEIF item name")
    }

    fun clean() {
        val top = boxes(0, file.length())
        val meta = top.single { it.type == "meta" }
        val children = boxes(meta.start + 4, meta.end)
        scrub(top - meta)
        scrub(children)
        val info = children.single { it.type == "iinf" }
        file.seek(info.start)
        val countSize = if (number(4) ushr 24 == 0L) 2 else 4
        val count = number(countSize)
        val entries = boxes(file.filePointer, info.end)
        require(entries.size.toLong() == count)
        val targets = mutableSetOf<Long>()
        val ids = mutableSetOf<Long>()
        for (entry in entries) {
            require(entry.type == "infe")
            file.seek(entry.start)
            val version = number(4) ushr 24
            require(version in 0L..3L)
            val id = number(if (version < 3L) 2 else 4)
            require(ids.add(id) && number(2) == 0L)
            val type = if (version < 2L) "mime" else tag()
            redactName(entry.end)
            if (type in setOf("Exif", "mime", "uri ")) {
                targets.add(id)
                val tail = file.filePointer
                require(tail <= entry.end)
                val placeholder = when (type) {
                    "mime" -> "application/octet-stream".takeIf { entry.end - tail > it.length } ?: "x/x"
                    "uri " -> "about:blank".takeIf { entry.end - tail > it.length } ?: "x:x"
                    else -> ""
                }
                if (placeholder.isNotEmpty()) require(entry.end - tail > placeholder.length)
                erase(tail, entry.end)
                file.seek(tail)
                file.writeBytes(placeholder)
            } else {
                require(version >= 2 && file.filePointer == entry.end)
            }
        }
        require(entries.isNotEmpty())
        if (targets.isEmpty()) return
        val locations = children.single { it.type == "iloc" }
        file.seek(locations.start)
        val version = number(4) ushr 24
        require(version <= 2)
        val sizes = file.readUnsignedShort()
        val idSize = if (version == 2L) 4 else 2
        val ranges = ArrayList<Box>()
        val items = number(idSize)
        require(items <= 65536)
        val seen = mutableSetOf<Long>()
        repeat(items.toInt()) {
            val id = number(idSize)
            require(id in ids && seen.add(id))
            val method = if (version == 0L) 0 else file.readUnsignedShort() and 15
            val reference = number(2)
            val base = number((sizes shr 4) and 15)
            val wanted = targets.remove(id)
            val parts = file.readUnsignedShort()
            require(reference == 0L && method <= 1 && (!wanted || parts > 0))
            repeat(parts) {
                if (version > 0) number(sizes and 15)
                val offset = number(sizes shr 12)
                val length = number((sizes shr 8) and 15)
                val data = if (method == 1) children.single { it.type == "idat" } else null
                val start = Math.addExact(Math.addExact(base, offset), data?.start ?: 0L)
                val end = Math.addExact(start, length)
                require(length > 0 && ranges.size < 65536)
                if (data != null) require(end <= data.end)
                else require(top.any { it.type == "mdat" && start >= it.start && end <= it.end })
                ranges.add(Box(if (wanted) "metadata" else "image", start, end))
                require(file.filePointer <= locations.end)
            }
        }
        require(targets.isEmpty() && file.filePointer == locations.end)
        var imageEnd = 0L
        var metadataEnd = 0L
        for (range in ranges.sortedBy { it.start }) {
            if (range.type == "metadata") {
                require(range.start >= imageEnd)
                metadataEnd = maxOf(metadataEnd, range.end)
                erase(range.start, range.end)
            } else {
                require(range.start >= metadataEnd)
                imageEnd = maxOf(imageEnd, range.end)
            }
        }
    }
}
