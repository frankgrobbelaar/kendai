package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            writer.add(
                writer.encode(Cleaned.Toned(Picture(listOf(Pages.text(600, 800))))),
                dpi = 100f,
                read,
            )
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
    fun `a Chinese or Japanese word's characters each keep their own box, none over the next`() {
        // 引き出しを as Tesseract gives it, a character at a time, each box starting where the
        // last ends, but き's running over the three after it, as on a Japanese scan it did.
        val line =
            TextLine(
                listOf(
                    Word("引", PixelBox(10, 0, 30, 10)),
                    Word("き", PixelBox(30, 0, 90, 10)),
                    Word("出", PixelBox(44, 0, 64, 10)),
                    Word("し", PixelBox(64, 0, 76, 10)),
                    Word("を", PixelBox(76, 0, 90, 10)),
                    Word("Kendai", PixelBox(100, 0, 160, 10)),
                )
            )
        val page = PDPage(PDRectangle(200f, 100f))
        PDDocument().use { document ->
            document.addPage(page)
            TextLayers(document)
                .lay(page, PageText(listOf(line), 200, 100), UserBox(0f, 0f, 200f, 100f), 0)

            val laid = textOn(page)
            assertEquals(line.words.map { it.text }, laid.map { it.text })
            // A point to a pixel: each from its own box's left, as wide as its box, but き, which
            // stops where 出 starts.
            val spans = listOf(10f to 30f, 30f to 44f, 44f to 64f, 64f to 76f, 76f to 90f)
            for ((at, span) in spans.withIndex()) {
                assertEquals(line.words[at].text, span.first, laid[at].box.left, CLOSE)
                assertEquals(line.words[at].text, span.second, laid[at].box.right, CLOSE)
            }
            assertTrue(laid.zipWithNext().all { (a, b) -> a.box.right <= b.box.left + CLOSE })
        }
    }

    @Test
    fun `Chinese and Japanese words are written without spaces, and Korean and mixed ones aren't`() {
        for (word in listOf("引き出し", "日本語、", "カー", "中文")) {
            assertTrue(word, isWrittenWithoutSpaces(word))
        }
        for (word in listOf("Kendai", "Kendaiの", "한국어", "")) {
            assertFalse(word, isWrittenWithoutSpaces(word))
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
    fun `on a skewed page, each word is laid over its own part of its sloping line`() {
        // Five words 20 pixels tall along a line sloping 1 down for each 20 across, as on a scan
        // kept as it is, about 3° askew: each word's box is taller than its letters, and the
        // line's box taller still.
        val words =
            List(5) { at ->
                val left = at * 100
                Word("word$at", PixelBox(left, 100 + left / 20, left + 80, 124 + left / 20))
            }
        // A word alone on its line, 24 pixels tall, sloping as the page does.
        val alone = TextLine(listOf(Word("Kendai", PixelBox(0, 200, 120, 230))))
        val page = PDPage(PDRectangle(500f, 300f))
        PDDocument().use { document ->
            document.addPage(page)
            TextLayers(document)
                .lay(
                    page,
                    PageText(listOf(TextLine(words), alone), 500, 300),
                    UserBox(0f, 0f, 500f, 300f),
                    0,
                )

            val laid = textOn(page)
            // A point to a pixel, y going up: each as tall as the letters, around its word's
            // middle.
            for ((word, placed) in words.zip(laid)) {
                assertEquals(word.text, 20f, placed.box.top - placed.box.bottom, CLOSE)
                val middle = 300f - (word.box.top + word.box.bottom) / 2f
                assertEquals(word.text, middle, (placed.box.top + placed.box.bottom) / 2f, CLOSE)
            }
            assertBox(UserBox(0f, 73f, 120f, 97f), laid.last().box)
        }
    }

    @Test
    fun `the font is Tesseract's glyphless one, its codes read back as themselves`() {
        PdfPagesWriter(folder.newFolder()).use { writer ->
            repeat(2) {
                writer.add(
                    writer.encode(Cleaned.Toned(Picture(listOf(Pages.text(600, 800))))),
                    100f,
                    read,
                )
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
                text = { _, _ -> shown },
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
    fun `each half of a page has only the words on it, and one on the split only the second`() =
        runTest {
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
                        ),
                        // Its middle exactly on the split.
                        TextLine(listOf(Word("spine", PixelBox(380, 300, 420, 340)))),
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
                text = { _, _ -> spread },
            )

            PDDocument.load(to).use { document ->
                val words = document.pages.map { page -> textOn(page).map { it.text } }
                assertEquals(listOf(listOf("left"), listOf("right", "spine")), words)
            }
        }

    /** The codes of each string shown on [page]. */
    private fun codesOn(page: PDPage): List<List<Int>> {
        val codes = mutableListOf<List<Int>>()
        eachOperator(page) { name, operands, _ ->
            if (name == "Tj") codes += codesOf(operands[0] as COSString)
        }
        return codes
    }

    private fun fontItemOn(page: PDPage): COSBase {
        val fonts = page.resources.cosObject.getCOSDictionary(COSName.FONT)
        return fonts.getItem(fonts.keySet().single())
    }

    private fun bytesOf(stream: COSStream): ByteArray =
        stream.createInputStream().use { it.readBytes() }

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
        const val BYTE = 0xFF
        const val CLOSE = 0.05f
    }
}
