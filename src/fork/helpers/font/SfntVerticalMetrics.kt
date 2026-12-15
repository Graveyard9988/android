package desu.inugram.helpers.font

import android.graphics.Paint
import android.graphics.Rect
import org.telegram.messenger.FileLog
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.roundToInt

// entiny: patch pathological vertical metrics leaking from oversized win box into Android text metrics
internal object SfntVerticalMetrics {
    private const val TAG = "InuFonts"

    private data class SfntTable(val recordOffset: Long, val offset: Int, val length: Int)

    fun normalize(file: File) {
        try {
            RandomAccessFile(file, "rw").use { raf ->
                when (val magic = raf.readInt()) {
                    0x74746366 -> Unit // entiny: TTC checkSumAdjustment is per-face; skip to avoid corruption
                    0x00010000, 0x4F54544F, 0x74727565 -> normalizeFace(raf, 0)
                    else -> FileLog.d("$TAG: normalizeVerticalMetrics: unknown magic 0x${Integer.toHexString(magic)} in ${file.name}")
                }
            }
        } catch (e: Throwable) {
            FileLog.e("$TAG: normalizeVerticalMetrics: failed for ${file.name}", e)
        }
    }

    private fun normalizeFace(raf: RandomAccessFile, sfntOffset: Int): Boolean {
        raf.seek(sfntOffset.toLong())
        val sfntVer = raf.readInt()
        if (sfntVer != 0x00010000 && sfntVer != 0x4F54544F && sfntVer != 0x74727565) return false
        val numTables = raf.readShort().toInt() and 0xffff
        raf.skipBytes(6)

        var os2: SfntTable? = null
        var head: SfntTable? = null
        var hhea: SfntTable? = null
        for (i in 0 until numTables) {
            val recordOffset = raf.filePointer
            val tag = raf.readInt()
            raf.readInt()
            val off = raf.readInt()
            val length = raf.readInt()
            when (tag) {
                0x4F532F32 -> os2 = SfntTable(recordOffset, off, length)
                0x68656164 -> head = SfntTable(recordOffset, off, length)
                0x68686561 -> hhea = SfntTable(recordOffset, off, length)
            }
        }
        val os2Table = os2 ?: return false

        raf.seek(os2Table.offset.toLong())
        val os2Version = raf.readShort().toInt() and 0xffff
        raf.seek(os2Table.offset.toLong() + 68)
        val typoAsc = raf.readShort().toInt()
        val typoDesc = raf.readShort().toInt()
        val typoGap = raf.readShort().toInt()
        raf.seek(os2Table.offset.toLong() + 74)
        val winAsc = raf.readShort().toInt() and 0xffff
        val winDesc = raf.readShort().toInt() and 0xffff
        val headTable = head ?: return false
        raf.seek(headTable.offset.toLong() + 18)
        val unitsPerEm = raf.readShort().toInt() and 0xffff
        raf.seek(headTable.offset.toLong() + 38)
        val headYMin = raf.readShort().toInt()
        raf.skipBytes(2)
        val headYMax = raf.readShort().toInt()

        val typoDescAbs = -typoDesc
        val typoTotal = typoAsc + typoDescAbs + typoGap
        val winTotal = winAsc + winDesc
        if (typoAsc <= 0 || typoDescAbs <= 0 || typoTotal <= 0) return false

        val shouldNormalizeWinBox = winTotal > typoTotal * 3 / 2 || winDesc > typoDescAbs * 2
        val hheaTable = hhea
        var hheaAsc = 0
        var hheaDesc = 0
        var hheaGap = 0
        if (hheaTable != null) {
            raf.seek(hheaTable.offset.toLong() + 4)
            hheaAsc = raf.readShort().toInt()
            hheaDesc = raf.readShort().toInt()
            hheaGap = raf.readShort().toInt()
        }
        val hheaDescAbs = -hheaDesc
        val hheaTotal = hheaAsc + hheaDescAbs + hheaGap
        val shouldNormalizeLineBox = hheaTable != null &&
            (hheaAsc <= 0 || hheaDescAbs <= 0 || hheaTotal > typoTotal * 3 / 2 || hheaDescAbs > typoDescAbs * 2)
        val headDescAbs = -headYMin
        val shouldNormalizeHeadBox = headDescAbs > typoDescAbs * 2 || headYMax > typoAsc * 3 / 2
        if (unitsPerEm <= 0) return false

        val capHeight = if (os2Version >= 2 && os2Table.length >= 90) {
            raf.seek(os2Table.offset.toLong() + 88)
            raf.readShort().toInt()
        } else 0
        val stockPaint = Paint().apply {
            typeface = FontHelper.stockDefault
            textSize = unitsPerEm.toFloat()
        }
        val stockMetrics = stockPaint.fontMetrics
        val stockCapHeight = Rect().also { stockPaint.getTextBounds("H", 0, 1, it) }.let { -it.top }
        val scale = if (capHeight > 0 && stockCapHeight > 0) capHeight.toFloat() / stockCapHeight else 1f
        val targetAsc = (-stockMetrics.ascent * scale).roundToInt().coerceIn(1, Short.MAX_VALUE.toInt())
        val targetDesc = (stockMetrics.descent * scale).roundToInt().coerceIn(1, Short.MAX_VALUE.toInt())
        val targetGap = (stockMetrics.leading * scale).roundToInt().coerceIn(0, Short.MAX_VALUE.toInt())
        val targetTop = (-stockMetrics.top * scale).roundToInt().coerceIn(targetAsc, Short.MAX_VALUE.toInt())
        val targetBottom = (stockMetrics.bottom * scale).roundToInt().coerceIn(targetDesc, Short.MAX_VALUE.toInt())

        val lineAsc = if (hheaTable != null) hheaAsc else typoAsc
        val lineDesc = if (hheaTable != null) hheaDescAbs else typoDescAbs
        // entiny: taller line box above caps is expected for CJK-sized fonts, only normalize downward shifts
        val capShift = (lineAsc - lineDesc) - (targetAsc - targetDesc)
        val shouldNormalizeCapPosition = capHeight > 0 && capShift < -unitsPerEm * 6 / 100

        if (!shouldNormalizeWinBox && !shouldNormalizeLineBox && !shouldNormalizeHeadBox && !shouldNormalizeCapPosition) {
            return false
        }
        var changed = false
        var os2Changed = false

        if (hheaTable != null && (hheaAsc != targetAsc || hheaDesc != -targetDesc || hheaGap != targetGap)) {
            raf.seek(hheaTable.offset.toLong() + 4)
            raf.writeShort(targetAsc)
            raf.writeShort(-targetDesc)
            raf.writeShort(targetGap)
            updateTableChecksum(raf, hheaTable)
            changed = true
        }

        if (typoAsc != targetAsc || typoDesc != -targetDesc || typoGap != targetGap) {
            raf.seek(os2Table.offset.toLong() + 68)
            raf.writeShort(targetAsc)
            raf.writeShort(-targetDesc)
            raf.writeShort(targetGap)
            os2Changed = true
        }

        if (os2Version >= 4) {
            raf.seek(os2Table.offset.toLong() + 62)
            val fsSelection = raf.readShort().toInt() and 0xffff
            if (fsSelection and 0x80 == 0) {
                raf.seek(os2Table.offset.toLong() + 62)
                raf.writeShort(fsSelection or 0x80)
                os2Changed = true
            }
        }

        if (headYMin != -targetBottom || headYMax != targetTop) {
            raf.seek(headTable.offset.toLong() + 38)
            raf.writeShort(-targetBottom)
            raf.skipBytes(2)
            raf.writeShort(targetTop)
            changed = true
        }

        if (winAsc != targetTop || winDesc != targetBottom) {
            raf.seek(os2Table.offset.toLong() + 74)
            raf.writeShort(targetTop)
            raf.writeShort(targetBottom)
            os2Changed = true
        }
        if (os2Changed) {
            updateTableChecksum(raf, os2Table)
            changed = true
        }
        if (changed) updateCheckSumAdjustment(raf, headTable)
        return changed
    }

    private fun updateTableChecksum(raf: RandomAccessFile, table: SfntTable) {
        val checksum = tableChecksum(raf, table.offset.toLong(), table.length)
        raf.seek(table.recordOffset + 4)
        raf.writeInt(checksum)
    }

    private fun updateCheckSumAdjustment(raf: RandomAccessFile, head: SfntTable) {
        val adjustmentOffset = head.offset.toLong() + 8
        raf.seek(adjustmentOffset)
        raf.writeInt(0)
        val headChecksum = tableChecksum(raf, head.offset.toLong(), head.length)
        raf.seek(head.recordOffset + 4)
        raf.writeInt(headChecksum)

        val fileSum = tableChecksum(raf, 0, raf.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).toLong() and 0xffffffffL
        raf.seek(adjustmentOffset)
        raf.writeInt((0xB1B0AFBAL - fileSum).toInt())
    }

    private fun tableChecksum(raf: RandomAccessFile, offset: Long, length: Int): Int {
        var sum = 0L
        val buffer = ByteArray(8192)
        var remaining = length
        raf.seek(offset)
        while (remaining > 0) {
            val read = minOf(buffer.size, remaining)
            raf.readFully(buffer, 0, read)
            var pos = 0
            while (pos + 4 <= read) {
                sum = (sum + ((buffer[pos].toLong() and 0xffL) shl 24) +
                    ((buffer[pos + 1].toLong() and 0xffL) shl 16) +
                    ((buffer[pos + 2].toLong() and 0xffL) shl 8) +
                    (buffer[pos + 3].toLong() and 0xffL)) and 0xffffffffL
                pos += 4
            }
            if (pos < read) {
                var word = 0L
                var shift = 24
                while (pos < read) {
                    word = word or ((buffer[pos].toLong() and 0xffL) shl shift)
                    shift -= 8
                    pos++
                }
                sum = (sum + word) and 0xffffffffL
            }
            remaining -= read
        }
        return sum.toInt()
    }
}
