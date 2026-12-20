package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import java.util.Locale
import kotlin.math.abs
import kotlinx.serialization.Serializable

/**
 * The [lines] of text read on a picture of a page, [width] by [height] pixels, the page as it's
 * shown.
 */
@Serializable
internal data class PageText(val lines: List<TextLine>, val width: Int, val height: Int)

/**
 * Lays the text read on a [document]'s pages over them, invisible, as Tesseract's own PDFs do, so
 * search, selection, highlights and reading aloud find each word over its picture, as they find a
 * PDF's own text. It's drawn in render mode 3, which draws nothing, in Tesseract's GlyphLessFont,
 * whose one glyph is a box half as wide as it's tall: every character, in any script, is drawn as
 * it, so a reader needs no font for the script, and each word's characters are stretched to cover
 * its box, from the bottom of its line to the top. The characters are written as their UTF-16 code
 * units, with a ToUnicode map that turns each back into itself.
 */
internal class TextLayers(private val document: PDDocument) {
    /** The font, made the first time a page has text, and shared by every page after. */
    private val font: COSDictionary by lazy { glyphlessFont() }

    /**
     * Lays [text] over [page], which shows its [box] turned [rotation] degrees clockwise, as the
     * picture [text] was read on: only the words whose middles are in the [shown] part of it, as a
     * page's half shows only its own.
     */
    fun lay(page: PDPage, text: PageText, box: UserBox, rotation: Int, shown: Share = Share.Whole) {
        val lines =
            text.lines.mapNotNull { line ->
                line.words
                    .filter { it.box.isMiddleIn(shown, text) }
                    .ifEmpty { null }
                    ?.let(::TextLine)
            }
        if (lines.isEmpty()) return
        val layer = streamOf(layerOf(lines, text, box, rotation, fontNameOn(page)))
        // Drawn before the page's own content, so whatever that leaves changed doesn't change it,
        // and, drawing nothing, it hides nothing.
        val contents = COSArray().apply { add(layer) }
        when (val drawn = page.cosObject.getDictionaryObject(COSName.CONTENTS)) {
            is COSArray -> for (index in 0 until drawn.size()) contents.add(drawn.get(index))
            is COSStream -> contents.add(page.cosObject.getItem(COSName.CONTENTS))
            else -> {}
        }
        page.cosObject.setItem(COSName.CONTENTS, contents)
    }

    /**
     * The name the font has in [page]'s resources, added to them under the first name that isn't
     * another font's, or that's this one's already, as on a page sharing its resources.
     */
    private fun fontNameOn(page: PDPage): COSName {
        val cos = page.cosObject
        val resources =
            cos.getCOSDictionary(COSName.RESOURCES)
                ?: COSDictionary().also { cos.setItem(COSName.RESOURCES, it) }
        val fonts =
            resources.getCOSDictionary(COSName.FONT)
                ?: COSDictionary().also { resources.setItem(COSName.FONT, it) }
        val name =
            generateSequence(0) { it + 1 }
                .map { COSName.getPDFName(if (it == 0) FONT_KEY else "$FONT_KEY$it") }
                .first {
                    fonts.getDictionaryObject(it).let { named -> named == null || named === font }
                }
        fonts.setItem(name, font)
        return name
    }

    /** Tesseract's GlyphLessFont, as a composite font whose codes are UTF-16 code units. */
    private fun glyphlessFont(): COSDictionary {
        val program = streamOf(GLYPHLESS).apply { setInt(COSName.LENGTH1, GLYPHLESS.size) }
        val descriptor =
            COSDictionary().apply {
                setItem(COSName.TYPE, COSName.FONT_DESC)
                setName(COSName.FONT_NAME, FONT_NAME)
                // Fixed pitch, and symbolic: its glyphs aren't Latin letters.
                setInt(COSName.FLAGS, FIXED_PITCH or SYMBOLIC)
                setItem(COSName.FONT_BBOX, numbers(0, 0, GLYPH_WIDTH, EM))
                setInt(COSName.ITALIC_ANGLE, 0)
                setInt(COSName.ASCENT, EM)
                // A descent below the baseline, however little, as the specification asks.
                setInt(COSName.DESCENT, -1)
                setInt(COSName.CAP_HEIGHT, EM)
                setInt(COSName.STEM_V, STEM)
                setItem(COSName.FONT_FILE2, program)
            }
        val glyphs =
            COSDictionary().apply {
                setItem(COSName.TYPE, COSName.FONT)
                setItem(COSName.SUBTYPE, COSName.CID_FONT_TYPE2)
                setName(COSName.BASE_FONT, FONT_NAME)
                setItem(
                    COSName.CIDSYSTEMINFO,
                    COSDictionary().apply {
                        setString(COSName.REGISTRY, "Adobe")
                        setString(COSName.ORDERING, "Identity")
                        setInt(COSName.SUPPLEMENT, 0)
                    },
                )
                setItem(COSName.FONT_DESC, descriptor)
                setInt(COSName.DW, GLYPH_WIDTH)
                // Every code is the box, glyph 1; glyph 0, which some readers won't draw or
                // select, is the font's "not defined".
                setItem(
                    COSName.CID_TO_GID_MAP,
                    streamOf(ByteArray(CODES * 2) { if (it % 2 == 1) 1 else 0 }),
                )
            }
        return COSDictionary().apply {
            setItem(COSName.TYPE, COSName.FONT)
            setItem(COSName.SUBTYPE, COSName.TYPE0)
            setName(COSName.BASE_FONT, FONT_NAME)
            setItem(COSName.ENCODING, COSName.IDENTITY_H)
            setItem(COSName.DESCENDANT_FONTS, COSArray().apply { add(glyphs) })
            setItem(COSName.TO_UNICODE, streamOf(TO_UNICODE.toByteArray(Charsets.US_ASCII)))
        }
    }

    private fun streamOf(text: String) = streamOf(text.toByteArray(Charsets.US_ASCII))

    private fun streamOf(bytes: ByteArray): COSStream =
        document.document.createCOSStream().apply {
            createOutputStream(COSName.FLATE_DECODE).use { it.write(bytes) }
        }

    private companion object {
        const val FONT_KEY = "KendaiText"
        const val FONT_NAME = "GlyphLessFont"
        const val FIXED_PITCH = 1
        const val SYMBOLIC = 4
        const val STEM = 80
        const val CODES = 0x10000

        fun numbers(vararg values: Int) =
            COSArray().apply { values.forEach { add(COSInteger.get(it.toLong())) } }
    }
}

/**
 * The content that lays [lines], read on [text]'s picture, over a page showing its [box] turned
 * [rotation] degrees clockwise, in the font named [font]. It works in points from the top left
 * corner of the page as it's shown, its y going down, as the picture's pixels do. Each word's
 * characters are stretched across it and up its line, from the line's bottom to its top where the
 * word is, as a skewed page's lines slope ([Band]), so they cover it, and a space fills the gap to
 * the next word, so a reader finds them apart; between Chinese characters and Japanese kana, which
 * are written without spaces, each word, or character, ends where the next starts instead, so a
 * reader doesn't put one there, and none overlaps the next.
 *
 * A line's size, which a reader says its characters are, is how tall most of the page's lines are,
 * unless it's much smaller or bigger, as a heading is: how tall a line's box is depends on which
 * letters it has, with or without descenders, and read-aloud's paragraphs are lines of one size.
 */
internal fun layerOf(
    lines: List<TextLine>,
    text: PageText,
    box: UserBox,
    rotation: Int,
    font: COSName,
): String {
    val turned = Math.floorMod(rotation, FULL_TURN) % HALF_TURN != 0
    val across = if (turned) box.top - box.bottom else box.right - box.left
    val down = if (turned) box.right - box.left else box.top - box.bottom
    val scaleX = across / text.width
    val scaleY = down / text.height
    val slant = slantOf(lines)
    val bands = lines.map { Band(it.box, slant) }
    val body = bodyHeightOf(lines, bands.map { it.height }) * scaleY
    return buildString {
        append("q ").append(shownToPage(box, rotation)).append(" cm BT 3 Tr\n")
        for ((line, band) in lines.zip(bands)) {
            val height = band.height * scaleY
            if (height <= 0f) continue
            val size = if (height in body * SMALLEST_BODY..body * BIGGEST_BODY) body else height
            append('/').append(font.name).append(' ').append(number(size)).append(" Tf\n")
            // Up its line, which y going down makes negative.
            val rise = number(-height / size)
            line.words.forEachIndexed { index, word ->
                val next = line.words.getOrNull(index + 1)
                val spaced = next != null && isSpaced(word.text, next.text)
                val bottom = number(band.bottomAt((word.box.left + word.box.right) / 2f) * scaleY)
                val left = word.box.left * scaleX
                // A word with no space after it ends where the next starts: reaching it, so a
                // reader finds no gap there to put one in, and stopping there, so they don't
                // overlap, as the box Tesseract finds round a Chinese or Japanese character can run
                // over those after it.
                val joined = next?.takeIf { !spaced && it.box.left > word.box.left }
                val right = (joined?.box?.left ?: word.box.right) * scaleX
                if (right > left && word.text.isNotEmpty()) {
                    show(
                        word.text,
                        (right - left) / (word.text.length * size * GLYPH),
                        rise,
                        left,
                        bottom,
                    )
                }
                if (next != null && spaced) {
                    val gap = maxOf(next.box.left * scaleX - right, size * NARROWEST_SPACE)
                    show(" ", gap / (size * GLYPH), rise, right, bottom)
                }
            }
        }
        append("ET Q\n")
    }
}

/**
 * Shows [text] from [left] along [bottom], each character [stretch] times as wide as the font's
 * glyph and [rise] times as tall.
 */
private fun StringBuilder.show(
    text: String,
    stretch: Float,
    rise: String,
    left: Float,
    bottom: String,
) {
    append(number(stretch)).append(" 0 0 ").append(rise).append(' ').append(number(left))
    append(' ').append(bottom).append(" Tm <")
    text.forEach { append("%04X".format(Locale.ROOT, it.code)) }
    append("> Tj\n")
}

/**
 * How tall most of [lines]' text is: the height, of their [heights], of the line its middle
 * character is on, by height.
 */
private fun bodyHeightOf(lines: List<TextLine>, heights: List<Float>): Float {
    val characters = lines.map { line -> line.words.sumOf { it.text.length } }
    var counted = 0
    val middle =
        lines.indices
            .sortedBy { heights[it] }
            .first {
                counted += characters[it]
                counted * 2 >= characters.sum()
            }
    return heights[middle]
}

/**
 * How far a page's lines slope, in pixels down for each across, as they do on a page kept as it is
 * that was scanned skewed: the middle of the slopes of its lines of at least [SLOPED_WORDS] words,
 * each through its words' middles; none if no line has that many, as with fewer a word's descenders
 * tilt a line.
 */
private fun slantOf(lines: List<TextLine>): Float {
    val slopes =
        lines.filter { it.words.size >= SLOPED_WORDS }.mapNotNull { slopeOf(it.words) }.sorted()
    return slopes.getOrElse(slopes.size / 2) { 0f }
}

/** The slope of the line that best fits [words]' middles, unless they're all above each other. */
private fun slopeOf(words: List<Word>): Float? {
    val xs = words.map { (it.box.left + it.box.right) / 2.0 }
    val ys = words.map { (it.box.top + it.box.bottom) / 2.0 }
    val x = xs.average()
    val y = ys.average()
    val across = xs.sumOf { (it - x) * (it - x) }
    if (across == 0.0) return null
    return (xs.indices.sumOf { (xs[it] - x) * (ys[it] - y) } / across).toFloat()
}

/**
 * Where a [line]'s text runs, its box in a picture's pixels, on a page whose lines slope [slant]: a
 * band as tall as the text, [height], from the top of the box at the end the line rises to, sloping
 * with it, so each word is laid over its own part of the line rather than the whole box. A line
 * that would slope less than a tenth of its height across, as the words' own shapes can tilt a
 * level one, or that the slant doesn't fit, as it'd leave under a quarter of its box, is level: its
 * band is its box.
 */
private class Band(line: PixelBox, slant: Float) {
    private val slope =
        abs(slant * line.width).let { drift ->
            if (drift < line.height * LEVEL || line.height - drift < line.height * LEAST_BAND) 0f
            else slant
        }

    val height = line.height - abs(slope) * line.width

    /** The band's top where it crosses the picture's left edge. */
    private val top = line.top - slope * if (slope > 0) line.left else line.right

    /** The band's bottom [x] pixels across the picture. */
    fun bottomAt(x: Float) = top + slope * x + height
}

/** How many words a line needs for its slope to count towards a page's. */
private const val SLOPED_WORDS = 3

/** How far a line slopes across, as a share of its height, under which it's taken as level. */
private const val LEVEL = 0.1f

/** The least share of its box a sloping line's text can be. */
private const val LEAST_BAND = 0.25f

/**
 * Whether a reader should find a space between words ending [before] and starting [after]: not if
 * both are Chinese characters, Japanese kana or the punctuation written among them.
 */
private fun isSpaced(before: String, after: String): Boolean =
    before.isEmpty() ||
        after.isEmpty() ||
        !before.codePointBefore(before.length).isUnspaced() ||
        !after.codePointAt(0).isUnspaced()

/**
 * Whether [text] is all Chinese characters, Japanese kana and the punctuation written among them,
 * which are written without spaces.
 */
internal fun isWrittenWithoutSpaces(text: String): Boolean =
    text.isNotEmpty() && text.codePoints().allMatch { it.isUnspaced() }

private fun Int.isUnspaced(): Boolean =
    Character.UnicodeScript.of(this) in UNSPACED_SCRIPTS ||
        Character.UnicodeBlock.of(this) in UNSPACED_BLOCKS

private val UNSPACED_SCRIPTS =
    setOf(
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
    )

/** Punctuation, the long vowel mark and full-width forms, written among them. */
private val UNSPACED_BLOCKS =
    setOf(
        Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION,
        Character.UnicodeBlock.KATAKANA,
        Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS,
    )

/** How much smaller or bigger than most lines a line can be and still be their size. */
private const val SMALLEST_BODY = 0.5f
private const val BIGGEST_BODY = 1.25f

/** The narrowest a space is, in ems, as between words whose boxes touch. */
private const val NARROWEST_SPACE = 0.05f

/**
 * The matrix from points on a page as it's shown, its [box] turned [rotation] degrees clockwise,
 * from its top left corner, their y going down, to the page's own space, whose y goes up.
 */
private fun shownToPage(box: UserBox, rotation: Int): String =
    when (Math.floorMod(rotation, FULL_TURN)) {
        QUARTER_TURN -> "0 1 1 0 ${number(box.left)} ${number(box.bottom)}"
        HALF_TURN -> "-1 0 0 1 ${number(box.right)} ${number(box.bottom)}"
        THREE_QUARTER_TURNS -> "0 -1 -1 0 ${number(box.right)} ${number(box.top)}"
        else -> "1 0 0 -1 ${number(box.left)} ${number(box.top)}"
    }

/**
 * Whether the middle of this box, on [text]'s picture, is in [shown]: up to its right and bottom
 * edges but not on them, so a word whose middle is on the line a page is split along is on one
 * half, the second, not both.
 */
private fun PixelBox.isMiddleIn(shown: Share, text: PageText): Boolean {
    val x = (left + right) / 2f / text.width
    val y = (top + bottom) / 2f / text.height
    return x in shown.left..<shown.right && y in shown.top..<shown.bottom
}

/** [value] as a PDF number, to a thousandth, without the zeros it doesn't need. */
private fun number(value: Float): String =
    "%.3f".format(Locale.ROOT, value).trimEnd('0').trimEnd('.')

/** How wide the glyph is, and the em it's in, in thousandths of the size. */
private const val GLYPH_WIDTH = 500
private const val EM = 1000

/** How wide the glyph is, in ems. */
private const val GLYPH = GLYPH_WIDTH.toFloat() / EM

private const val FULL_TURN = 360
private const val QUARTER_TURN = 90
private const val HALF_TURN = 180
private const val THREE_QUARTER_TURNS = 270

/**
 * A ToUnicode map from each code to the same number, in Unicode: 256 ranges, each of codes with the
 * same first byte, as the specification asks, in blocks of 100, the most one may hold.
 */
private val TO_UNICODE: String = buildList {
    add("/CIDInit /ProcSet findresource begin")
    add("12 dict begin")
    add("begincmap")
    add("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def")
    add("/CMapName /Adobe-Identity-UCS def")
    add("/CMapType 2 def")
    add("1 begincodespacerange")
    add("<0000> <FFFF>")
    add("endcodespacerange")
    for (block in (0 until BYTE_VALUES).chunked(MOST_RANGES)) {
        add("${block.size} beginbfrange")
        for (first in block) {
            val byte = "%02X".format(Locale.ROOT, first)
            add("<${byte}00> <${byte}FF> <${byte}00>")
        }
        add("endbfrange")
    }
    add("endcmap")
    add("CMapName currentdict /CMap defineresource pop")
    add("end")
    add("end")
}
    .joinToString("\n", postfix = "\n")

private const val BYTE_VALUES = 256
private const val MOST_RANGES = 100

/**
 * Tesseract's GlyphLessFont, a TrueType font of 573 bytes from its pdf_ttf.h, under the Apache
 * License 2.0, (C) 2020 Google Inc.: glyph 1 is a box from the baseline up one em, half an em wide,
 * and every glyph's advance is half an em.
 */
private val GLYPHLESS: ByteArray =
    ("00010000000a0080000300204f532f3256dec8940000012800000060636d6170000a0034000001900000001e" +
            "676c796615224124000001b800000018686561640b78f165000000ac00000036686865610c020402000000e4" +
            "00000024686d74780400000000000188000000086c6f6361000c0000000001b0000000066d61787000040005" +
            "00000108000000206e616d65f2eb16da000001d00000004b706f7374000100010000021c0000002000010000" +
            "00010000b09471105f0f3cf50407080000000000cf9afc6e00000000d4c3a7f2000000000400080000000010" +
            "0002000000000000000100000800ffff00000400000000000400000100000000000000000000000000000002" +
            "0001000000020004000100000000000100000000000000000000000000000000000300000190000500000000" +
            "0000000000000000000000000000000000000000050001000100000000000000000000000000000000000000" +
            "0000474f4f470040000000000001ffff00000001000180000000000000000000000000000001000000000000" +
            "0400000000000002000100000000001400030000000000140006000a000000000000000000000000000c0000" +
            "0001000000000400080000030000312111210400fc00080000000003002a0000000300000005001600000001" +
            "000000000005000b001600030001040900050016000000560065007200730069006f006e00200031002e0030" +
            "56657273696f6e20312e30000001000000000000000000000000000100000000000000000000000000000000" +
            "00")
        .hexToByteArray()
