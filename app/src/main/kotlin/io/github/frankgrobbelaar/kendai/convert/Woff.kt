package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.startsWith
import java.nio.ByteBuffer
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * A WOFF font made the TrueType or OpenType font it holds again, which a Kindle shows, as the W3C's
 * WOFF 1.0 recommendation describes it: a header, a directory of the font's tables, and each table,
 * compressed with zlib unless that made it no smaller. WOFF 2.0's are compressed with Brotli, which
 * Android doesn't read, so they aren't.
 */
internal object Woff {
    /** The font [woff] holds, or null if it isn't a WOFF 1.0 font or is damaged. */
    fun fontOf(woff: ByteArray): ByteArray? {
        if (woff.size < HEADER || !woff.startsWith(SIGNATURE)) return null
        val bytes = ByteBuffer.wrap(woff)
        val count = bytes.getShort(COUNT_AT).toInt() and SHORT
        if (HEADER + count * ENTRY > woff.size) return null
        val tables =
            (0 until count).map { tableOf(woff, bytes, HEADER + it * ENTRY) ?: return null }
        return sfnt(bytes.getInt(FLAVOR_AT), tables)
    }

    /** The table whose directory entry is [at] in [woff], or null if it's damaged. */
    private fun tableOf(woff: ByteArray, bytes: ByteBuffer, at: Int): Table? {
        val offset = bytes.getInt(at + OFFSET_AT).toLong() and WORD
        val packed = bytes.getInt(at + PACKED_AT).toLong() and WORD
        val length = bytes.getInt(at + LENGTH_AT).toLong() and WORD
        if (offset + packed > woff.size || packed > length || length > LARGEST) return null
        val stored = woff.copyOfRange(offset.toInt(), (offset + packed).toInt())
        val data = if (packed == length) stored else inflated(stored, length.toInt())
        return data?.let { Table(bytes.getInt(at), bytes.getInt(at + CHECKSUM_AT), it) }
    }

    /** [packed], unpacked with zlib to [length] bytes, or null if it doesn't unpack to that. */
    private fun inflated(packed: ByteArray, length: Int): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(packed)
            val data = ByteArray(length)
            var done = 0
            var more = true
            while (done < length && more) {
                val unpacked = inflater.inflate(data, done, length - done)
                done += unpacked
                more = unpacked > 0
            }
            data.takeIf { done == length }
        } catch (_: DataFormatException) {
            null
        } finally {
            inflater.end()
        }
    }

    /**
     * The font of [tables], as OpenType lays one out: the font's [flavor] and how many tables, the
     * table records in the order of their tags, and each table starting on a 4-byte boundary. The
     * font's checksum, in its `head` table, is worked out again, as the tables may not be where
     * they were.
     */
    private fun sfnt(flavor: Int, tables: List<Table>): ByteArray {
        val sorted = tables.sortedBy { it.tag.toUInt() }
        val power = Integer.highestOneBit(sorted.size.coerceAtLeast(1))
        var end = SFNT_HEADER + sorted.size * RECORD
        val starts = sorted.map { table -> end.also { end += padded(table.data.size) } }
        val font = ByteBuffer.allocate(end)
        font
            .putInt(flavor)
            .putShort(sorted.size.toShort())
            .putShort((power * RECORD).toShort())
            .putShort(Integer.numberOfTrailingZeros(power).toShort())
            .putShort(((sorted.size - power) * RECORD).toShort())
        sorted.forEachIndexed { i, table ->
            font.putInt(table.tag).putInt(table.checksum).putInt(starts[i]).putInt(table.data.size)
        }
        sorted.forEachIndexed { i, table ->
            System.arraycopy(table.data, 0, font.array(), starts[i], table.data.size)
        }
        val head = sorted.indexOfFirst { it.tag == HEAD }
        if (head >= 0 && sorted[head].data.size >= ADJUSTMENT_AT + Int.SIZE_BYTES) {
            val at = starts[head] + ADJUSTMENT_AT
            font.putInt(at, 0)
            var sum = 0
            for (word in 0 until end / Int.SIZE_BYTES) sum += font.getInt(word * Int.SIZE_BYTES)
            font.putInt(at, MAGIC - sum)
        }
        return font.array()
    }

    /** [size] bytes and the padding after them to the next 4-byte boundary. */
    private fun padded(size: Int) = (size + Int.SIZE_BYTES - 1) and (Int.SIZE_BYTES - 1).inv()

    private class Table(val tag: Int, val checksum: Int, val data: ByteArray)

    private val SIGNATURE = "wOFF".toByteArray()
    private const val HEADER = 44
    private const val ENTRY = 20
    private const val FLAVOR_AT = 4
    private const val COUNT_AT = 12
    private const val OFFSET_AT = 4
    private const val PACKED_AT = 8
    private const val LENGTH_AT = 12
    private const val CHECKSUM_AT = 16
    private const val SHORT = 0xFFFF
    private const val WORD = 0xFFFFFFFFL

    /** The largest table kept, as a font bigger than this isn't a book's. */
    private const val LARGEST = 64L * 1024 * 1024

    private const val SFNT_HEADER = 12
    private const val RECORD = 16
    private const val HEAD = 0x68656164
    private const val ADJUSTMENT_AT = 8
    private const val MAGIC = 0xB1B0AFBA.toInt()
}
