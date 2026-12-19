package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.KindleFile
import io.github.frankgrobbelaar.kendai.library.KindleHeaders
import io.github.frankgrobbelaar.kendai.library.readingRecords
import io.github.frankgrobbelaar.kendai.library.startsWith
import io.github.frankgrobbelaar.kendai.library.u16
import io.github.frankgrobbelaar.kendai.library.u32
import java.io.IOException

/**
 * A Kindle book's text, as its part's records hold it: compressed record by record, with PalmDOC's
 * LZ77 or with HUFF/CDIC's Huffman codes for phrases, each record ending in trailing entries that
 * aren't text. Written from the format's documentation.
 */
internal object KindleText {
    /** [part]'s text, uncompressed, in its own encoding, telling [progress] how far it got. */
    fun read(kindle: KindleFile, part: KindleHeaders, progress: (Float) -> Unit = {}): ByteArray {
        val unpack: (ByteArray) -> ByteArray =
            when (part.compression) {
                NONE -> { record ->
                    record
                }
                PALMDOC -> PalmDoc::unpack
                HUFF_CDIC -> HuffCdic.of(kindle, part)::unpack
                else -> throw IOException("Compressed in a way kendai doesn't know")
            }
        // Room for the text the headers say there is, as far as the records there are can hold:
        // a damaged book's headers can claim anything.
        val records = (kindle.recordCount - part.base - 1).coerceIn(0, part.textRecords)
        val text =
            Bytes(
                minOf(part.textLength.coerceIn(0, MAX_TEXT.toLong()), records * RECORD_TEXT).toInt()
            )
        for (i in 1..part.textRecords) {
            val record = kindle.record(part.base + i)
            text.add(unpack(withoutTrailingEntries(record, part.extraFlags)))
            if (text.size > MAX_TEXT) throw IOException("More text than a book holds")
            progress(i.toFloat() / part.textRecords)
        }
        return text.toByteArray()
    }

    /**
     * [record] without the entries [flags] says follow its text: from the end, each entry's size
     * ends it, as a number written backwards, counting itself. The first entry, the bytes of a
     * character the text record splits, sits right after the text, and its size is in its last
     * byte's lowest two bits.
     */
    internal fun withoutTrailingEntries(record: ByteArray, flags: Int): ByteArray {
        var end = record.size
        for (bit in TRAILING_BITS downTo 1) {
            if (flags and (1 shl bit) != 0) end -= backwardNumber(record, end)
        }
        if (flags and MULTIBYTE != 0 && end > 0) {
            end -= (record[end - 1].toInt() and MULTIBYTE_SIZE) + 1
        }
        if (end < 0) throw IOException("A text record is damaged")
        return if (end == record.size) record else record.copyOf(end)
    }

    /** The number written backwards just before [end]: 7 bits a byte, the first byte marked. */
    private fun backwardNumber(bytes: ByteArray, end: Int): Int {
        var value = 0
        var shift = 0
        var at = end - 1
        while (at >= 0 && shift < MAX_SHIFT) {
            val byte = bytes[at].toInt() and BYTE
            value = value or ((byte and SEVEN_BITS) shl shift)
            shift += SEVEN
            if (byte and HIGH_BIT != 0) break
            at--
        }
        return value
    }

    private const val NONE = 1
    private const val PALMDOC = 2
    private const val HUFF_CDIC = 17480
    private const val MAX_TEXT = 256 * 1024 * 1024

    /** How much text a record holds, uncompressed, at most, as books are made. */
    private const val RECORD_TEXT = 4096L
    private const val TRAILING_BITS = 15
    private const val MULTIBYTE = 1
    private const val MULTIBYTE_SIZE = 3
    private const val MAX_SHIFT = 28
    private const val SEVEN = 7
    private const val SEVEN_BITS = 0x7F
    private const val HIGH_BIT = 0x80
}

/** PalmDOC's compression: LZ77 with copies of up to ten bytes, and a space folded into a letter. */
internal object PalmDoc {
    fun unpack(data: ByteArray): ByteArray {
        val out = Bytes(data.size * 2)
        var at = 0
        while (at < data.size) {
            val c = data[at++].toInt() and BYTE
            when {
                c == 0 || c in LITERAL -> out.add(c)
                c in COPY -> repeat(c) { if (at < data.size) out.add(data[at++].toInt()) }
                c in BACK -> {
                    if (at >= data.size) break
                    val pair = (c shl Byte.SIZE_BITS) or (data[at++].toInt() and BYTE)
                    val distance = (pair shr LENGTH_BITS) and DISTANCE_MASK
                    if (distance == 0 || distance > out.size) {
                        throw IOException("A text record points before its start")
                    }
                    repeat((pair and LENGTH_MASK) + MIN_LENGTH) {
                        out.add(out[out.size - distance])
                    }
                }
                else -> {
                    out.add(' '.code)
                    out.add(c xor HIGH_BIT)
                }
            }
        }
        return out.toByteArray()
    }

    private val LITERAL = 0x09..0x7F
    private val COPY = 0x01..0x08
    private val BACK = 0x80..0xBF
    private const val LENGTH_BITS = 3
    private const val LENGTH_MASK = 0x07
    private const val DISTANCE_MASK = 0x7FF
    private const val MIN_LENGTH = 3
    private const val HIGH_BIT = 0x80
}

/**
 * HUFF/CDIC compression: the text is Huffman codes, each standing for a phrase in the CDIC records'
 * dictionary, and a phrase may itself be compressed the same way. The HUFF record's two tables turn
 * the next 32 bits into a code's length and the phrase it stands for: the first, by the top byte,
 * gives the length or the shortest it can be; the second gives each length's lowest and highest
 * codes.
 */
internal class HuffCdic
private constructor(
    private val lengths: IntArray,
    private val terminal: BooleanArray,
    private val highest: LongArray,
    private val lowestOf: LongArray,
    private val highestOf: LongArray,
    private val phrases: Array<ByteArray>,
    private val unpacked: BooleanArray,
) {
    private val unpacking = BooleanArray(phrases.size)

    fun unpack(data: ByteArray): ByteArray = unpack(data, depth = 0)

    private fun unpack(data: ByteArray, depth: Int): ByteArray {
        if (depth > MAX_DEPTH) throw IOException("A phrase nests too deep")
        val out = Bytes(data.size * 4)
        val bits = data.copyOf(data.size + PADDING)
        var left = data.size.toLong() * Byte.SIZE_BITS
        var at = 0
        var window = bits.u64(at)
        var ahead = WORD
        while (true) {
            if (ahead <= 0) {
                at += WORD_BYTES
                window = bits.u64(at)
                ahead += WORD
            }
            val code = (window ushr ahead) and WORD_MASK
            val top = (code ushr TOP_SHIFT).toInt()
            var length = lengths[top]
            if (length == 0) throw IOException("A code that isn't in the table")
            var max = highest[top]
            if (!terminal[top]) {
                while (length < WORD && code < lowestOf[length]) length++
                max = highestOf[length]
            }
            ahead -= length
            left -= length
            if (left < 0) break
            val index = ((max - code) ushr (WORD - length)).toInt()
            out.add(phrase(index, depth))
        }
        return out.toByteArray()
    }

    /** The phrase at [index], uncompressed the first time it's needed. */
    private fun phrase(index: Int, depth: Int): ByteArray {
        if (index !in phrases.indices) throw IOException("A code past the dictionary's end")
        if (!unpacked[index]) {
            if (unpacking[index]) throw IOException("A phrase made of itself")
            unpacking[index] = true
            phrases[index] = unpack(phrases[index], depth + 1)
            unpacked[index] = true
            unpacking[index] = false
        }
        return phrases[index]
    }

    companion object {
        /** The dictionary [part]'s HUFF record and the CDIC records after it hold. */
        fun of(kindle: KindleFile, part: KindleHeaders): HuffCdic {
            val at = part.huffman ?: throw IOException("No HUFF record")
            return readingRecords("The dictionary is damaged") {
                read(kindle.record(at), (1 until part.huffmanCount).map { kindle.record(at + it) })
            }
        }

        internal fun read(huff: ByteArray, dictionaries: List<ByteArray>): HuffCdic {
            if (!huff.startsWith(HUFF)) throw IOException("Not a HUFF record")
            val cache = huff.u32(CACHE_AT).toInt()
            val base = huff.u32(BASE_AT).toInt()
            val lengths = IntArray(CACHE_SIZE)
            val terminal = BooleanArray(CACHE_SIZE)
            val highest = LongArray(CACHE_SIZE)
            for (i in 0 until CACHE_SIZE) {
                val entry = huff.u32(cache + i * WORD_BYTES)
                val length = (entry and LENGTH_MASK).toInt()
                lengths[i] = length
                terminal[i] = entry and TERMINAL != 0L
                highest[i] = (((entry ushr Byte.SIZE_BITS) + 1) shl (WORD - length)) - 1
            }
            val lowestOf = LongArray(WORD + 1)
            val highestOf = LongArray(WORD + 1)
            for (length in 1..WORD) {
                val at = base + (length - 1) * 2 * WORD_BYTES
                lowestOf[length] = huff.u32(at) shl (WORD - length)
                highestOf[length] = ((huff.u32(at + WORD_BYTES) + 1) shl (WORD - length)) - 1
            }
            val phrases = mutableListOf<ByteArray>()
            val literal = mutableListOf<Boolean>()
            for (dictionary in dictionaries) {
                if (!dictionary.startsWith(CDIC)) throw IOException("Not a CDIC record")
                val header = dictionary.u32(4).toInt()
                val total = dictionary.u32(PHRASES_AT).toInt()
                val bits = dictionary.u32(BITS_AT).toInt()
                val count = minOf(1 shl bits.coerceIn(0, MAX_BITS), total - phrases.size)
                for (i in 0 until count) {
                    val at = header + dictionary.u16(header + i * 2)
                    val word = dictionary.u16(at)
                    val length = word and PHRASE_LENGTH
                    phrases += dictionary.copyOfRange(at + 2, at + 2 + length)
                    literal += word and PHRASE_LITERAL != 0
                }
            }
            return HuffCdic(
                lengths,
                terminal,
                highest,
                lowestOf,
                highestOf,
                phrases.toTypedArray(),
                literal.toBooleanArray(),
            )
        }

        private const val CACHE_AT = 8
        private const val BASE_AT = 12
        private const val CACHE_SIZE = 256
        private const val LENGTH_MASK = 0x1FL
        private const val TERMINAL = 0x80L
        private const val PHRASES_AT = 8
        private const val BITS_AT = 12
        private const val MAX_BITS = 16
        private const val PHRASE_LENGTH = 0x7FFF
        private const val PHRASE_LITERAL = 0x8000
        private const val WORD = 32
        private const val WORD_BYTES = 4
        private const val WORD_MASK = 0xFFFFFFFFL
        private const val TOP_SHIFT = 24
        private const val PADDING = 16
        private const val MAX_DEPTH = 32
        private val HUFF = "HUFF".toByteArray(Charsets.ISO_8859_1)
        private val CDIC = "CDIC".toByteArray(Charsets.ISO_8859_1)
    }
}

/** A growing array of bytes, which a copy can read back from as it's written. */
internal class Bytes(capacity: Int) {
    private var bytes = ByteArray(capacity.coerceAtLeast(MIN_CAPACITY))
    var size = 0
        private set

    operator fun get(index: Int): Int = bytes[index].toInt()

    fun add(byte: Int) {
        if (size == bytes.size) bytes = bytes.copyOf(bytes.size * 2)
        bytes[size++] = byte.toByte()
    }

    fun add(more: ByteArray) {
        if (size + more.size > bytes.size) {
            bytes = bytes.copyOf(maxOf(bytes.size * 2, size + more.size))
        }
        more.copyInto(bytes, size)
        size += more.size
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)

    /** Forgets what's been added, keeping the room. */
    fun clear() {
        size = 0
    }

    private companion object {
        const val MIN_CAPACITY = 16
    }
}

/** The big-endian 64-bit number at [at]. */
private fun ByteArray.u64(at: Int): Long = (u32(at) shl Int.SIZE_BITS) or u32(at + Int.SIZE_BYTES)

private const val BYTE = 0xFF
