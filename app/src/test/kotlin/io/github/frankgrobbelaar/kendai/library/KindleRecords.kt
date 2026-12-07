package io.github.frankgrobbelaar.kendai.library

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

/**
 * The parts of a Kindle book's file, written for tests as the format's documentation describes
 * them: a Palm database of records; a part's headers; its text in records of 4096 bytes, compressed
 * with PalmDOC or HUFF/CDIC; its indexes; its flows; and its fonts.
 */
internal object KindleRecords {
    /** What a header's field holds when it points nowhere. */
    const val NONE = -1
    const val UTF8 = 65001
    const val UNCOMPRESSED = 1
    const val PALMDOC = 2
    const val HUFF_CDIC = 17480
    const val MOBI_HEADER = 0x108
    private const val RECORD_SIZE = 4096

    /** A Palm database holding [records], as a Kindle book's file. */
    fun database(records: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        val header = ByteArray(78)
        "sample".toByteArray().copyInto(header)
        "BOOKMOBI".toByteArray().copyInto(header, 60)
        header.putU16(76, records.size)
        out.write(header)
        var offset = header.size + records.size * 8 + 2
        records.forEachIndexed { i, record ->
            out.write(u32(offset))
            out.write(u32(i * 2))
            offset += record.size
        }
        out.write(ByteArray(2))
        records.forEach(out::write)
        return out.toByteArray()
    }

    /**
     * A part's first record: its PalmDOC header, its MOBI header, then its EXTH records and its
     * full name. A part's records are counted from this one.
     */
    fun headers(
        textLength: Int,
        textRecords: Int,
        compression: Int = PALMDOC,
        encryption: Int = 0,
        encoding: Int = UTF8,
        version: Int = 6,
        fullName: String = "",
        locale: Int = 0x09,
        firstResource: Int = NONE,
        huffman: Int = 0,
        huffmanCount: Int = 0,
        extraFlags: Int = 0,
        ncx: Int = NONE,
        fragments: Int = NONE,
        skeletons: Int = NONE,
        flows: Int = NONE,
        exth: List<Pair<Int, ByteArray>> = emptyList(),
    ): ByteArray {
        val record = ByteArray(16 + MOBI_HEADER)
        record.putU16(0, compression)
        record.putU32(4, textLength)
        record.putU16(8, textRecords)
        record.putU16(10, RECORD_SIZE)
        record.putU16(12, encryption)
        "MOBI".toByteArray().copyInto(record, 16)
        record.putU32(20, MOBI_HEADER)
        record.putU32(24, 2)
        record.putU32(28, encoding)
        record.putU32(36, version)
        for (at in 40 until 80 step 4) record.putU32(at, NONE)
        record.putU32(92, locale)
        record.putU32(108, firstResource)
        record.putU32(112, huffman)
        record.putU32(116, huffmanCount)
        record.putU32(128, if (exth.isEmpty()) 0 else 0x40)
        record.putU32(0xC0, flows)
        record.putU32(0xF0, extraFlags)
        record.putU32(0xF4, ncx)
        record.putU32(0xF8, fragments)
        record.putU32(0xFC, skeletons)
        val extra = exthOf(exth)
        val name = fullName.toByteArray(Charsets.UTF_8)
        record.putU32(84, record.size + extra.size)
        record.putU32(88, name.size)
        return record + extra + name + ByteArray(4 - name.size % 4)
    }

    private fun exthOf(records: List<Pair<Int, ByteArray>>): ByteArray {
        if (records.isEmpty()) return ByteArray(0)
        val out = ByteArrayOutputStream()
        for ((type, data) in records) {
            out.write(u32(type))
            out.write(u32(data.size + 8))
            out.write(data)
        }
        val body = out.toByteArray()
        val padding = (4 - body.size % 4) % 4
        return "EXTH".toByteArray() +
            u32(body.size + 12) +
            u32(records.size) +
            body +
            ByteArray(padding)
    }

    fun text(type: Int, value: String): Pair<Int, ByteArray> = type to value.toByteArray()

    fun number(type: Int, value: Int): Pair<Int, ByteArray> = type to u32(value)

    /**
     * [text] in records of 4096 bytes, each compressed by [compress] and followed by the trailing
     * entries [extraFlags] says follow it: a character split between records, then an entry for
     * each bit above.
     */
    fun textRecords(
        text: ByteArray,
        extraFlags: Int = 0,
        compress: (ByteArray) -> ByteArray = ::palmDoc,
    ): List<ByteArray> =
        text.toList().chunked(RECORD_SIZE).map { chunk ->
            val out = ByteArrayOutputStream()
            out.write(compress(chunk.toByteArray()))
            // A character split between records: its bytes, then how many there are.
            if (extraFlags and 1 != 0) out.write(byteArrayOf(0xE2.toByte(), 0x80.toByte(), 2))
            for (bit in 1..15) {
                // An entry of three bytes, then its size, counting itself, written backwards.
                if (extraFlags and (1 shl bit) != 0) out.write(byteArrayOf(9, 9, 9, 0x84.toByte()))
            }
            out.toByteArray()
        }

    /**
     * [text] compressed with PalmDOC's LZ77: copies of 3 to 10 bytes from up to 2047 back, a space
     * folded into the letter after it, and runs of bytes above 127 written as they are.
     */
    fun palmDoc(text: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < text.size) {
            val (distance, length) = longestCopy(text, i)
            val c = text[i].toInt() and 0xFF
            val next = text.getOrNull(i + 1)?.toInt()?.and(0xFF)
            when {
                length >= 3 -> {
                    val pair = 0x8000 or (distance shl 3) or (length - 3)
                    out.write(pair shr 8)
                    out.write(pair and 0xFF)
                    i += length
                }
                c == ' '.code && next != null && next in 0x40..0x7F -> {
                    out.write(next xor 0x80)
                    i += 2
                }
                c == 0 || c in 0x09..0x7F -> {
                    out.write(c)
                    i++
                }
                else -> {
                    val run = runOf(text, i)
                    out.write(run)
                    out.write(text, i, run)
                    i += run
                }
            }
        }
        return out.toByteArray()
    }

    /** How many bytes from [at], up to 8, are written as they are: one, and those above 127. */
    private fun runOf(text: ByteArray, at: Int): Int {
        var run = 1
        while (run < 8 && at + run < text.size && text[at + run].toInt() and 0xFF >= 0x80) run++
        return run
    }

    private fun longestCopy(text: ByteArray, at: Int): Pair<Int, Int> {
        var best = 0 to 0
        for (from in maxOf(0, at - 2047) until at) {
            var length = 0
            while (
                length < 10 && at + length < text.size && text[from + length] == text[at + length]
            ) {
                length++
            }
            if (length > best.second) best = (at - from) to length
        }
        return best
    }

    /** One of an index's tags: its number, how many values make one, and its control bits. */
    class Tag(val number: Int, val perEntry: Int, val mask: Int)

    /** An index's entry: its label, and the values of each tag it has. */
    class Entry(val label: String, val values: Map<Int, List<Int>>)

    /**
     * An index: its first record, which says how entries' tags are written, then a record of its
     * [entries], then a record of its [strings], if it has any.
     */
    fun index(
        tags: List<Tag>,
        entries: List<Entry>,
        strings: List<String> = emptyList(),
    ): List<ByteArray> {
        val tagx = ByteArrayOutputStream()
        for (tag in tags) {
            tagx.write(
                byteArrayOf(tag.number.toByte(), tag.perEntry.toByte(), tag.mask.toByte(), 0)
            )
        }
        tagx.write(byteArrayOf(0, 0, 0, 1))
        val main = indexHeader(records = 1, strings = if (strings.isEmpty()) 0 else 1)
        val table = "TAGX".toByteArray() + u32(12 + tagx.size()) + u32(1) + tagx.toByteArray()
        val records = mutableListOf(main + table, entryRecord(tags, entries))
        if (strings.isNotEmpty()) records += stringsRecord(strings)
        return records
    }

    /** Where each of [strings] starts in the record of strings an index's entries point at. */
    fun stringOffsets(strings: List<String>): List<Int> {
        var at = 0
        return strings.map { string ->
            val start = at
            val bytes = string.toByteArray()
            at += forward(bytes.size).size + bytes.size
            start
        }
    }

    private fun indexHeader(records: Int, strings: Int, table: Int = 0): ByteArray {
        val header = ByteArray(192)
        "INDX".toByteArray().copyInto(header)
        header.putU32(4, header.size)
        header.putU32(20, table)
        header.putU32(24, records)
        header.putU32(28, UTF8)
        header.putU32(52, strings)
        return header
    }

    private fun entryRecord(tags: List<Tag>, entries: List<Entry>): ByteArray {
        val body = ByteArrayOutputStream()
        val starts = mutableListOf<Int>()
        for (entry in entries) {
            starts += 192 + body.size()
            body.write(entry.label.length)
            body.write(entry.label.toByteArray(Charsets.ISO_8859_1))
            body.write(tagsOf(tags, entry))
        }
        while (body.size() % 4 != 0) body.write(0)
        val table = ByteArrayOutputStream()
        table.write("IDXT".toByteArray())
        starts.forEach { table.write(byteArrayOf((it shr 8).toByte(), it.toByte())) }
        // In an entries' record, the count of entries takes the place of the count of records.
        val header = indexHeader(records = entries.size, strings = 0, table = 192 + body.size())
        return header + body.toByteArray() + table.toByteArray()
    }

    /**
     * An entry's control byte, saying which tags it has and how many values each, then the counts
     * of bytes for those with too many to say so, then the values.
     */
    private fun tagsOf(tags: List<Tag>, entry: Entry): ByteArray {
        var control = 0
        val counts = ByteArrayOutputStream()
        val values = ByteArrayOutputStream()
        for (tag in tags) {
            val tagValues = entry.values[tag.number] ?: continue
            val written = tagValues.map(::forward)
            val bits = tagValues.size / tag.perEntry shl Integer.numberOfTrailingZeros(tag.mask)
            // All of a mask's bits, when it has more than one, mean a count of bytes follows.
            val counted = bits == tag.mask && Integer.bitCount(tag.mask) > 1
            if (bits and tag.mask.inv() == 0 && !counted) {
                control = control or bits
            } else {
                control = control or tag.mask
                counts.write(forward(written.sumOf { it.size }))
            }
            written.forEach(values::write)
        }
        return byteArrayOf(control.toByte()) + counts.toByteArray() + values.toByteArray()
    }

    private fun stringsRecord(strings: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        for (string in strings) {
            val bytes = string.toByteArray()
            out.write(forward(bytes.size))
            out.write(bytes)
        }
        return out.toByteArray()
    }

    /** [value] written forwards, 7 bits a byte, its last byte marked. */
    fun forward(value: Int): ByteArray {
        val groups = mutableListOf(value and 0x7F or 0x80)
        var rest = value ushr 7
        while (rest > 0) {
            groups.add(0, rest and 0x7F)
            rest = rest ushr 7
        }
        return groups.map { it.toByte() }.toByteArray()
    }

    /** An FDST record dividing a KF8 part's text into flows that end at each of [ends]. */
    fun flows(ends: List<Int>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("FDST".toByteArray())
        out.write(u32(12))
        out.write(u32(ends.size))
        var start = 0
        for (end in ends) {
            out.write(u32(start))
            out.write(u32(end))
            start = end
        }
        return out.toByteArray()
    }

    /** A KF8 font record: [font] compressed with zlib, its first bytes mixed with a key. */
    fun font(font: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(font)
        deflater.finish()
        val buffer = ByteArray(font.size + 64)
        val packed = buffer.copyOf(deflater.deflate(buffer))
        deflater.end()
        val key = byteArrayOf(0x5A, 0x13, 0x77, 0x01)
        for (i in 0 until minOf(1040, packed.size)) {
            packed[i] = (packed[i].toInt() xor key[i % key.size].toInt()).toByte()
        }
        val header = ByteArray(24)
        "FONT".toByteArray().copyInto(header)
        header.putU32(4, font.size)
        header.putU32(8, 3)
        header.putU32(12, header.size + key.size)
        header.putU32(16, key.size)
        header.putU32(20, header.size)
        return header + key + packed
    }

    /** [value] in KF8's base 32, with the digits 0-9 and A-V, as [digits] digits. */
    fun base32(value: Int, digits: Int): String =
        value.toString(32).uppercase().padStart(digits, '0')

    /**
     * A HUFF/CDIC dictionary of ten [phrases], whose codes are 1 to 9 bits long: one of each
     * length, and two of 9, so every run of bits is a code. As the format has it, the codes of a
     * length count down from the highest, and the HUFF record's first table, by the top byte, gives
     * a code's length when that byte settles it; the second gives each length's lowest code, and
     * the highest plus the first phrase's number. A phrase that isn't [literal] is codes itself.
     */
    class Dictionary(
        private val phrases: List<ByteArray>,
        private val literal: (Int) -> Boolean = { true },
    ) {
        private val lengths = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 9)
        private val codes = IntArray(lengths.size)
        private val lowest = IntArray(33)
        private val highest = IntArray(33)

        init {
            require(phrases.size == lengths.size)
            var top = 1
            var first = 0
            for (length in 1..32) {
                val count = lengths.count { it == length }
                for (k in 0 until count) codes[first + k] = top - k
                lowest[length] = maxOf(0, top - count + 1)
                highest[length] = maxOf(0, top + first)
                first += count
                top = maxOf(0, ((top - count) shl 1) + 1)
            }
        }

        /** The HUFF record: its header, then the table by top byte, then the table by length. */
        val huff: ByteArray
            get() {
                val out = ByteArrayOutputStream()
                out.write("HUFF".toByteArray())
                listOf(24, 24, 24 + 256 * 4, 0, 0).forEach { out.write(u32(it)) }
                for (top in 0 until 256) out.write(u32(entryFor(top)))
                for (length in 1..32) {
                    out.write(u32(lowest[length]))
                    out.write(u32(highest[length]))
                }
                return out.toByteArray()
            }

        private fun entryFor(top: Int): Int {
            val settled =
                lengths.indices.firstOrNull { i ->
                    lengths[i] <= 8 && top shr (8 - lengths[i]) == codes[i]
                }
            if (settled != null) {
                val length = lengths[settled]
                return (highest[length] shl 8) or 0x80 or length
            }
            val longer =
                lengths.indices.any { i -> lengths[i] > 8 && codes[i] shr (lengths[i] - 8) == top }
            // A length to start from, which the second table settles.
            return if (longer) 8 else 0
        }

        /** The CDIC records, eight phrases each: offsets to them, then each, its size first. */
        val cdics: List<ByteArray>
            get() =
                phrases.indices.chunked(8).map { numbers ->
                    val data = ByteArrayOutputStream()
                    val offsets = ByteArrayOutputStream()
                    for (i in numbers) {
                        val offset = numbers.size * 2 + data.size()
                        offsets.write(byteArrayOf((offset shr 8).toByte(), offset.toByte()))
                        val size = phrases[i].size or (if (literal(i)) 0x8000 else 0)
                        data.write(byteArrayOf((size shr 8).toByte(), size.toByte()))
                        data.write(phrases[i])
                    }
                    "CDIC".toByteArray() +
                        u32(16) +
                        u32(phrases.size) +
                        u32(3) +
                        offsets.toByteArray() +
                        data.toByteArray()
                }

        /** The phrases numbered [numbers] as codes, the last byte filled out with zeros. */
        fun encode(numbers: List<Int>): ByteArray {
            val bits = StringBuilder()
            for (i in numbers) bits.append(codes[i].toString(2).padStart(lengths[i], '0'))
            while (bits.length % 8 != 0) bits.append('0')
            return bits.chunked(8).map { it.toInt(2).toByte() }.toByteArray()
        }
    }

    fun u32(value: Int): ByteArray = ByteArray(4).apply { putU32(0, value) }

    fun ByteArray.putU16(at: Int, value: Int) {
        this[at] = (value shr 8).toByte()
        this[at + 1] = value.toByte()
    }

    fun ByteArray.putU32(at: Int, value: Int) {
        putU16(at, value ushr 16)
        putU16(at + 2, value and 0xFFFF)
    }
}
