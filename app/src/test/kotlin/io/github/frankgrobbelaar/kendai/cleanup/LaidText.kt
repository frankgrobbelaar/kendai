package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.fontbox.cmap.CMap
import com.tom_roush.fontbox.cmap.CMapParser
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject

// Reading back the text kendai lays over pages, with PDFBox's parsers alone: its text stripper
// needs the glyph lists kendai leaves out of its assets.

/**
 * A word as a reader finds it: its [text], the box it covers, how it's drawn, the [size] it says it
 * is, and the box of the space after it, if there is one.
 */
internal data class Placed(
    val text: String,
    val box: UserBox,
    val invisible: Boolean,
    val size: Float,
    val space: UserBox? = null,
)

/**
 * The words shown on [page], read as a reader would: each string's codes through its font's
 * ToUnicode map, and the box its characters cover through the text and page matrices.
 */
internal fun textOn(page: PDPage): List<Placed> {
    val fonts = page.resources.cosObject.getCOSDictionary(COSName.FONT)
    val placed = mutableListOf<Placed>()
    var unicode: CMap? = null
    var size = 0f
    eachOperator(page) { name, operands, state ->
        when (name) {
            "Tf" -> {
                unicode = cmapOf(fonts.getCOSDictionary(operands[0] as COSName))
                size = (operands[1] as COSNumber).floatValue()
            }
            "Tj" -> {
                val codes = codesOf(operands[0] as COSString)
                val text = codes.joinToString("") { checkNotNull(unicode).toUnicode(it) }
                // Each glyph is half an em wide and an em tall, from the baseline up.
                val corners =
                    listOf(0f to 0f, codes.size * size / 2 to size).map { (x, y) ->
                        state.ctm.map(state.tm.map(x to y))
                    }
                val box =
                    UserBox(
                        corners.minOf { it.first },
                        corners.minOf { it.second },
                        corners.maxOf { it.first },
                        corners.maxOf { it.second },
                    )
                if (text == " ") {
                    placed[placed.lastIndex] = placed.last().copy(space = box)
                } else {
                    placed += Placed(text, box, state.mode == INVISIBLE, size)
                }
            }
        }
    }
    return placed
}

/** What a page's content has set so far: its matrices and how text is drawn. */
internal class TextState(
    var ctm: PdfMatrix = PdfMatrix(),
    var tm: PdfMatrix = PdfMatrix(),
    var mode: Int = 0,
)

/** Hands [operator] each operator in [page]'s content, with its operands and what's set so far. */
internal fun eachOperator(
    page: PDPage,
    operator: (name: String, operands: List<COSBase>, state: TextState) -> Unit,
) {
    val parser = PDFStreamParser(page)
    val operands = mutableListOf<COSBase>()
    val saved = ArrayDeque<PdfMatrix>()
    val state = TextState()
    while (true) {
        when (val token = parser.parseNextToken() ?: break) {
            is Operator -> {
                when (token.name) {
                    "q" -> saved.addLast(state.ctm)
                    "Q" -> state.ctm = saved.removeLast()
                    "cm" -> state.ctm = PdfMatrix.of(operands) then state.ctm
                    "Tm" -> state.tm = PdfMatrix.of(operands)
                    "Tr" -> state.mode = (operands[0] as COSNumber).intValue()
                }
                operator(token.name, operands.toList(), state)
                operands.clear()
            }
            is COSBase -> operands += token
        }
    }
}

/** A PDF matrix, [a b c d e f], taking (x, y) to (ax + cy + e, bx + dy + f). */
internal data class PdfMatrix(val values: List<Float> = listOf(1f, 0f, 0f, 1f, 0f, 0f)) {
    fun map(point: Pair<Float, Float>): Pair<Float, Float> {
        val (a, b, c, d, e) = values
        val f = values[5]
        val (x, y) = point
        return (a * x + c * y + e) to (b * x + d * y + f)
    }

    /** This, then [after]. */
    infix fun then(after: PdfMatrix): PdfMatrix {
        val (a, b, c, d, e) = values
        val f = values[5]
        val (a2, b2, c2, d2, e2) = after.values
        val f2 = after.values[5]
        return PdfMatrix(
            listOf(
                a * a2 + b * c2,
                a * b2 + b * d2,
                c * a2 + d * c2,
                c * b2 + d * d2,
                e * a2 + f * c2 + e2,
                e * b2 + f * d2 + f2,
            )
        )
    }

    companion object {
        fun of(operands: List<COSBase>) = PdfMatrix(operands.map { (it as COSNumber).floatValue() })
    }
}

/** The two-byte codes in [string]. */
internal fun codesOf(string: COSString): List<Int> =
    string.bytes.toList().chunked(2) { (high, low) ->
        (high.toInt() and BYTE) shl Byte.SIZE_BITS or (low.toInt() and BYTE)
    }

/** [font]'s ToUnicode map. */
internal fun cmapOf(font: COSDictionary): CMap =
    (font.getDictionaryObject(COSName.TO_UNICODE) as COSStream).createInputStream().use {
        CMapParser().parse(it)
    }

/** The bytes of the one picture on [page], as they're stored. */
internal fun imageBytesOn(page: PDPage): ByteArray {
    val name = page.resources.xObjectNames.single()
    val image = page.resources.getXObject(name) as PDImageXObject
    return image.cosObject.createRawInputStream().use { it.readBytes() }
}

private const val INVISIBLE = 3
private const val BYTE = 0xFF
