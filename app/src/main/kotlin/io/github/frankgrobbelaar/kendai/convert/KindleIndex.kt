package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.KindleFile
import io.github.frankgrobbelaar.kendai.library.readingRecords
import io.github.frankgrobbelaar.kendai.library.startsWith
import io.github.frankgrobbelaar.kendai.library.u16
import io.github.frankgrobbelaar.kendai.library.u32
import java.io.IOException
import java.nio.charset.Charset

/** An entry of a Kindle index: its label, and the numbers each of its tags holds. */
internal class IndexEntry(val label: String, private val tags: Map<Int, List<Int>>) {
    /** The numbers [tag] holds, or none. */
    fun values(tag: Int): List<Int> = tags[tag].orEmpty()

    /** The first number [tag] holds, or null. */
    fun value(tag: Int): Int? = tags[tag]?.firstOrNull()
}

/**
 * A Kindle index, as INDX records keep it: the contents, or in a KF8 part, the skeletons and
 * fragments its files are put back together from. The first record says how each entry's tags are
 * written (its TAGX table); the records after it hold the entries, then the strings (CNCX) that
 * entries point at.
 */
internal class KindleIndex(val entries: List<IndexEntry>, private val strings: Map<Int, String>) {
    /** The string at [offset] in the index's strings, or null. */
    fun string(offset: Int?): String? = offset?.let(strings::get)

    companion object {
        fun read(kindle: KindleFile, at: Int, encoding: Charset): KindleIndex =
            readingRecords("An index is damaged") { parse(kindle, at, encoding) }

        private fun parse(kindle: KindleFile, at: Int, encoding: Charset): KindleIndex {
            val main = kindle.record(at)
            if (!main.startsWith(INDX)) throw IOException("Not an index")
            val header = main.u32(HEADER_LENGTH_AT).toInt()
            val records = main.u32(RECORDS_AT).toInt()
            val stringRecords = main.u32(STRING_RECORDS_AT).toInt()
            if (!main.startsWith(TAGX, header)) throw IOException("An index without its tags")
            val tagsLength = main.u32(header + 4).toInt()
            val controlBytes = main.u32(header + 8).toInt()
            val tags =
                (TAGX_HEADER until tagsLength step TAG_SIZE).map { i ->
                    Tag(
                        number = main[header + i].toInt() and BYTE,
                        perEntry = main[header + i + 1].toInt() and BYTE,
                        mask = main[header + i + 2].toInt() and BYTE,
                        endsControlByte = main[header + i + 3].toInt() != 0,
                    )
                }
            val strings = mutableMapOf<Int, String>()
            for (j in 0 until stringRecords) {
                readStrings(
                    kindle.record(at + records + 1 + j),
                    j * STRINGS_PER_RECORD,
                    encoding,
                    strings,
                )
            }
            val entries =
                (1..records).flatMap { r -> entriesOf(kindle.record(at + r), tags, controlBytes) }
            return KindleIndex(entries, strings)
        }

        /** The strings in [record], each a length then its bytes, keyed by where they start. */
        private fun readStrings(
            record: ByteArray,
            base: Int,
            encoding: Charset,
            strings: MutableMap<Int, String>,
        ) {
            var at = 0
            while (at < record.size && record[at].toInt() != 0) {
                val start = at
                val (length, next) = forwardNumber(record, at)
                if (next + length > record.size) break
                strings[base + start] = String(record, next, length, encoding)
                at = next + length
            }
        }

        /** The entries in one of the index's records, as its IDXT table lists them. */
        private fun entriesOf(
            record: ByteArray,
            tags: List<Tag>,
            controlBytes: Int,
        ): List<IndexEntry> {
            val table = record.u32(IDXT_AT).toInt()
            val count = record.u32(COUNT_AT).toInt()
            val starts = (0 until count).map { record.u16(table + IDXT.size + it * 2) } + table
            return (0 until count).map { k ->
                var at = starts[k]
                val labelLength = record[at].toInt() and BYTE
                val label = String(record, at + 1, labelLength, Charsets.ISO_8859_1)
                at += 1 + labelLength
                val controls = record.copyOfRange(at, at + controlBytes)
                at += controlBytes
                IndexEntry(label, valuesOf(record, at, tags, controls))
            }
        }

        /**
         * The numbers each tag holds, from [at]: the control bytes say which tags an entry has, and
         * how many values each, or, when all of a tag's bits are set, how many bytes.
         */
        private fun valuesOf(
            record: ByteArray,
            from: Int,
            tags: List<Tag>,
            controls: ByteArray,
        ): Map<Int, List<Int>> {
            var at = from
            var control = 0
            val present = mutableListOf<Present>()
            for (tag in tags) {
                if (tag.endsControlByte) {
                    control++
                    continue
                }
                val bits = (controls[control].toInt() and BYTE) and tag.mask
                if (bits == tag.mask && Integer.bitCount(tag.mask) > 1) {
                    val (bytes, next) = forwardNumber(record, at)
                    at = next
                    present += Present(tag, count = null, bytes = bytes)
                } else if (bits != 0) {
                    val count = bits ushr Integer.numberOfTrailingZeros(tag.mask)
                    present += Present(tag, count = count, bytes = null)
                }
            }
            return present.associate { (tag, count, bytes) ->
                val values = mutableListOf<Int>()
                if (count != null) {
                    repeat(count * tag.perEntry) {
                        val (value, next) = forwardNumber(record, at)
                        values += value
                        at = next
                    }
                } else {
                    val end = at + (bytes ?: 0)
                    while (at < end) {
                        val (value, next) = forwardNumber(record, at)
                        values += value
                        at = next
                    }
                }
                tag.number to values
            }
        }

        /**
         * The number written forwards at [at], 7 bits a byte, its last byte marked; and what
         * follows.
         */
        private fun forwardNumber(bytes: ByteArray, at: Int): Pair<Int, Int> {
            var value = 0
            var position = at
            while (true) {
                val byte = bytes[position++].toInt() and BYTE
                value = (value shl SEVEN) or (byte and SEVEN_BITS)
                if (byte and HIGH_BIT != 0 || position - at >= MAX_BYTES) return value to position
            }
        }

        private const val HEADER_LENGTH_AT = 4
        private const val IDXT_AT = 20
        private const val COUNT_AT = 24
        private const val RECORDS_AT = 24
        private const val STRING_RECORDS_AT = 52
        private const val TAGX_HEADER = 12
        private const val TAG_SIZE = 4
        private const val STRINGS_PER_RECORD = 0x10000
        private const val BYTE = 0xFF
        private const val SEVEN = 7
        private const val SEVEN_BITS = 0x7F
        private const val HIGH_BIT = 0x80
        private const val MAX_BYTES = 5
        private val INDX = "INDX".toByteArray(Charsets.ISO_8859_1)
        private val TAGX = "TAGX".toByteArray(Charsets.ISO_8859_1)
        private val IDXT = "IDXT".toByteArray(Charsets.ISO_8859_1)
    }

    private class Tag(
        val number: Int,
        val perEntry: Int,
        val mask: Int,
        val endsControlByte: Boolean,
    )

    private data class Present(val tag: Tag, val count: Int?, val bytes: Int?)
}
