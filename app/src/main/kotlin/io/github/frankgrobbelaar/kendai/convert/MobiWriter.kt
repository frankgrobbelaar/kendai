package io.github.frankgrobbelaar.kendai.convert

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Writes a MOBI file, the Palm database every Kindle reads when a book is sideloaded: a header and
 * the list of its records, then record 0 (the PalmDOC and MOBI headers and the EXTH details), the
 * text in records of 4,096 bytes before compression, the indexes, the pictures and fonts, and the
 * FLIS, FCIS and end-of-file records. A MOBI 6 book's is written from the format's documentation on
 * the MobileRead wiki. A KF8 book ([Kf8Parts]) is a MOBI of version 8 with more: its text is flows,
 * which an FDST record divides, and it has indexes of its files' skeletons and fragments; those,
 * and the fields of its header the wiki doesn't give, are as real books have them.
 *
 * A text record ends with the multibyte entry the extra-data flags say each has: the bytes of the
 * character that carries over into the next record, as many as it has there, and their number.
 */
internal object MobiWriter {
    /**
     * What a KF8 book has that a MOBI 6 doesn't: where each flow of its text ends ([flowEnds]), and
     * the records of its indexes of fragments and skeletons.
     */
    class Kf8Parts(
        val flowEnds: List<Int>,
        val fragments: List<ByteArray>,
        val skeletons: List<ByteArray>,
    )

    /**
     * Writes the book [text], in UTF-8, with the records of its [contents] index, if it has one,
     * its [images] and [details] to [to], as a KF8 book if it has [kf8] parts, telling [progress]
     * how far it got. [seconds] is the time, as the Palm database's dates are.
     */
    fun write(
        text: ByteArray,
        contents: List<ByteArray>,
        images: MobiImages,
        details: EpubDetails,
        to: File,
        kf8: Kf8Parts? = null,
        seconds: Long = System.currentTimeMillis() / MILLIS,
        progress: (Float) -> Unit = {},
    ) {
        val textRecords = (text.size + RECORD_TEXT - 1) / RECORD_TEXT
        val pictures = images.count
        val indexes = kf8?.let { it.fragments + it.skeletons }.orEmpty() + contents
        val tail = if (kf8 != null) TAIL_RECORDS + 1 else TAIL_RECORDS
        val count = 1 + textRecords + indexes.size + pictures + tail
        if (count > MAX_RECORDS) throw ConvertException(ConvertFailure.TooBig)
        val layout = Layout(textRecords, indexes.size, contents.size, pictures, text.size, kf8)
        val recordZero = recordZero(details, images, layout)
        val offsets = LongArray(count)
        RandomAccessFile(to, "rw").use { file ->
            file.setLength(0)
            var at = (DATABASE_HEADER + count * LIST_ENTRY + GAP).toLong()
            file.seek(at)
            var index = 0
            fun record(bytes: ByteArray) {
                offsets[index++] = at
                file.write(bytes)
                at += bytes.size
            }
            record(recordZero)
            for (i in 0 until textRecords) {
                record(textRecord(text, i))
                progress((i + 1f) / textRecords * TEXT_SHARE)
            }
            indexes.forEach(::record)
            for (i in 0 until pictures) {
                // Read back one at a time, so only one is in memory.
                record(images.bytesOf(i))
                progress(TEXT_SHARE + (1 - TEXT_SHARE) * (i + 1f) / pictures)
            }
            kf8?.let { record(fdst(it.flowEnds)) }
            record(FLIS)
            record(fcis(text.size, kf8 != null))
            record(END_OF_FILE)
            check(index == count)
            file.seek(0)
            file.write(databaseHeader(details.title, offsets, seconds))
        }
    }

    /** Where the records are, and how many: what record 0 says about the rest. */
    private class Layout(
        val textRecords: Int,
        indexRecords: Int,
        contentsRecords: Int,
        val pictures: Int,
        val textLength: Int,
        val kf8: Kf8Parts?,
    ) {
        val firstNonText = textRecords + 1
        val firstPicture = firstNonText + indexRecords
        val fdst = firstPicture + pictures
        val flis = if (kf8 != null) fdst + 1 else fdst
        val fcis = flis + 1

        /** The contents' index, the last before the pictures, or none. */
        val contents = if (contentsRecords > 0) firstPicture - contentsRecords else NONE

        /** The last picture's record, or the last text record's if there are none. */
        val lastContent = if (pictures > 0) firstPicture + pictures - 1 else textRecords

        /** A KF8 book's index of fragments, which comes first, and of skeletons. */
        val fragments = firstNonText
        val skeletons = firstNonText + (kf8?.fragments?.size ?: 0)
    }

    /** The Palm database's header, with the list of where each of the [offsets] record starts. */
    private fun databaseHeader(title: String, offsets: LongArray, seconds: Long): ByteArray =
        build {
            val name = ByteArray(NAME_SIZE)
            safeName(title).toByteArray().copyInto(name)
            write(name)
            writeShort(0)
            writeShort(0)
            writeInt(seconds.toInt())
            writeInt(seconds.toInt())
            repeat(BACKUP_TO_SORT) { writeInt(0) }
            writeBytes("BOOKMOBI")
            writeInt(offsets.size)
            writeInt(0)
            writeShort(offsets.size)
            offsets.forEachIndexed { i, offset ->
                writeInt(offset.toInt())
                // Attributes none, then the record's id, which is its number.
                writeInt(i)
            }
            writeShort(0)
        }

    /** [title] as a database name: letters, digits and a few marks, 31 bytes at most. */
    private fun safeName(title: String): String =
        title
            .map { if (it.code in ASCII_PRINTABLE && it != '/') it else '_' }
            .joinToString("")
            .take(NAME_SIZE - 1)
            .ifEmpty { "Book" }

    /** Record 0: the PalmDOC header, the MOBI header, the EXTH records and the title. */
    private fun recordZero(details: EpubDetails, images: MobiImages, layout: Layout): ByteArray {
        val kf8 = layout.kf8 != null
        val exth = exth(details, images, kf8)
        val name = details.title.toByteArray()
        val version = if (kf8) KF8_VERSION else VERSION
        val headers = if (kf8) KF8_RECORD_ZERO_HEADERS else RECORD_ZERO_HEADERS
        return build {
            // PalmDOC header.
            writeShort(PALMDOC)
            writeShort(0)
            writeInt(layout.textLength)
            writeShort(layout.textRecords)
            writeShort(RECORD_TEXT)
            writeInt(0)
            // MOBI header, from byte 16.
            writeBytes("MOBI")
            writeInt(headers - PALMDOC_HEADER)
            writeInt(BOOK_TYPE)
            writeInt(UTF_8)
            writeInt(details.title.hashCode() xor layout.textLength)
            writeInt(version)
            repeat(INDEXES) { writeInt(NONE) }
            writeInt(layout.firstNonText)
            writeInt(headers + exth.size)
            writeInt(name.size)
            writeInt(localeOf(details.language))
            repeat(INPUT_OUTPUT_LANGUAGES) { writeInt(0) }
            writeInt(version)
            writeInt(if (layout.pictures > 0) layout.firstPicture else NONE)
            repeat(HUFFMAN_FIELDS) { writeInt(0) }
            writeInt(EXTH_PRESENT)
            write(ByteArray(UNKNOWN_BEFORE_DRM))
            writeInt(NONE)
            writeInt(NONE)
            write(ByteArray(DRM_FIELDS))
            writePlaces(layout)
            check(size() == headers)
            write(exth)
            write(name)
            // At least two zero bytes after the title, and the record a whole number of words.
            write(ByteArray(PADDING + (WORD - (size() + PADDING) % WORD) % WORD))
        }
    }

    /** The rest of the MOBI header: where the content, the FCIS and FLIS, and the indexes are. */
    private fun DataOutputStream.writePlaces(layout: Layout) {
        val kf8 = layout.kf8
        if (kf8 != null) {
            // Where MOBI 6 says which records hold the content, KF8 says where its FDST is.
            writeInt(layout.fdst)
            writeInt(kf8.flowEnds.size)
        } else {
            writeShort(1)
            writeShort(layout.lastContent)
            writeInt(1)
        }
        writeInt(layout.fcis)
        writeInt(1)
        writeInt(layout.flis)
        writeInt(1)
        writeLong(0)
        writeInt(NONE)
        writeInt(0)
        writeInt(NONE)
        writeInt(NONE)
        writeShort(0)
        writeShort(MULTIBYTE_ENTRY)
        writeInt(layout.contents)
        if (kf8 != null) {
            writeInt(layout.fragments)
            writeInt(layout.skeletons)
            // No DATP record and no guide; then what real books have.
            writeInt(NONE)
            writeInt(NONE)
            writeInt(NONE)
            writeInt(0)
            writeInt(NONE)
            writeInt(0)
        }
    }

    /**
     * The Windows language number for [language], a tag such as "en" or "pt-BR", for the common
     * languages; 0 for any other. The region isn't written, as the EXTH language says it.
     */
    private fun localeOf(language: String): Int =
        LOCALES[language.substringBefore('-').substringBefore('_').lowercase()] ?: 0

    /**
     * The EXTH records: what the book says about itself; a KF8 book also how many resources it has
     * and the address of its cover.
     */
    private fun exth(details: EpubDetails, images: MobiImages, kf8: Boolean): ByteArray {
        val records = mutableListOf<Pair<Int, ByteArray>>()
        fun text(type: Int, value: String) {
            if (value.isNotBlank()) records += type to value.trim().toByteArray()
        }
        fun number(type: Int, value: Int?) {
            value?.let { records += type to build { writeInt(it) } }
        }
        details.authors.forEach { text(AUTHOR, it) }
        text(PUBLISHER, details.publisher)
        text(DESCRIPTION, details.description.take(MAX_DESCRIPTION))
        text(ISBN, details.isbn)
        text(DATE, details.date)
        number(COVER, images.cover)
        number(THUMBNAIL, images.thumbnail)
        if (kf8) {
            images.cover?.let { text(COVER_ADDRESS, Kf8Address.embed(it + 1)) }
            number(RESOURCES, images.count)
            details.fixed?.let { pages ->
                text(FIXED_LAYOUT, "true")
                text(ORIENTATION_LOCK, pages.orientation)
                text(ORIGINAL_RESOLUTION, pages.resolution)
            }
        }
        text(TITLE, details.title)
        text(LANGUAGE, details.language)
        if (details.rightToLeft) text(DIRECTION, "rtl")
        val size = EXTH_HEADER + records.sumOf { RECORD_HEADER + it.second.size }
        return build {
            writeBytes("EXTH")
            // The length the wiki gives: the records, without the padding after them.
            writeInt(size)
            writeInt(records.size)
            for ((type, data) in records) {
                writeInt(type)
                writeInt(RECORD_HEADER + data.size)
                write(data)
            }
            write(ByteArray((WORD - size % WORD) % WORD))
        }
    }

    /**
     * The text record at [index]: its bytes compressed, then the entry for the extra-data flag, the
     * bytes the last character has in the next record and how many there are.
     */
    private fun textRecord(text: ByteArray, index: Int): ByteArray {
        val start = index * RECORD_TEXT
        val end = minOf(start + RECORD_TEXT, text.size)
        var carried = 0
        while (
            carried < MAX_CARRIED &&
                end + carried < text.size &&
                isContinuation(text[end + carried])
        ) {
            carried++
        }
        val packed = PalmDocPacker.pack(text.copyOfRange(start, end))
        return packed + text.copyOfRange(end, end + carried) + byteArrayOf(carried.toByte())
    }

    private fun isContinuation(byte: Byte) = byte.toInt() and CONTINUATION_MASK == CONTINUATION

    /** The FCIS record, a KF8 book's with the fields real ones have. */
    private fun fcis(textLength: Int, kf8: Boolean): ByteArray = build {
        writeBytes("FCIS")
        writeInt(FCIS_HEADER)
        writeInt(FCIS_FIELDS)
        writeInt(if (kf8) 2 else 1)
        writeInt(0)
        writeInt(textLength)
        writeInt(0)
        if (kf8) {
            writeInt(KF8_FCIS_SIZE)
            writeInt(0)
            writeInt(KF8_FCIS_SIZE)
        } else {
            writeInt(FCIS_SIZE)
        }
        writeInt(FCIS_FLAGS)
        writeShort(1)
        writeShort(1)
        writeInt(0)
    }

    /** The FDST record: where each of a KF8 book's flows starts and ends in its text. */
    private fun fdst(ends: List<Int>): ByteArray = build {
        writeBytes("FDST")
        writeInt(FDST_TABLE)
        writeInt(ends.size)
        var start = 0
        for (end in ends) {
            writeInt(start)
            writeInt(end)
            start = end
        }
    }

    private fun build(write: DataOutputStream.() -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).write()
        return bytes.toByteArray()
    }

    private val FLIS = build {
        writeBytes("FLIS")
        writeInt(FLIS_HEADER)
        writeShort(FLIS_VERSION)
        writeShort(0)
        writeInt(0)
        writeInt(NONE)
        writeShort(1)
        writeShort(FLIS_COUNT)
        writeInt(FLIS_COUNT)
        writeInt(1)
        writeInt(NONE)
    }
    private val END_OF_FILE = byteArrayOf(0xE9.toByte(), 0x8E.toByte(), 0x0D, 0x0A)

    private const val MILLIS = 1000L
    private val LOCALES =
        mapOf(
            "ar" to 1,
            "bg" to 2,
            "zh" to 4,
            "cs" to 5,
            "da" to 6,
            "de" to 7,
            "el" to 8,
            "en" to 9,
            "es" to 10,
            "fi" to 11,
            "fr" to 12,
            "he" to 13,
            "hu" to 14,
            "is" to 15,
            "it" to 16,
            "ja" to 17,
            "ko" to 18,
            "nl" to 19,
            "no" to 20,
            "nb" to 20,
            "pl" to 21,
            "pt" to 22,
            "ro" to 24,
            "ru" to 25,
            "hr" to 26,
            "sk" to 27,
            "sv" to 29,
            "th" to 30,
            "tr" to 31,
            "uk" to 34,
        )
    private const val RECORD_TEXT = 4096
    private const val DATABASE_HEADER = 78
    private const val LIST_ENTRY = 8
    private const val GAP = 2
    private const val NAME_SIZE = 32
    private const val BACKUP_TO_SORT = 4
    private val ASCII_PRINTABLE = 0x20..0x7E
    private const val MAX_RECORDS = 0xFFFF
    private const val TAIL_RECORDS = 3
    private const val TEXT_SHARE = 0.7f
    private const val PALMDOC = 2
    private const val PALMDOC_HEADER = 16
    private const val RECORD_ZERO_HEADERS = PALMDOC_HEADER + 232
    private const val KF8_RECORD_ZERO_HEADERS = PALMDOC_HEADER + 264
    private const val KF8_VERSION = 8
    private const val BOOK_TYPE = 2
    private const val UTF_8 = 65001
    private const val VERSION = 6
    private const val NONE = -1
    private const val INDEXES = 10
    private const val INPUT_OUTPUT_LANGUAGES = 2
    private const val HUFFMAN_FIELDS = 4
    private const val EXTH_PRESENT = 0x50
    private const val UNKNOWN_BEFORE_DRM = 32
    private const val DRM_FIELDS = 20
    private const val MULTIBYTE_ENTRY = 1
    private const val WORD = 4
    private const val PADDING = 2
    private const val MAX_CARRIED = 3
    private const val CONTINUATION_MASK = 0xC0
    private const val CONTINUATION = 0x80
    private const val EXTH_HEADER = 12
    private const val RECORD_HEADER = 8
    private const val MAX_DESCRIPTION = 4000
    private const val AUTHOR = 100
    private const val PUBLISHER = 101
    private const val DESCRIPTION = 103
    private const val ISBN = 104
    private const val DATE = 106
    private const val COVER = 201
    private const val THUMBNAIL = 202
    private const val RESOURCES = 125
    private const val FIXED_LAYOUT = 122
    private const val ORIENTATION_LOCK = 124
    private const val ORIGINAL_RESOLUTION = 126
    private const val COVER_ADDRESS = 129
    private const val TITLE = 503
    private const val LANGUAGE = 524
    private const val DIRECTION = 527
    private const val FCIS_HEADER = 0x14
    private const val FCIS_FIELDS = 0x10
    private const val FCIS_SIZE = 0x20
    private const val KF8_FCIS_SIZE = 0x28
    private const val FDST_TABLE = 12
    private const val FCIS_FLAGS = 8
    private const val FLIS_HEADER = 8
    private const val FLIS_VERSION = 0x41
    private const val FLIS_COUNT = 3
}
