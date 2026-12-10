package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.readFully
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.charset.Charset

/**
 * A Kindle book's file (MOBI, AZW or AZW3): a Palm database of records, read as the format's
 * documentation describes it. The first record holds the headers; the text, pictures, fonts and
 * indexes follow, each read only when it's asked for, so a big book's pictures stay on the disk. A
 * file made for older and newer Kindles alike holds an older MOBI part and, after it, a newer KF8
 * part, each with headers of its own.
 */
internal class KindleFile
private constructor(
    private val source: Source,
    /** Where each record starts, and where the file ends. */
    private val offsets: LongArray,
) : Closeable {
    val recordCount: Int
        get() = offsets.size - 1

    /** The headers of the file's first part: its older MOBI part, or its only one. */
    val first: KindleHeaders = headersAt(0)

    /** The newer KF8 part's headers, or null for a book made for older Kindles only. */
    val kf8: KindleHeaders? =
        if (first.version >= KF8_VERSION) first
        else first.exth.number(Exth.KF8_BOUNDARY)?.let(::kf8At)

    /** The bytes of the record at [index]. */
    fun record(index: Int): ByteArray = head(index, Int.MAX_VALUE)

    /** The first [size] bytes of the record at [index], or all of it if it's smaller. */
    fun head(index: Int, size: Int): ByteArray {
        if (index !in 0 until recordCount) throw IOException("There's no record $index")
        val length = (offsets[index + 1] - offsets[index]).coerceAtMost(size.toLong())
        if (length > MAX_RECORD) throw IOException("Record $index is too big to be real")
        val bytes = ByteArray(length.toInt())
        source.readFully(offsets[index], bytes)
        return bytes
    }

    /**
     * The record of [part]'s first picture or other file, which `kindle:embed` links and the cover
     * count from, or null if it has none.
     */
    fun firstResourceOf(part: KindleHeaders): Int? {
        val own = part.firstResource?.let { part.base + it }
        if (part.base == 0) return own?.takeIf { it < recordCount }
        // A KF8 part made with an older MOBI part may count from its own first record, or share
        // the older part's pictures, or not say: whichever holds a file is the one.
        val owns = own != null && own < recordCount && isResource(head(own, MAGIC))
        return if (owns) own else first.firstResource?.takeIf { it < recordCount }
    }

    override fun close() = source.close()

    private fun headersAt(index: Int): KindleHeaders = KindleHeaders.read(record(index), index)

    /** The KF8 part's headers at [boundary], or null if there's no KF8 part there to read. */
    private fun kf8At(boundary: Long): KindleHeaders? {
        if (boundary !in 1 until recordCount) return null
        val headers =
            try {
                headersAt(boundary.toInt())
            } catch (_: IOException) {
                // A damaged newer part: the older one is read instead.
                return null
            }
        return headers.takeIf { it.version >= KF8_VERSION }
    }

    companion object {
        /**
         * Opens [source], throwing an IOException if it isn't a Kindle book or its headers are
         * damaged.
         */
        fun open(source: File): KindleFile = open(FileSource(source))

        /**
         * Opens the book [source] reads, which it then owns, throwing an IOException if it isn't a
         * Kindle book or its headers are damaged.
         */
        fun open(source: Source): KindleFile {
            var opened: KindleFile? = null
            try {
                opened = KindleFile(source, offsetsOf(source))
                return opened
            } finally {
                // Whatever stopped it opening, the source is closed again.
                if (opened == null) source.close()
            }
        }

        /**
         * Whether [source] is a newer Kindle book locked to Amazon's apps: a KFX file, which holds
         * nothing readable without its key.
         */
        fun isLockedKfx(source: File): Boolean {
            val start = ByteArray(DRMION.size)
            val read = source.inputStream().use { it.read(start) }
            return read == start.size && start.contentEquals(DRMION)
        }

        private fun offsetsOf(source: Source): LongArray {
            val count = databaseHeaderOf(source).u16(RECORD_COUNT_AT)
            if (count == 0) throw IOException("A Kindle book without records")
            val list = ByteArray(count * RECORD_ENTRY)
            source.readFully(DATABASE_HEADER.toLong(), list)
            val offsets =
                LongArray(count + 1) { i ->
                    if (i == count) source.size else list.u32(i * RECORD_ENTRY)
                }
            if ((1..count).any { offsets[it] < offsets[it - 1] }) {
                throw IOException("A Kindle book's records are out of order")
            }
            return offsets
        }

        /** The Palm database's header, which names a Kindle book's type and counts its records. */
        private fun databaseHeaderOf(source: Source): ByteArray {
            if (source.size < DATABASE_HEADER) throw IOException("Too short to be a Kindle book")
            val header = ByteArray(DATABASE_HEADER)
            source.readFully(0, header)
            if (String(header, TYPE_AT, TYPE.length, Charsets.ISO_8859_1) != TYPE) {
                throw IOException("Not a Kindle book")
            }
            return header
        }

        /** Whether a record starting with [head] is a picture, a font or a book's resource list. */
        private fun isResource(head: ByteArray): Boolean =
            pictureMagic(head) || RESOURCE_MARKERS.any { head.startsWith(it) }

        private const val DATABASE_HEADER = 78
        private const val TYPE_AT = 60
        private const val TYPE = "BOOKMOBI"
        private const val RECORD_COUNT_AT = 76
        private const val RECORD_ENTRY = 8
        private const val MAX_RECORD = 64L * 1024 * 1024
        private const val MAGIC = 8
        private const val KF8_VERSION = 8
        private val DRMION = "êDRMIONî".toByteArray(Charsets.ISO_8859_1)
        private val RESOURCE_MARKERS =
            listOf("FONT", "RESC", "CRES", "kind").map { it.toByteArray(Charsets.ISO_8859_1) }
    }
}

/**
 * What a part's first record says: how its text is kept, what the book says about itself, and where
 * the part's other records are, counted from the file's start. Read from the PalmDOC header, the
 * MOBI header after it, and the EXTH records after that.
 */
internal class KindleHeaders(
    /** The record these headers are in: 0, or a KF8 part's first. */
    val base: Int,
    /** 1 for none, 2 for PalmDOC's, or 17480 for HUFF/CDIC. */
    val compression: Int,
    /** How long the text is, uncompressed. */
    val textLength: Long,
    /** How many records the text is in, after these headers. */
    val textRecords: Int,
    /** 0 if the text isn't locked with DRM. */
    val encryption: Int,
    val encoding: Charset,
    val version: Int,
    /** The book's title as the header has it. */
    val fullName: String,
    /** The language, as Windows numbers them, in the low byte, and the region above it. */
    val locale: Int,
    /** The first picture's or other file's record, counted from [base], or null. */
    val firstResource: Int?,
    /** The HUFF record and the CDIC records after it, for HUFF/CDIC compression. */
    val huffman: Int?,
    val huffmanCount: Int,
    /** Which trailing entries follow each text record's text. */
    val extraFlags: Int,
    /** The index of the contents, the newer parts' index of fragments, skeletons and flows. */
    val ncx: Int?,
    val fragments: Int?,
    val skeletons: Int?,
    val flows: Int?,
    val exth: Exth,
) {
    companion object {
        /** Reads the headers in [record], at [base]; throws an IOException if they're damaged. */
        fun read(record: ByteArray, base: Int): KindleHeaders =
            readingRecords("The headers are cut short") { parse(record, base) }

        private fun parse(record: ByteArray, base: Int): KindleHeaders {
            if (record.size < MOBI_AT + MIN_HEADER || !record.startsWith(MOBI, MOBI_AT)) {
                throw IOException("No MOBI header")
            }
            val length = record.u32(LENGTH_AT).toInt()
            val encoding = if (record.u32(ENCODING_AT) == UTF8) Charsets.UTF_8 else WINDOWS_1252
            val version = record.u32(VERSION_AT).toInt()
            val exth =
                if (record.u32(EXTH_FLAGS_AT) and EXTH_PRESENT != 0L) {
                    Exth.read(record, MOBI_AT + length, encoding)
                } else {
                    Exth(emptyMap(), encoding)
                }
            fun relative(at: Int, needs: Int = 0): Int? =
                if (length < needs || record.size < at + Int.SIZE_BYTES) null
                else record.u32(at).takeIf { it != NONE }?.let { base + it.toInt() }
            return KindleHeaders(
                base = base,
                compression = record.u16(0),
                textLength = record.u32(TEXT_LENGTH_AT),
                textRecords = record.u16(TEXT_RECORDS_AT),
                encryption = record.u16(ENCRYPTION_AT),
                encoding = encoding,
                version = version,
                fullName = fullNameOf(record, encoding),
                locale = record.u32(LOCALE_AT).toInt(),
                firstResource = record.u32(FIRST_RESOURCE_AT).takeIf { it != NONE }?.toInt(),
                huffman = relative(HUFFMAN_AT)?.takeIf { record.u32(HUFFMAN_AT) != 0L },
                huffmanCount = record.u32(HUFFMAN_COUNT_AT).toInt(),
                extraFlags = if (length >= EXTRA_FLAGS_NEED) record.u16(EXTRA_FLAGS_AT) else 0,
                ncx = relative(NCX_AT, NCX_NEED),
                fragments = if (version >= KF8) relative(FRAGMENTS_AT, KF8_NEED) else null,
                skeletons = if (version >= KF8) relative(SKELETONS_AT, KF8_NEED) else null,
                flows = if (version >= KF8) relative(FLOWS_AT, KF8_NEED) else null,
                exth = exth,
            )
        }

        private fun fullNameOf(record: ByteArray, encoding: Charset): String {
            val at = record.u32(FULL_NAME_AT).toInt()
            val size = record.u32(FULL_NAME_AT + 4).toInt()
            if (at <= 0 || size <= 0 || at + size > record.size) return ""
            return String(record, at, size, encoding).trim()
        }

        private const val MOBI_AT = 16
        private const val LENGTH_AT = 20
        private const val MIN_HEADER = 0x74
        private const val TEXT_LENGTH_AT = 4
        private const val TEXT_RECORDS_AT = 8
        private const val ENCRYPTION_AT = 12
        private const val ENCODING_AT = 28
        private const val VERSION_AT = 36
        private const val FULL_NAME_AT = 84
        private const val LOCALE_AT = 92
        private const val FIRST_RESOURCE_AT = 108
        private const val HUFFMAN_AT = 112
        private const val HUFFMAN_COUNT_AT = 116
        private const val EXTH_FLAGS_AT = 128
        private const val EXTH_PRESENT = 0x40L
        private const val FLOWS_AT = 0xC0
        private const val EXTRA_FLAGS_AT = 0xF2
        private const val EXTRA_FLAGS_NEED = 0xE4
        private const val NCX_AT = 0xF4
        private const val NCX_NEED = 0xE8
        private const val FRAGMENTS_AT = 0xF8
        private const val SKELETONS_AT = 0xFC
        private const val KF8_NEED = 0xF0
        private const val KF8 = 8
        private const val UTF8 = 65001L
        private const val NONE = 0xFFFFFFFFL
        private val MOBI = "MOBI".toByteArray(Charsets.ISO_8859_1)
    }
}

/** The EXTH records: what the book says about itself, each kind by its number. */
internal class Exth(private val records: Map<Int, List<ByteArray>>, private val encoding: Charset) {
    /** The first record of [type] as text, or null if there's none. */
    fun text(type: Int): String? = texts(type).firstOrNull()

    /** Every record of [type] as text, without blank ones. */
    fun texts(type: Int): List<String> =
        records[type].orEmpty().map { String(it, encoding).trim() }.filter { it.isNotEmpty() }

    /** The first record of [type] as a number, or null if there's none. */
    fun number(type: Int): Long? =
        records[type]?.firstOrNull()?.takeIf { it.size == Int.SIZE_BYTES }?.u32(0)

    companion object {
        fun read(record: ByteArray, at: Int, encoding: Charset): Exth {
            if (at + HEADER > record.size || !record.startsWith(EXTH, at)) {
                return Exth(emptyMap(), encoding)
            }
            var left = record.u32(at + COUNT_AT)
            val records = mutableMapOf<Int, MutableList<ByteArray>>()
            var position = at + HEADER
            while (left-- > 0 && position + ENTRY <= record.size) {
                val type = record.u32(position).toInt()
                val length = record.u32(position + 4).toInt()
                if (length < ENTRY || length > record.size - position) break
                records.getOrPut(type, ::mutableListOf) +=
                    record.copyOfRange(position + ENTRY, position + length)
                position += length
            }
            return Exth(records, encoding)
        }

        const val AUTHOR = 100
        const val PUBLISHER = 101
        const val DESCRIPTION = 103
        const val ISBN = 104
        const val DATE = 106
        const val ASIN = 113
        const val KF8_BOUNDARY = 121
        const val FIXED_LAYOUT = 122
        const val COVER = 201
        const val THUMBNAIL = 202
        const val UPDATED_TITLE = 503
        const val LANGUAGE = 524
        const val WRITING_MODE = 525
        const val PAGE_DIRECTION = 527

        private const val HEADER = 12
        private const val COUNT_AT = 8
        private const val ENTRY = 8
        private val EXTH = "EXTH".toByteArray(Charsets.ISO_8859_1)
    }
}

/**
 * What [read] reads from a book's records, or an IOException saying [damage] if a damaged book's
 * numbers lead it past a record's end, or to a range or a size that can't be.
 */
// Reading past a record's end is a damaged book's doing, and said as such.
@Suppress("TooGenericExceptionCaught")
internal inline fun <T> readingRecords(damage: String, read: () -> T): T =
    try {
        read()
    } catch (e: IndexOutOfBoundsException) {
        throw IOException(damage, e)
    } catch (e: IllegalArgumentException) {
        throw IOException(damage, e)
    } catch (e: NegativeArraySizeException) {
        throw IOException(damage, e)
    }

/** Whether [head] starts as a picture a book's pages can show, or a BMP. */
internal fun pictureMagic(head: ByteArray): Boolean = PICTURE_MAGIC.any { head.startsWith(it) }

internal fun ByteArray.startsWith(prefix: ByteArray, at: Int = 0): Boolean =
    at >= 0 && size >= at + prefix.size && prefix.indices.all { this[at + it] == prefix[it] }

/** The big-endian unsigned 16-bit number at [at]. */
internal fun ByteArray.u16(at: Int): Int =
    ((this[at].toInt() and BYTE) shl Byte.SIZE_BITS) or (this[at + 1].toInt() and BYTE)

/** The big-endian unsigned 32-bit number at [at]. */
internal fun ByteArray.u32(at: Int): Long =
    (u16(at).toLong() shl Short.SIZE_BITS) or u16(at + 2).toLong()

private const val BYTE = 0xFF
private val WINDOWS_1252: Charset = Charset.forName("windows-1252")
private val PICTURE_MAGIC =
    listOf("ÿØÿ", "\u0089PNG", "GIF8", "BM", "RIFF").map {
        it.toByteArray(Charsets.ISO_8859_1)
    }
