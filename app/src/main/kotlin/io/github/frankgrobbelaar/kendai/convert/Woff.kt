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
    /**
     * The font [woff] holds, or null if it isn't a WOFF 1.0 font or is damaged: a table outside the
     * file, over another, packed larger than it is or not unpacking to its size; or if the font
     * would be larger than a Kindle book's font holds ([KindleFont.MAX_FONT]), which is known
     * before any table is unpacked, as each is unpacked straight into its place in the font.
     */
    fun fontOf(woff: ByteArray): ByteArray? {
        if (woff.size < HEADER || !woff.startsWith(SIGNATURE)) return null
        val bytes = ByteBuffer.wrap(woff)
        val count = bytes.getShort(COUNT_AT).toInt() and SHORT
        val tablesStart = HEADER + count * ENTRY
        if (tablesStart > woff.size) return null
        val entries = (0 until count).map { entryOf(bytes, HEADER + it * ENTRY) }
        val inFile = entries.all { it.offset >= tablesStart && it.offset + it.packed <= woff.size }
        val apart =
            entries
                .sortedBy { it.offset }
                .zipWithNext()
                .all { (one, next) -> one.end <= next.offset }
        val whole = inFile && apart && entries.all { it.packed <= it.length }
        val size = SFNT_HEADER + count.toLong() * RECORD + entries.sumOf { padded(it.length) }
        if (!whole || size > KindleFont.MAX_FONT) return null
        return sfnt(woff, bytes.getInt(FLAVOR_AT), entries, size.toInt())
    }

    /** The directory entry [at] in [bytes]: where its table is, and how big, packed and not. */
    private fun entryOf(bytes: ByteBuffer, at: Int) =
        Entry(
            tag = bytes.getInt(at),
            offset = bytes.getInt(at + OFFSET_AT).toLong() and WORD,
            packed = bytes.getInt(at + PACKED_AT).toLong() and WORD,
            length = bytes.getInt(at + LENGTH_AT).toLong() and WORD,
            checksum = bytes.getInt(at + CHECKSUM_AT),
        )

    /**
     * The font of the tables [entries] says are in [woff], [size] bytes, as OpenType lays one out:
     * the font's [flavor] and how many tables, the table records in the order of their tags, and
     * each table starting on a 4-byte boundary; or null if a table doesn't unpack. The font's
     * checksum, in its `head` table, is worked out again, as the tables may not be where they were.
     */
    private fun sfnt(woff: ByteArray, flavor: Int, entries: List<Entry>, size: Int): ByteArray? {
        val sorted = entries.sortedBy { it.tag.toUInt() }
        val power = Integer.highestOneBit(sorted.size.coerceAtLeast(1))
        var end = SFNT_HEADER + sorted.size * RECORD
        val starts = sorted.map { entry -> end.also { end += padded(entry.length).toInt() } }
        val font = ByteBuffer.allocate(size)
        font
            .putInt(flavor)
            .putShort(sorted.size.toShort())
            .putShort((power * RECORD).toShort())
            .putShort(Integer.numberOfTrailingZeros(power).toShort())
            .putShort(((sorted.size - power) * RECORD).toShort())
        sorted.forEachIndexed { i, entry ->
            font.putInt(entry.tag).putInt(entry.checksum).putInt(starts[i])
            font.putInt(entry.length.toInt())
        }
        sorted.forEachIndexed { i, entry ->
            if (!unpacked(woff, entry, font.array(), starts[i])) return null
        }
        val head = sorted.indexOfFirst { it.tag == HEAD }
        if (head >= 0 && sorted[head].length >= ADJUSTMENT_AT + Int.SIZE_BYTES) {
            val at = starts[head] + ADJUSTMENT_AT
            font.putInt(at, 0)
            var sum = 0
            for (word in 0 until size / Int.SIZE_BYTES) sum += font.getInt(word * Int.SIZE_BYTES)
            font.putInt(at, MAGIC - sum)
        }
        return font.array()
    }

    /**
     * Whether the table [entry] says is in [woff] unpacked into [font] [at] its place there, with
     * zlib if it's packed: not if it unpacks to another size.
     */
    private fun unpacked(woff: ByteArray, entry: Entry, font: ByteArray, at: Int): Boolean {
        val offset = entry.offset.toInt()
        val length = entry.length.toInt()
        if (entry.packed == entry.length) {
            System.arraycopy(woff, offset, font, at, length)
            return true
        }
        val inflater = Inflater()
        return try {
            inflater.setInput(woff, offset, entry.packed.toInt())
            var done = 0
            var more = true
            while (done < length && more) {
                val unpacked = inflater.inflate(font, at + done, length - done)
                done += unpacked
                more = unpacked > 0
            }
            done == length
        } catch (_: DataFormatException) {
            false
        } finally {
            inflater.end()
        }
    }

    /** [size] bytes and the padding after them to the next 4-byte boundary. */
    private fun padded(size: Long) =
        (size + Int.SIZE_BYTES - 1) and (Int.SIZE_BYTES - 1).toLong().inv()

    private class Entry(
        val tag: Int,
        val offset: Long,
        val packed: Long,
        val length: Long,
        val checksum: Int,
    ) {
        val end: Long
            get() = offset + packed
    }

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
    private const val SFNT_HEADER = 12
    private const val RECORD = 16
    private const val HEAD = 0x68656164
    private const val ADJUSTMENT_AT = 8
    private const val MAGIC = 0xB1B0AFBA.toInt()
}
