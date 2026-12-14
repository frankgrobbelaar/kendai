package io.github.frankgrobbelaar.kendai.cleanup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fixes together, on synthetic scans, as a job and the preview use them. */
class PageFixerTest {
    /** A scan sloping [skew] degrees, on cream paper, with the scanner's black edge at its left. */
    private fun scan(skew: Float = 2f): Picture {
        val page = Pages.text(paper = 215, margin = 90, skew = skew)
        Pages.fill(page, 0, 0, 20, page.height, 15)
        return Picture(listOf(page))
    }

    @Test
    fun `looking at a scan finds its slope and the box its words fill`() {
        val plan = PageFixer(Fixes()).look(scan(), DPI, rightToLeft = false).single()
        assertNull(plan.half)
        assertEquals(2f, plan.skew, 0.15f)
        assertFalse(plan.blank)
        // The black edge is cropped off, with a margin left round the words.
        assertTrue("keep ${plan.keep}", plan.keep.left > 20f / 600 && plan.keep.left < 90f / 600)
        assertTrue(plan.keep.right < 1f)
    }

    @Test
    fun `fixes left off leave a page whole and level`() {
        val fixes = Fixes(straighten = false, crop = false)
        val plan = PageFixer(fixes).look(scan(), DPI, rightToLeft = false).single()
        assertEquals(0f, plan.skew)
        assertEquals(Share.Whole, plan.keep)
    }

    @Test
    fun `a blank page is found blank`() {
        val blank = Picture(listOf(Pages.blank(paper = 210)))
        assertTrue(PageFixer(Fixes()).look(blank, DPI, rightToLeft = false).single().blank)
    }

    @Test
    fun `a blank scan with dust, a shadow at its spine and the scanner's edges is blank`() {
        val page = Pages.blank(paper = 235)
        // The spine's shadow, darkest at the left edge.
        for (y in 0 until page.height) {
            for (x in 0 until 40) page[x, y] = page[x, y] - 90 * (40 - x) / 40
        }
        // The scanner's dark lid along the top and the right.
        Pages.fill(page, 0, 0, page.width, 28, 15)
        Pages.fill(page, page.width - 25, 0, page.width, page.height, 15)
        // Dust, a millimetre across or less, more of it than a page number's worth.
        for (i in 0 until 30) {
            val size = 2 + i % 2
            val x = 80 + i * 15
            val y = 60 + i * 23
            Pages.fill(page, x, y, x + size, y + size, 20)
        }
        assertTrue(look(Picture(listOf(page))).blank)
    }

    @Test
    fun `a dark page isn't blank, though whitening alone would make it white`() {
        val night = Pages.blank(paper = 45)
        Pages.fill(night, 250, 200, 350, 260, 90)
        assertFalse(look(Picture(listOf(night))).blank)
        // Its paper can't be told, so whitening leaves it as it is.
        val whitened = night.copy()
        Paper.whiten(Picture(listOf(whitened)))
        assertArrayEquals(night.levels, whitened.levels)
    }

    @Test
    fun `a page of pale pencil isn't blank`() {
        val sketch = Pages.blank(paper = 245)
        for (line in 0 until 4) {
            val y = 250 + line * 90
            Pages.fill(sketch, 150, y, 450, y + 3, 200)
        }
        assertFalse(look(Picture(listOf(sketch))).blank)
    }

    @Test
    fun `a page with one short line on it isn't blank, and one with a page number alone is`() {
        val title = Pages.blank(paper = 235)
        Pages.fill(title, 220, 380, 290, 394, 40)
        Pages.fill(title, 302, 380, 350, 394, 40)
        assertFalse(look(Picture(listOf(title))).blank)
        val numbered = Pages.blank(paper = 235)
        Pages.fill(numbered, 296, 760, 300, 768, 40)
        assertTrue(look(Picture(listOf(numbered))).blank)
    }

    @Test
    fun `a crooked scan is cropped clear of the scanner's edges, even in its corners`() {
        val words = Pages.text(paper = 235, margin = 110)
        // A heading at the top left, so the words don't fill a box.
        Pages.fill(words, 70, 64, 240, 86, 40)
        val page = words.levelled(-2.5f, 235)
        Pages.fill(page, 0, 0, page.width, 26, 15)
        Pages.fill(page, page.width - 22, 0, page.width, page.height, 15)
        val picture = Picture(listOf(page))
        val fixer = PageFixer(Fixes())
        val plan = fixer.look(picture, DPI, rightToLeft = false).single()
        assertEquals(2.5f, plan.skew, 0.15f)

        val cleaned = fixer.draw(picture, plan, DPI).picture.planes.single()

        // Not a sliver of the dark edges is left round the page, in its corners or along its sides.
        val edge = 4
        for (y in 0 until cleaned.height) {
            for (x in 0 until cleaned.width) {
                val nearEdge =
                    x < edge || y < edge || x >= cleaned.width - edge || y >= cleaned.height - edge
                if (nearEdge) assertTrue("dark at $x, $y", cleaned[x, y] > 128)
            }
        }
        // And the preview shows the page as it's saved, without them.
        val preview = fixer.preview(picture, DPI, rightToLeft = false).after.planes.single()
        assertTrue(preview[page.width / 2, 8] > 128)
        assertTrue(preview[page.width - 8, page.height / 2] > 128)
        // A page only cropped, as a comic's is, is only cut: nothing on it is painted over, so a
        // drawing running off its edge stays.
        assertNotNull(plan.borders)
        val comic = PageFixer(Fixes.forComics).look(picture, DPI, rightToLeft = false).single()
        assertNull(comic.borders)
    }

    private fun look(page: Picture) =
        PageFixer(Fixes()).look(page, DPI, rightToLeft = false).single()

    @Test
    fun `a two-page scan splits into its halves, in reading order`() {
        val spread = Picture(listOf(Pages.sideBySide(Pages.text(seed = 1), Pages.text(seed = 2))))
        val fixer = PageFixer(Fixes(split = true))
        assertEquals(
            listOf(Half.Left, Half.Right),
            fixer.look(spread, DPI, rightToLeft = false).map { it.half },
        )
        val manga = fixer.look(spread, DPI, rightToLeft = true)
        assertEquals(listOf(Half.Right, Half.Left), manga.map { it.half })
        assertEquals(0.5f, manga[1].part.right, 0.06f)
        // A page that isn't wide isn't split.
        assertNull(fixer.look(scan(), DPI, rightToLeft = false).single().half)
    }

    @Test
    fun `a page drawn cleaned up is cropped, level and on white`() {
        val page = scan()
        val fixer = PageFixer(Fixes())
        val plan = fixer.look(page, DPI, rightToLeft = false).single()
        val cleaned = fixer.draw(page, plan, DPI)
        assertTrue(cleaned is Cleaned.Toned)
        val plane = cleaned.picture.planes.single()
        assertTrue(plane.width < page.width && plane.height < page.height)
        assertEquals(WHITE, percentile(plane.histogram(), 0.5f))
        assertEquals(0f, Skew.of(plane, darkerThan = 128), 0.15f)
    }

    @Test
    fun `a scan on yellowed paper comes out grey once it's whitened, and stays as it is if not`() {
        val words = Pages.text(paper = 255, margin = 90)
        // Black words on paper yellowed to cream: red and green well above blue.
        val yellowed = Picture(listOf(240, 225, 180).map { paper -> words.copy().tinted(paper) })
        assertEquals(3, yellowed.planes.size)
        val whitening = PageFixer(Fixes(straighten = false, sharpen = false))
        val plan = whitening.look(yellowed, DPI, rightToLeft = false).single()
        assertTrue(whitening.draw(yellowed, plan, DPI).picture.grey)
        val asItIs = PageFixer(Fixes(straighten = false, whiten = false, sharpen = false))
        assertEquals(3, asItIs.draw(yellowed, plan, DPI).picture.planes.size)
    }

    /** This plane, white to black, as it would be on paper of [paper]. */
    private fun Plane.tinted(paper: Int): Plane = apply {
        for (i in levels.indices) levels[i] =
            ((levels[i].toInt() and 0xFF) * paper / WHITE).toByte()
    }

    @Test
    fun `black and white leaves only black and white`() {
        val page = scan()
        val fixer = PageFixer(Fixes(blackAndWhite = true))
        val plan = fixer.look(page, DPI, rightToLeft = false).single()
        val cleaned = fixer.draw(page, plan, DPI)
        assertTrue(cleaned is Cleaned.Bilevel)
        val levels = cleaned.picture.planes.single().levels.map { it.toInt() and 0xFF }.toSet()
        assertEquals(setOf(0, WHITE), levels)
    }

    @Test
    fun `the preview keeps the page's size and shows the crop as a box`() {
        val page = scan()
        val preview = PageFixer(Fixes()).preview(page, DPI, rightToLeft = false)
        assertEquals(page.width, preview.after.width)
        assertEquals(page.height, preview.after.height)
        assertEquals(1, preview.keeps.size)
        assertNull(preview.gutter)
        assertFalse(preview.blank)
        // What the crop cuts away is paper, as it's saved without it, the black edge too.
        val after = preview.after.planes.single()
        val keep = preview.keeps.single().of(after.width, after.height)
        assertEquals(WHITE, after[5, 400])
        assertEquals(WHITE, after[(keep.left - 2).coerceAtLeast(0), 400])
    }

    @Test
    fun `the preview of a two-page scan shows both halves and where it's split`() {
        val spread = Picture(listOf(Pages.sideBySide(Pages.text(seed = 1), Pages.text(seed = 2))))
        val preview = PageFixer(Fixes(split = true)).preview(spread, DPI, rightToLeft = true)
        assertEquals(spread.width, preview.after.width)
        assertEquals(2, preview.keeps.size)
        assertEquals(0.5f, preview.gutter!!, 0.06f)
        assertTrue(preview.keeps[0].right <= preview.gutter + 0.001f)
    }

    private companion object {
        /** The synthetic pages' resolution: a 600 by 800 page is about 8 by 11 inches. */
        const val DPI = 72f
    }
}
