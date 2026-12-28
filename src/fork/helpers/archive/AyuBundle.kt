package desu.inugram.helpers.archive

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal object AyuBundle {
    const val DATABASE = "database-export.sqlite"

    fun openMedia(zip: ZipFile, entry: ZipEntry): java.io.InputStream =
        object : java.util.zip.CheckedInputStream(zip.getInputStream(entry), java.util.zip.CRC32()) {
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                val n = super.read(bytes, offset, length)
                if (n < 0 && checksum.value != entry.crc) throw java.util.zip.ZipException("Invalid attachment CRC")
                return n
            }
        }

    fun <T> read(zip: ZipFile, directory: File, consume: (File, Map<String, ZipEntry>) -> T): T {
        val media = HashMap<String, ZipEntry>()
        var database: ZipEntry? = null
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory) continue
            if (entry.name == DATABASE) {
                require(database == null)
                database = entry
            } else if (entry.name.startsWith("media/")) {
                val name = entry.name.removePrefix("media/")
                require(name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name)
                require(media.put(name, entry) == null)
            }
        }
        val source = requireNotNull(database)
        val limit = directory.usableSpace - 64L * 1024 * 1024
        require(source.size in 100L..limit)
        val file = File.createTempFile("ayu-", ".sqlite", directory)
        try {
            val crc = java.util.zip.CRC32()
            zip.getInputStream(source).use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    var remaining = source.size
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        remaining -= n
                        require(remaining >= 0)
                        crc.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                    require(remaining == 0L && crc.value == source.crc)
                }
            }
            return consume(file, media)
        } finally {
            file.delete()
        }
    }
}
