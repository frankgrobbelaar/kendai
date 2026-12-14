package io.github.frankgrobbelaar.kendai.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fixes, one at a time, on synthetic pages: textbook methods, checked by what they do. */
class FixesTest {
    @Test
    fun `a page's slope is found, down or up`() {
        for (skew in listOf(2f, -1.5f, 0.6f, 4.5f)) {
            val found = Skew.of(Pages.text(skew = skew), darkerThan = 128)
            assertEquals("skew $skew", skew, found, 0.1f)
        }
    }

    @Test
    fun `a level page, a blank one and a noisy one don't slope`() {
        assertEquals(0f, Skew.of(Pages.text(), darkerThan = 128))
        assertEquals(0f, Skew.of(Pages.blank(), darkerThan = 128))
        val noise =
            Plane(400, 400).apply {
                val random = kotlin.random.Random(7)
                for (i in levels.indices) levels[i] = random.nextInt(0, 256).toByte()
            }
        assertEquals(0f, Skew.of(noise, darkerThan = 128))
    }

    @Test
    fun `levelling a sloping page makes its lines level`() {
        val sloping = Pages.text(skew = 2f)
        val level = sloping.levelled(2f, WHITE)
        assertEquals(0f, Skew.of(level, darkerThan = 128), 0.1f)
    }

    @Test
    fun `whitening takes out a shadow and yellowed paper, and keeps the ink dark`() {
        val page = Pages.text(paper = 255)
        // A shadow across the page, from dark grey at the left to cream at the right.
        for (y in 0 until page.height) {
            for (x in 0 until page.width) {
                val paper = 120 + 100 * x / page.width
                page[x, y] = page[x, y] * paper / 255
            }
        }
        val white = page.copy()
        Paper.whiten(Picture(listOf(white)))
        assertEquals(WHITE, white[5, 400])
        assertEquals(WHITE, white[595, 400])
        // A word at the dark side, and one at the light side.
        assertTrue(white[70, 66] < 80)
        assertTrue(Pages.darkerThan(white, 128) > 0)
        val inked = Pages.darkerThan(page, 100)
        assertTrue(kotlin.math.abs(inked - Pages.darkerThan(white, 128)) < inked / 10)
    }

    @Test
    fun `whitening a colour page takes the paper's tint out, leaving it plain grey`() {
        val tinted =
            Picture.of(200, 200) { y, row ->
                for (x in row.indices) {
                    row[x] =
                        if (x in 80..120 && y in 80..120) 0xFF202020.toInt() else 0xFFF0E0B0.toInt()
                }
            }
        assertEquals(3, tinted.planes.size)
        Paper.whiten(tinted)
        tinted.planes.forEach { assertEquals(WHITE, it[10, 10]) }
        tinted.planes.forEach { assertTrue(it[100, 100] < 60) }
        assertTrue(tinted.plain().grey)
    }

    @Test
    fun `blobs are found with their extent`() {
        val page = Pages.blank(width = 100, height = 100)
        Pages.fill(page, 10, 10, 20, 15, 0)
        Pages.fill(page, 50, 60, 52, 62, 0)
        val blobs = Blobs.of(page, darkerThan = 128).sortedBy { it.left }
        assertEquals(2, blobs.size)
        assertEquals(PixelBox(10, 10, 20, 15), blobs[0].box())
        assertEquals(50, blobs[0].area)
        assertEquals(4, blobs[1].area)
    }

    @Test
    fun `a scanner's dark border isn't content, and specks aren't either`() {
        val page = Pages.text(margin = 100)
        Pages.fill(page, 0, 0, 25, 800, 10)
        page[300, 20] = 0
        val content =
            Blobs.contentOf(Blobs.of(page, darkerThan = 128), page.width, page.height, smallest = 5)
        assertNotNull(content)
        assertEquals(100, content!!.left)
        assertEquals(100, content.top)
        assertTrue(content.right in 480..500)
    }

    @Test
    fun `a page with nothing but a page number on it is blank, one with a line isn't`() {
        val numbered = Pages.blank()
        Pages.fill(numbered, 290, 760, 296, 768, 30)
        assertTrue(Blobs.blank(Blobs.of(numbered, 128), 600, 800, smallest = 5))
        val line = Pages.blank()
        Pages.fill(line, 100, 400, 500, 412, 30)
        assertFalse(Blobs.blank(Blobs.of(line, 128), 600, 800, smallest = 5))
    }

    @Test
    fun `a two-page scan's gutter is found between its pages, or the middle when ink runs across`() {
        val spread =
            Pages.sideBySide(Pages.text(width = 500, seed = 1), Pages.text(width = 560, seed = 2))
        val gutter = Blobs.gutterOf(spread, darkerThan = 128)
        assertTrue("gutter $gutter", gutter in 440..560)
        val across = Pages.blank(width = 1000, height = 600)
        Pages.fill(across, 0, 200, 1000, 400, 20)
        assertEquals(500, Blobs.gutterOf(across, darkerThan = 128))
    }

    @Test
    fun `specks go, full stops and words stay`() {
        val page = Pages.blank(width = 100, height = 100, paper = 240)
        page[10, 10] = 0
        Pages.fill(page, 30, 30, 32, 32, 0)
        Pages.fill(page, 50, 50, 54, 54, 0)
        Pages.fill(page, 70, 70, 90, 76, 0)
        despeckle(Picture(listOf(page)), page, darkerThan = 128, size = 2)
        assertTrue(page[10, 10] > 200)
        assertTrue(page[30, 30] > 200)
        assertEquals(0, page[51, 51])
        assertEquals(0, page[80, 72])
    }

    @Test
    fun `a colour page's specks go from each of its planes`() {
        val page = Pages.blank(width = 40, height = 40, paper = 240)
        page[10, 10] = 0
        val picture = Picture(listOf(page, page.copy(), page.copy()))
        despeckle(picture, picture.luminance(), darkerThan = 128, size = 2)
        picture.planes.forEach { assertTrue(it[10, 10] > 200) }
    }

    @Test
    fun `a speck touching a word is part of the word`() {
        val page = Pages.blank(width = 60, height = 60, paper = 240)
        Pages.fill(page, 10, 10, 40, 16, 0)
        page[40, 16] = 0
        despeckle(Picture(listOf(page)), page, darkerThan = 128, size = 2)
        assertEquals(0, page[40, 16])
    }

    @Test
    fun `a share of a picture covers at least a pixel`() {
        assertEquals(PixelBox(0, 0, 10, 20), Share.Whole.of(10, 20))
        assertEquals(PixelBox(5, 0, 6, 1), Share(0.5f, 0f, 0.5f, 0f).of(10, 20))
        assertEquals(
            Share(0.5f, 0.25f, 0.75f, 0.5f),
            Share(0f, 0.5f, 0.5f, 1f).within(Share(0.5f, 0f, 1f, 0.5f)),
        )
    }

    @Test
    fun `blank pages and nothing dark are told apart from content`() {
        assertNull(Blobs.contentOf(emptyList(), 10, 10, smallest = 1))
    }

    private fun Blob.box() = PixelBox(left, top, right + 1, bottom + 1)
}
