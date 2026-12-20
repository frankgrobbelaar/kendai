package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.Exth
import io.github.frankgrobbelaar.kendai.library.KindleFile
import io.github.frankgrobbelaar.kendai.library.KindleHeaders
import io.github.frankgrobbelaar.kendai.library.readingRecords
import io.github.frankgrobbelaar.kendai.library.startsWith
import io.github.frankgrobbelaar.kendai.library.u32
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * What a Kindle book's headers say about it, as the EPUB says it: the EXTH records' title, authors,
 * language and the rest, and a way of laying out its pages. Its own id if it has one, else one made
 * from its [text], so the same book keeps one.
 */
internal fun kindleDetailsOf(
    part: KindleHeaders,
    fallbackTitle: String,
    text: ByteArray,
): WebDetails {
    val exth = part.exth
    return WebDetails(
        title = exth.text(Exth.UPDATED_TITLE) ?: part.fullName.ifBlank { null } ?: fallbackTitle,
        identifier = identifierOf(exth, text),
        language = exth.text(Exth.LANGUAGE) ?: languageOf(part.locale),
        authors = exth.texts(Exth.AUTHOR),
        description = exth.text(Exth.DESCRIPTION).orEmpty(),
        publisher = exth.text(Exth.PUBLISHER).orEmpty(),
        date = exth.text(Exth.DATE).orEmpty(),
        fixedLayout = exth.text(Exth.FIXED_LAYOUT).equals("true", ignoreCase = true),
        rightToLeft =
            exth.text(Exth.PAGE_DIRECTION)?.equals("rtl", ignoreCase = true)
                ?: exth.text(Exth.WRITING_MODE).equals("vertical-rl", ignoreCase = true),
    )
}

private fun identifierOf(exth: Exth, text: ByteArray): String {
    exth.text(Exth.ISBN)?.let {
        return "urn:isbn:$it"
    }
    val asin = exth.text(Exth.ASIN)
    return when {
        asin == null -> {
            val digest = MessageDigest.getInstance("SHA-1").digest(text)
            "urn:uuid:${UUID.nameUUIDFromBytes(digest)}"
        }
        // Calibre keeps its own id for a book where Amazon keeps the ASIN.
        UUID_SHAPE.matches(asin) -> "urn:uuid:$asin"
        else -> "urn:asin:$asin"
    }
}

/** The language a Windows locale number names, by its low byte, or "und" for one not known. */
private fun languageOf(locale: Int): String = LANGUAGES[locale and PRIMARY_LANGUAGE] ?: "und"

/**
 * The pictures and fonts a Kindle book's records hold, from its [first] resource's record on, each
 * given a name in the EPUB the first time it's asked for, by its record, so the same book's files
 * keep their names. A picture's bytes stay on the disk until the EPUB is packed.
 */
internal class KindleResources(private val kindle: KindleFile, private val first: Int?) {
    private val byRecord = linkedMapOf<Int, Resource?>()

    /** Every file asked for that the EPUB can hold, in the order they were first asked for. */
    val all: List<Resource>
        get() = byRecord.values.filterNotNull()

    /** The file a book's link numbers [number], counting from 1, or null if there's none. */
    fun numbered(number: Int): Resource? = first?.let { at(it + number - 1) }

    /** The file [offset] records after the first, as the cover is given, or null. */
    fun offset(offset: Long): Resource? =
        first
            ?.let { first -> (first + offset).takeIf { it < kindle.recordCount } }
            ?.let { at(it.toInt()) }

    private fun at(record: Int): Resource? =
        byRecord.getOrPut(record) {
            if (record in 0 until kindle.recordCount) load(record) else null
        }

    private fun load(record: Int): Resource? {
        val head = kindle.head(record, MAGIC)
        pictureTypeOf(head)?.let { type ->
            return Resource("images/image-${number(record)}.${extensionOf(type)}", type) {
                kindle.record(record)
            }
        }
        return if (head.startsWith(FONT)) fontAt(record) else null
    }

    /** The font in the record at [record], or null if it can't be read. */
    private fun fontAt(record: Int): Resource? {
        val bytes =
            try {
                KindleFont.decode(kindle.record(record))
            } catch (_: IOException) {
                // A font that can't be read is left out: the text shows in another font.
                return null
            }
        val (type, extension) =
            when {
                bytes.startsWith(OTTO) -> "font/otf" to "otf"
                bytes.startsWith(WOFF) -> "font/woff" to "woff"
                bytes.startsWith(WOFF2) -> "font/woff2" to "woff2"
                else -> "font/ttf" to "ttf"
            }
        return Resource("fonts/font-${number(record)}.$extension", type, bytes)
    }

    private fun number(record: Int) = record.toString().padStart(DIGITS, '0')

    private companion object {
        const val MAGIC = 16
        const val DIGITS = 5
        val FONT = "FONT".toByteArray(Charsets.ISO_8859_1)
        val OTTO = "OTTO".toByteArray(Charsets.ISO_8859_1)
        val WOFF = "wOFF".toByteArray(Charsets.ISO_8859_1)
        val WOFF2 = "wOF2".toByteArray(Charsets.ISO_8859_1)
    }
}

/**
 * A KF8 font record: a header, then the font, compressed with zlib and, to keep it from being
 * lifted, with its first bytes mixed with a key the header points at. Kendai writes them compressed
 * and not mixed, which the header's flags say.
 */
internal object KindleFont {
    /** [font] as a font record: the header, then the font compressed with zlib. */
    fun encode(font: ByteArray): ByteArray {
        val deflater = Deflater()
        val packed = ByteArrayOutputStream()
        try {
            deflater.setInput(font)
            deflater.finish()
            val buffer = ByteArray(BUFFER)
            while (!deflater.finished()) packed.write(buffer, 0, deflater.deflate(buffer))
        } finally {
            deflater.end()
        }
        val header =
            ByteBuffer.allocate(HEADER)
                .put(MAGIC)
                .putInt(font.size)
                .putInt(ZLIB.toInt())
                .putInt(HEADER)
                // No key, as nothing's mixed.
                .putInt(0)
                .putInt(0)
                .array()
        return header + packed.toByteArray()
    }

    /** Whether [bytes] are a TrueType or OpenType font, the kinds a Kindle shows. */
    fun isKindleFont(bytes: ByteArray): Boolean = KINDLE_FONTS.any { bytes.startsWith(it) }

    fun decode(record: ByteArray): ByteArray =
        try {
            readingRecords("A damaged font") { unpack(record) }
        } catch (e: DataFormatException) {
            throw IOException("A damaged font", e)
        }

    private fun unpack(record: ByteArray): ByteArray {
        val size = record.u32(SIZE_AT)
        val flags = record.u32(FLAGS_AT)
        val data = record.copyOfRange(record.u32(DATA_AT).toInt(), record.size)
        if (flags and MIXED != 0L) unmix(data, record)
        if (flags and ZLIB == 0L) return data
        if (size !in 1..MAX_FONT) throw IOException("A font of no size, or too big")
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val font = ByteArray(size.toInt())
            val read = inflater.inflate(font)
            if (read != font.size) throw IOException("A font cut short")
            return font
        } finally {
            inflater.end()
        }
    }

    /** Unmixes [data]'s first bytes from the key [record]'s header points at. */
    private fun unmix(data: ByteArray, record: ByteArray) {
        val keyLength = record.u32(KEY_LENGTH_AT).toInt()
        val keyAt = record.u32(KEY_AT).toInt()
        if (keyLength <= 0) throw IOException("A font without its key")
        val key = record.copyOfRange(keyAt, keyAt + keyLength)
        for (i in 0 until minOf(MIXED_BYTES, data.size)) {
            data[i] = (data[i].toInt() xor key[i % keyLength].toInt()).toByte()
        }
    }

    private const val SIZE_AT = 4
    private const val FLAGS_AT = 8
    private const val DATA_AT = 12
    private const val KEY_LENGTH_AT = 16
    private const val KEY_AT = 20
    private const val ZLIB = 1L
    private const val MIXED = 2L
    private const val MIXED_BYTES = 1040
    /** The largest font a font record holds, unpacked; no book's is near it. */
    const val MAX_FONT = 32L * 1024 * 1024
    private const val HEADER = 24
    private const val BUFFER = 8192
    private val MAGIC = "FONT".toByteArray(Charsets.ISO_8859_1)
    private val KINDLE_FONTS =
        listOf(
            byteArrayOf(0, 1, 0, 0),
            "OTTO".toByteArray(Charsets.ISO_8859_1),
            "true".toByteArray(Charsets.ISO_8859_1),
        )
}

/**
 * The contents a Kindle index of [entries] holds, each line's title among [index]'s strings and its
 * place as [hrefOf] finds it. Each entry may name its parent; one that doesn't is placed by its
 * depth, under the last entry before it that isn't as deep. Lines go [DEEPEST_CONTENTS] deep at
 * most, deeper ones going in at the deepest. A line whose place can't be found takes its first
 * line's under it, or is left out.
 */
internal fun contentsOf(index: KindleIndex, hrefOf: (IndexEntry) -> String?): List<ContentsLine> {
    val entries = index.entries
    val tree = ContentsTree(entries.size)
    entries.forEachIndexed { i, entry -> tree.add(i, entry.value(PARENT), entry.value(DEPTH)) }
    fun lineOf(i: Int): ContentsLine? {
        val under = tree.children[i].mapNotNull(::lineOf)
        val href = hrefOf(entries[i]) ?: under.firstOrNull()?.href ?: return null
        val title = index.string(entries[i].value(LABEL))?.trim().orEmpty()
        return ContentsLine(title.ifEmpty { under.firstOrNull()?.title.orEmpty() }, href, under)
    }
    return tree.roots.mapNotNull(::lineOf)
}

/** Which line of a book's contents goes under which, as [contentsOf] says, by number. */
private class ContentsTree(size: Int) {
    val roots = mutableListOf<Int>()
    val children = List(size) { mutableListOf<Int>() }
    private val parents = IntArray(size)
    private val levels = IntArray(size)
    private val depths = IntArray(size)

    /** The lines a line placed by its depth can go under, each deeper than the one before. */
    private val open = ArrayDeque<Int>()

    /** Puts line [i] under [named], if that's a line before it, or else where its [depth] says. */
    fun add(i: Int, named: Int?, depth: Int?) {
        var parent = named?.takeIf { it in 0 until i } ?: depth?.let(::lastAbove)
        // One that would go too deep goes in beside its parent instead.
        if (parent != null && levels[parent] >= DEEPEST_CONTENTS - 1) parent = parents[parent]
        depths[i] = depth ?: parent?.let { depths[it] + 1 } ?: 0
        lastAbove(depths[i])
        open.addLast(i)
        if (parent == null) {
            roots += i
        } else {
            parents[i] = parent
            levels[i] = levels[parent] + 1
            children[parent] += i
        }
    }

    /** The last open line less deep than [depth], the others closed. */
    private fun lastAbove(depth: Int): Int? {
        while (open.isNotEmpty() && depths[open.last()] >= depth) open.removeLast()
        return open.lastOrNull()
    }
}

/** How many levels deep a book's contents go in kendai, as PDFs' outlines do. */
internal const val DEEPEST_CONTENTS = 16

private const val LABEL = 3
private const val DEPTH = 4
private const val PARENT = 21
private const val PRIMARY_LANGUAGE = 0x3FF
private val UUID_SHAPE =
    Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

/** Windows's primary language numbers, for books that say their language only that way. */
private val LANGUAGES =
    mapOf(
        0x01 to "ar",
        0x02 to "bg",
        0x03 to "ca",
        0x04 to "zh",
        0x05 to "cs",
        0x06 to "da",
        0x07 to "de",
        0x08 to "el",
        0x09 to "en",
        0x0A to "es",
        0x0B to "fi",
        0x0C to "fr",
        0x0D to "he",
        0x0E to "hu",
        0x0F to "is",
        0x10 to "it",
        0x11 to "ja",
        0x12 to "ko",
        0x13 to "nl",
        0x14 to "no",
        0x15 to "pl",
        0x16 to "pt",
        0x18 to "ro",
        0x19 to "ru",
        0x1A to "hr",
        0x1B to "sk",
        0x1D to "sv",
        0x1E to "th",
        0x1F to "tr",
        0x21 to "id",
        0x22 to "uk",
        0x24 to "sl",
        0x25 to "et",
        0x26 to "lv",
        0x27 to "lt",
        0x2A to "vi",
        0x36 to "af",
        0x39 to "hi",
    )
