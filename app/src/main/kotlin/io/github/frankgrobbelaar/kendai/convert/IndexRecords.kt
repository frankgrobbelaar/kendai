package io.github.frankgrobbelaar.kendai.convert

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/**
 * A Kindle index written as INDX records, the other way from [KindleIndex]: a first record whose
 * TAGX table says how each entry's tags are written, followed by each record of entries' last label
 * and how many entries it holds; the records of entries, each with its IDXT table of where they
 * start; then the strings (CNCX) that entries point at. The header, TAGX and IDXT are as the
 * MobileRead wiki's MOBI page describes them; the header's fields it leaves unknown, and the list
 * of records of entries, are as real Kindle books have them.
 */
internal class IndexRecords(private val tags: List<Tag>) {
    /** A tag: its number, how many values make one of it, and its bits in the control byte. */
    class Tag(val number: Int, val perEntry: Int, val mask: Int)

    /** An entry: its [label], and the values of the tags it has, by number. */
    class Row(val label: String, val values: Map<Int, List<Int>>)

    /** The strings the entries point at, each kept once: where each starts, as tags give it. */
    class Strings {
        private val records = mutableListOf(ByteArrayOutputStream())
        private val offsets = mutableMapOf<String, Int>()

        /** Where [text] is among the strings, added if it's new. */
        fun offsetOf(text: String): Int =
            offsets.getOrPut(text) {
                val bytes = text.toByteArray()
                val entry = forward(bytes.size) + bytes
                // A record holds strings up to 64 KB; an offset says which record in its top bits.
                if (records.last().size() + entry.size > STRINGS_PER_RECORD) {
                    records += ByteArrayOutputStream()
                }
                val at = (records.size - 1) * STRINGS_PER_RECORD + records.last().size()
                records.last().write(entry)
                at
            }

        /**
         * The records of strings, each padded to a whole number of words; none if there are none.
         */
        fun records(): List<ByteArray> =
            records.filter { it.size() > 0 }.map { padded(it.toByteArray()) }
    }

    /** The index of [rows], in the order they're given, with the [strings] they point at. */
    fun records(rows: List<Row>, strings: Strings = Strings()): List<ByteArray> {
        val groups = groupsOf(rows.map { it to entryOf(it) })
        val stringRecords = strings.records()
        return listOf(firstRecord(groups, rows.size, stringRecords.size)) +
            groups.map { entriesRecord(it.map { (_, bytes) -> bytes }) } +
            stringRecords
    }

    /**
     * [entries] in records of at most [ENTRIES_PER_RECORD] bytes, so each can say where they are.
     */
    private fun groupsOf(entries: List<Pair<Row, ByteArray>>): List<List<Pair<Row, ByteArray>>> {
        val groups = mutableListOf<MutableList<Pair<Row, ByteArray>>>()
        var size = ENTRIES_PER_RECORD
        for (entry in entries) {
            if (size + entry.second.size > ENTRIES_PER_RECORD) {
                groups += mutableListOf<Pair<Row, ByteArray>>()
                size = 0
            }
            groups.last() += entry
            size += entry.second.size
        }
        return groups
    }

    /**
     * An entry: its label, its control byte saying which tags it has and how many values each, then
     * the values, in the order the tags are listed.
     */
    private fun entryOf(row: Row): ByteArray {
        val label = row.label.toByteArray(Charsets.ISO_8859_1)
        var control = 0
        val values = ByteArrayOutputStream()
        for (tag in tags) {
            val written = row.values[tag.number].orEmpty()
            if (written.isEmpty()) continue
            val count = written.size / tag.perEntry
            val bits = count shl Integer.numberOfTrailingZeros(tag.mask)
            check(written.size % tag.perEntry == 0 && bits and tag.mask.inv() == 0 && bits != 0)
            check(bits != tag.mask || Integer.bitCount(tag.mask) == 1) { "Too many values" }
            control = control or bits
            written.forEach { values.write(forward(it)) }
        }
        return byteArrayOf(label.size.toByte()) +
            label +
            byteArrayOf(control.toByte()) +
            values.toByteArray()
    }

    /**
     * The first record: its header, the TAGX table, and for each record of entries its last label
     * and how many entries it holds, which its IDXT table lists.
     */
    private fun firstRecord(
        groups: List<List<Pair<Row, ByteArray>>>,
        entries: Int,
        stringRecords: Int,
    ): ByteArray {
        val tagx = build {
            writeBytes("TAGX")
            writeInt(TAGX_HEADER + (tags.size + 1) * TAG_SIZE)
            writeInt(1)
            for (tag in tags) {
                write(byteArrayOf(tag.number.toByte(), tag.perEntry.toByte(), tag.mask.toByte(), 0))
            }
            // The end of the control byte.
            write(byteArrayOf(0, 0, 0, 1))
        }
        val lasts = ByteArrayOutputStream()
        val starts = mutableListOf<Int>()
        for (group in groups) {
            starts += HEADER + tagx.size + lasts.size()
            val label = group.last().first.label.toByteArray(Charsets.ISO_8859_1)
            lasts.write(label.size)
            lasts.write(label)
            lasts.write(group.size shr Byte.SIZE_BITS)
            lasts.write(group.size and BYTE)
        }
        val body = padded(tagx + lasts.toByteArray())
        val header =
            header(table = HEADER + body.size, count = groups.size).apply {
                putInt(ENCODING_AT, UTF_8)
                putInt(TOTAL_AT, entries)
                putInt(STRINGS_AT, stringRecords)
                putInt(FIRST_UNKNOWN_AT, FIRST_UNKNOWN)
                putInt(TAGX_AT, HEADER)
            }
        return header + body + table(starts)
    }

    /** A record of [entries]: its header, the entries, and the IDXT table of where each starts. */
    private fun entriesRecord(entries: List<ByteArray>): ByteArray {
        val body = ByteArrayOutputStream()
        val starts = mutableListOf<Int>()
        for (entry in entries) {
            starts += HEADER + body.size()
            body.write(entry)
        }
        val padded = padded(body.toByteArray())
        val header =
            header(table = HEADER + padded.size, count = entries.size).apply {
                putInt(ENTRIES_UNKNOWN_AT, 1)
                putInt(ENCODING_AT, NONE)
            }
        return header + padded + table(starts)
    }

    /**
     * An INDX header saying where its IDXT [table] is and how many things it lists ([count]), in no
     * language.
     */
    private fun header(table: Int, count: Int): ByteArray =
        ByteArray(HEADER).apply {
            "INDX".toByteArray(Charsets.ISO_8859_1).copyInto(this)
            putInt(LENGTH_AT, HEADER)
            putInt(TABLE_AT, table)
            putInt(COUNT_AT, count)
            putInt(LANGUAGE_AT, NONE)
        }

    /** The IDXT table listing [starts], padded to a whole number of words. */
    private fun table(starts: List<Int>): ByteArray =
        padded(
            build {
                writeBytes("IDXT")
                starts.forEach { writeShort(it) }
            }
        )

    private fun ByteArray.putInt(at: Int, value: Int) {
        for (i in 0 until Int.SIZE_BYTES) {
            this[at + i] = (value ushr (Byte.SIZE_BITS * (Int.SIZE_BYTES - 1 - i))).toByte()
        }
    }

    companion object {
        /** [value] written forwards: 7 bits a byte, most first, the last byte marked. */
        fun forward(value: Int): ByteArray {
            require(value >= 0) { "A value in an index can't be below 0" }
            val bytes = mutableListOf((value and SEVEN_BITS) or HIGH_BIT)
            var rest = value ushr SEVEN
            while (rest > 0) {
                bytes.add(0, rest and SEVEN_BITS)
                rest = rest ushr SEVEN
            }
            return ByteArray(bytes.size) { bytes[it].toByte() }
        }

        private fun padded(bytes: ByteArray): ByteArray =
            bytes + ByteArray((WORD - bytes.size % WORD) % WORD)

        private fun build(write: DataOutputStream.() -> Unit): ByteArray {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).write()
            return bytes.toByteArray()
        }

        private const val HEADER = 192
        private const val LENGTH_AT = 4
        private const val TABLE_AT = 20
        private const val COUNT_AT = 24
        private const val ENCODING_AT = 28
        private const val LANGUAGE_AT = 32
        private const val TOTAL_AT = 36
        private const val STRINGS_AT = 52
        private const val TAGX_HEADER = 12
        private const val TAG_SIZE = 4
        private const val WORD = 4
        private const val BYTE = 0xFF
        private const val SEVEN = 7
        private const val SEVEN_BITS = 0x7F
        private const val HIGH_BIT = 0x80
        private const val UTF_8 = 65001
        private const val NONE = -1
        private const val STRINGS_PER_RECORD = 0x10000

        /** Well under the 64 KB an IDXT table's two-byte offsets can point into. */
        private const val ENTRIES_PER_RECORD = 0x8000

        /** Fields the wiki leaves unknown, set as real books' are. */
        private const val FIRST_UNKNOWN_AT = 16
        private const val FIRST_UNKNOWN = 2
        private const val ENTRIES_UNKNOWN_AT = 12
        private const val TAGX_AT = 180
    }
}
