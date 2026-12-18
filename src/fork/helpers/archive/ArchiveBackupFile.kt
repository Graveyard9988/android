package desu.inugram.helpers.archive

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

internal object ArchiveBackupFile {
    private const val MAGIC = "entinyGram.archive.1"
    private const val MAX_FIELD = 16 * 1024 * 1024

    data class Row(
        val edited: Boolean, val dialog: Long, val messageId: Int, val author: Long,
        val date: Int, val saved: Long, val text: String, val data: ByteArray?, val media: ByteArray?,
    )

    private fun DataOutputStream.field(value: ByteArray?) {
        require((value?.size ?: 0) <= MAX_FIELD)
        writeInt(value?.size ?: -1)
        if (value != null) write(value)
    }

    private fun DataInputStream.field(): ByteArray? {
        val size = readInt()
        if (size == -1) return null
        require(size in 0..MAX_FIELD)
        return ByteArray(size).also { readFully(it) }
    }

    fun write(stream: OutputStream, owner: Long, total: Int, rows: ((Row) -> Unit) -> Unit) {
        require(owner > 0 && total >= 0)
        val digest = MessageDigest.getInstance("SHA-256")
        val sink = DigestOutputStream(stream.buffered(), digest)
        DataOutputStream(sink).use { out ->
            out.writeUTF(MAGIC)
            out.writeLong(owner)
            out.writeInt(total)
            var count = 0
            rows { row ->
                out.writeBoolean(row.edited)
                out.writeLong(row.dialog)
                out.writeInt(row.messageId)
                out.writeLong(row.author)
                out.writeInt(row.date)
                out.writeLong(row.saved)
                out.field(row.text.toByteArray())
                out.field(row.data)
                out.field(row.media)
                count++
            }
            check(count == total)
            sink.on(false)
            out.write(digest.digest())
        }
    }

    fun read(stream: InputStream, owner: Long, accept: (Row, Int, Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val source = DigestInputStream(stream.buffered(), digest)
        DataInputStream(source).use { input ->
            require(input.readUTF() == MAGIC && owner > 0 && input.readLong() == owner)
            val total = input.readInt()
            require(total >= 0)
            repeat(total) { index ->
                val kind = input.readUnsignedByte()
                require(kind <= 1)
                val row = Row(kind == 1, input.readLong(), input.readInt(), input.readLong(), input.readInt(),
                    input.readLong(), checkNotNull(input.field()).decodeToString(throwOnInvalidSequence = true),
                    input.field(), input.field())
                require(row.dialog != 0L && row.messageId != 0 && (row.edited || row.media == null))
                accept(row, index + 1, total)
            }
            source.on(false)
            val expected = ByteArray(32)
            input.readFully(expected)
            require(input.read() == -1 && MessageDigest.isEqual(expected, digest.digest()))
        }
    }
}
