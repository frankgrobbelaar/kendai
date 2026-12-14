package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.fontbox.cmap.CMap
import com.tom_roush.fontbox.cmap.CMapParser
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextLayerTest {
    @get:Rule val folder = TemporaryFolder()

    private val to
        get() = File(folder.root, "clean.pdf")

    /** Two lines read on a picture 600 by 800 pixels: a word with a descender, and Japanese. */
    private val read =
        PageText(
            listOf(
                TextLine(
                    listOf(
                        Word("Kendai", PixelBox(60, 100, 240, 140)),
                        Word("reads", PixelBox(270, 100, 400, 150)),
                    )
                ),
                TextLine(listOf(Word("日本語", PixelBox(60, 200, 210, 250)))),
            ),
            width = 600,
            height = 800,
        )

    @Test
    fun `words are laid invisibly where their boxes say, and read back as they were read`() {
        PdfPagesWriter(folder.newFolder()).use { writer ->
            writer.add(Cleaned.Toned(Picture(listOf(Pages.text(600, 800)))), dpi = 100f, read)
            writer.save(to)
        }

        PDDocument.load(to).use { document ->
            // The page is 432 by 576 points, 0.72 of a point to a pixel, its y going up.
            val text = textOn(document.getPage(0))
            assertEquals(listOf("Kendai", "reads", "日本語"), text.map { it.text })
            assertTrue(text.all { it.invisible })
            // A word covers its line, from its bottom to its top.
            assertBox(UserBox(43.2f, 468f, 172.8f, 504f), text[0].box)
            assertBox(UserBox(194.4f, 468f, 288f, 504f), text[1].box)
            assertBox(UserBox(43.2f, 396f, 151.2f, 432f), text[2].box)
            // A space fills the gap to the next word on its line, so a reader finds them apart.
            assertBox(UserBox(172.8f, 468f, 194.4f, 504f), checkNotNull(text[0].space))
            assertEquals(listOf(null, null), text.drop(1).map { it.space })
        }
    }

    @Test
    fun `Chinese characters and Japanese kana have no spaces between them`() {
        val line =
            TextLine(
                listOf(
                    Word("日本", PixelBox(0, 0, 20, 10)),
                    Word("語、", PixelBox(22, 0, 42, 10)),
                    Word("カー", PixelBox(44, 0, 64, 10)),
                    Word("Kendai", PixelBox(70, 0, 130, 10)),
                    Word("한국어", PixelBox(140, 0, 170, 10)),
                    Word("읽기", PixelBox(175, 0, 195, 10)),
                )
            )
        val page = PDPage(PDRectangle(200f, 100f))
        PDDocument().use { document ->
            document.addPage(page)
            TextLayers(document)
                .lay(page, PageText(listOf(line), 200, 100), UserBox(0f, 0f, 200f, 100f), 0)

            val spaced = textOn(page).map { it.text to (it.space != null) }
            assertEquals(
                listOf(
                    "日本" to false,
                    "語、" to false,
                    "カー" to true,
                    "Kendai" to true,
                    "한국어" to true,
                    "읽기" to false,
                ),
                spaced,
            )
            // Words with no space between them meet, so a reader finds no gap to put one in.
            val boxes = textOn(page).map { it.box }
            assertEquals(boxes[1].left, boxes[0].right, CLOSE)
            assertEquals(boxes[2].left, boxes[1].right, CLOSE)
        }
    }

    @Test
    fun `lines about as tall as most say they're one size, and a heading its own`() {
        val lines =
            listOf(
                TextLine(listOf(Word("Heading", PixelBox(0, 0, 300, 70)))),
                TextLine(listOf(Word("Body text, gently", PixelBox(0, 100, 300, 140)))),
                TextLine(listOf(Word("more", PixelBox(0, 160, 60, 190)))),
                TextLine(listOf(Word("Ägypten jagt", PixelBox(0, 200, 200, 244)))),
            )
        val page = PDPage(PDRectangle(400f, 400f))
        PDDocument().use { document ->
            document.addPage(page)
            TextLayers(document)
                .lay(page, PageText(lines, 400, 400), UserBox(0f, 0f, 400f, 400f), 0)

            val text = textOn(page)
            assertEquals(listOf(70f, 40f, 40f, 40f), text.map { it.size })
            // Whatever size they say, each word covers its line.
            assertEquals(
                listOf(70, 40, 30, 44),
                text.map { (it.box.top - it.box.bottom).roundToInt() },
            )
        }
    }

    @Test
    fun `the font is Tesseract's glyphless one, its codes read back as themselves`() {
        PdfPagesWriter(folder.newFolder()).use { writer ->
            repeat(2) {
                writer.add(Cleaned.Toned(Picture(listOf(Pages.text(600, 800)))), 100f, read)
            }
            writer.save(to)
        }

        PDDocument.load(to).use { document ->
            val (first, second) = document.pages.map(::fontItemOn)
            // One font, shared by every page.
            assertEquals((first as COSObject).objectNumber, (second as COSObject).objectNumber)
            val font = first.`object` as COSDictionary
            assertEquals(COSName.TYPE0, font.getCOSName(COSName.SUBTYPE))
            assertEquals(COSName.IDENTITY_H, font.getCOSName(COSName.ENCODING))
            val glyphs =
                (font.getDictionaryObject(COSName.DESCENDANT_FONTS) as COSArray).getObject(0)
                    as COSDictionary
            assertEquals(COSName.CID_FONT_TYPE2, glyphs.getCOSName(COSName.SUBTYPE))
            assertEquals(500, glyphs.getInt(COSName.DW))
            val map = bytesOf(glyphs.getDictionaryObject(COSName.CID_TO_GID_MAP) as COSStream)
            assertEquals(0x20000, map.size)
            assertTrue(map.withIndex().all { (index, byte) -> byte.toInt() == index % 2 })
            val descriptor = glyphs.getCOSDictionary(COSName.FONT_DESC)
            val program = descriptor.getDictionaryObject(COSName.FONT_FILE2) as COSStream
            assertEquals(573, program.getInt(COSName.LENGTH1))
            assertArrayEquals(byteArrayOf(0, 1, 0, 0), bytesOf(program).copyOf(4))

            val unicode = cmapOf(font)
            for (code in listOf(0x41, 0xFF, 0x100, 0x3A9, 0x65E5, 0xAC00, 0xFF21, 0xFFFD)) {
                assertEquals(code.toChar().toString(), unicode.toUnicode(code))
            }
        }
    }

    @Test
    fun `a word beyond Unicode's first plane is written as its two code units`() {
        val clef = "𝄞"
        val page = PDPage(PDRectangle(200f, 100f))
        PDDocument().use { document ->
            document.addPage(page)
            val text =
                PageText(listOf(TextLine(listOf(Word(clef, PixelBox(0, 0, 20, 10))))), 200, 100)
            TextLayers(document).lay(page, text, UserBox(0f, 0f, 200f, 100f), rotation = 0)

            assertEquals(listOf(listOf(0xD834, 0xDD1E)), codesOn(page))
        }
    }

    @Test
    fun `a page kept as it is keeps its picture's bytes, with its words laid over it as it's shown`() =
        runTest {
            val source = File(folder.root, "scan.pdf")
            val picture = scanOf(source, rotation = 90)
            // As it's shown, turned, it's 600 points across and 400 down, read at 2 pixels a point.
            val shown =
                PageText(
                    listOf(TextLine(listOf(Word("Turned", PixelBox(100, 200, 300, 240))))),
                    width = 1200,
                    height = 800,
                )

            PdfRearranger.rearrange(
                source,
                listOf(KeptPage(0)),
                to,
                folder.newFolder(),
                text = { shown },
            )

            PDDocument.load(to).use { document ->
                val page = document.getPage(0)
                assertArrayEquals(picture, imageBytesOn(page))
                val (word) = textOn(page)
                assertEquals("Turned", word.text)
                // Down the page as it's shown is right in its own space, and across is up.
                assertBox(UserBox(110f, 70f, 130f, 170f), word.box)
            }
        }

    @Test
    fun `each half of a page has only the words on it`() = runTest {
        val source = File(folder.root, "scan.pdf")
        scanOf(source, rotation = 0)
        val spread =
            PageText(
                listOf(
                    TextLine(
                        listOf(
                            Word("left", PixelBox(100, 100, 200, 140)),
                            Word("right", PixelBox(500, 100, 600, 140)),
                        )
                    )
                ),
                width = 800,
                height = 1200,
            )
        val halves = listOf(Share(0f, 0f, 0.5f, 1f), Share(0.5f, 0f, 1f, 1f))

        PdfRearranger.rearrange(
            source,
            halves.map { KeptPage(0, show = it) },
            to,
            folder.newFolder(),
            text = { spread },
        )

        PDDocument.load(to).use { document ->
            val words = document.pages.map { page -> textOn(page).map { it.text } }
            assertEquals(listOf(listOf("left"), listOf("right")), words)
        }
    }

    /**
     * A word as a reader finds it: its [text], the box it covers, how it's drawn, the [size] it
     * says it is, and the box of the space after it, if there is one.
     */
    private data class Placed(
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
    private fun textOn(page: PDPage): List<Placed> {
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

    /** The codes of each string shown on [page]. */
    private fun codesOn(page: PDPage): List<List<Int>> {
        val codes = mutableListOf<List<Int>>()
        eachOperator(page) { name, operands, _ ->
            if (name == "Tj") codes += codesOf(operands[0] as COSString)
        }
        return codes
    }

    /** What a page's content has set so far: its matrices and how text is drawn. */
    private class State(var ctm: Matrix = Matrix(), var tm: Matrix = Matrix(), var mode: Int = 0)

    private fun eachOperator(
        page: PDPage,
        operator: (name: String, operands: List<COSBase>, state: State) -> Unit,
    ) {
        val parser = PDFStreamParser(page)
        val operands = mutableListOf<COSBase>()
        val saved = ArrayDeque<Matrix>()
        val state = State()
        while (true) {
            when (val token = parser.parseNextToken() ?: break) {
                is Operator -> {
                    when (token.name) {
                        "q" -> saved.addLast(state.ctm)
                        "Q" -> state.ctm = saved.removeLast()
                        "cm" -> state.ctm = Matrix.of(operands) then state.ctm
                        "Tm" -> state.tm = Matrix.of(operands)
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
    private data class Matrix(val values: List<Float> = listOf(1f, 0f, 0f, 1f, 0f, 0f)) {
        fun map(point: Pair<Float, Float>): Pair<Float, Float> {
            val (a, b, c, d, e) = values
            val f = values[5]
            val (x, y) = point
            return (a * x + c * y + e) to (b * x + d * y + f)
        }

        /** This, then [after]. */
        infix fun then(after: Matrix): Matrix {
            val (a, b, c, d, e) = values
            val f = values[5]
            val (a2, b2, c2, d2, e2) = after.values
            val f2 = after.values[5]
            return Matrix(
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
            fun of(operands: List<COSBase>) =
                Matrix(operands.map { (it as COSNumber).floatValue() })
        }
    }

    private fun codesOf(string: COSString): List<Int> =
        string.bytes.toList().chunked(2) { (high, low) ->
            (high.toInt() and BYTE) shl Byte.SIZE_BITS or (low.toInt() and BYTE)
        }

    private fun fontItemOn(page: PDPage): COSBase {
        val fonts = page.resources.cosObject.getCOSDictionary(COSName.FONT)
        return fonts.getItem(fonts.keySet().single())
    }

    private fun cmapOf(font: COSDictionary): CMap =
        (font.getDictionaryObject(COSName.TO_UNICODE) as COSStream).createInputStream().use {
            CMapParser().parse(it)
        }

    private fun bytesOf(stream: COSStream): ByteArray =
        stream.createInputStream().use { it.readBytes() }

    private fun imageBytesOn(page: PDPage): ByteArray {
        val name = page.resources.xObjectNames.single()
        val image = page.resources.getXObject(name) as PDImageXObject
        return image.cosObject.createRawInputStream().use { it.readBytes() }
    }

    /**
     * A scan, written to [source]: a page of 420 by 640 points showing 400 by 600 of them from (10,
     * 20), turned [rotation] degrees, its picture a JPEG; returns the JPEG's bytes.
     */
    private fun scanOf(source: File, rotation: Int): ByteArray {
        val jpeg = jpegOf(Picture(listOf(Pages.text(400, 600))), quality = 80)
        PDDocument().use { document ->
            val page =
                PDPage(PDRectangle(420f, 640f)).apply {
                    cropBox = PDRectangle(10f, 20f, 400f, 600f)
                    this.rotation = rotation
                }
            document.addPage(page)
            val image = JPEGFactory.createFromByteArray(document, jpeg)
            PDPageContentStream(document, page).use { it.drawImage(image, 10f, 20f, 400f, 600f) }
            document.save(source)
        }
        return jpeg
    }

    private fun assertBox(expected: UserBox, actual: UserBox) {
        val sides =
            listOf(
                expected.left to actual.left,
                expected.bottom to actual.bottom,
                expected.right to actual.right,
                expected.top to actual.top,
            )
        assertTrue("$actual isn't $expected", sides.all { (e, a) -> abs(e - a) < CLOSE })
    }

    private companion object {
        const val INVISIBLE = 3
        const val BYTE = 0xFF
        const val CLOSE = 0.05f
    }
}
