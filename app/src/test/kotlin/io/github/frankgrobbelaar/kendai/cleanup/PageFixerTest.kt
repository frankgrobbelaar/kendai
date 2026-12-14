package io.github.frankgrobbelaar.kendai.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val plan = PageFixer(Fixes()).look(scan(), rightToLeft = false).single()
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
        val plan = PageFixer(fixes).look(scan(), rightToLeft = false).single()
        assertEquals(0f, plan.skew)
        assertEquals(Share.Whole, plan.keep)
    }

    @Test
    fun `a blank page is found blank`() {
        val blank = Picture(listOf(Pages.blank(paper = 210)))
        assertTrue(PageFixer(Fixes()).look(blank, rightToLeft = false).single().blank)
    }

    @Test
    fun `a two-page scan splits into its halves, in reading order`() {
        val spread = Picture(listOf(Pages.sideBySide(Pages.text(seed = 1), Pages.text(seed = 2))))
        val fixer = PageFixer(Fixes(split = true))
        assertEquals(
            listOf(Half.Left, Half.Right),
            fixer.look(spread, rightToLeft = false).map { it.half },
        )
        val manga = fixer.look(spread, rightToLeft = true)
        assertEquals(listOf(Half.Right, Half.Left), manga.map { it.half })
        assertEquals(0.5f, manga[1].part.right, 0.06f)
        // A page that isn't wide isn't split.
        assertNull(fixer.look(scan(), rightToLeft = false).single().half)
    }

    @Test
    fun `a page drawn cleaned up is cropped, level and on white`() {
        val page = scan()
        val fixer = PageFixer(Fixes())
        val plan = fixer.look(page, rightToLeft = false).single()
        val cleaned = fixer.draw(page, plan, dpi = 72f)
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
        val plan = whitening.look(yellowed, rightToLeft = false).single()
        assertTrue(whitening.draw(yellowed, plan, dpi = 72f).picture.grey)
        val asItIs = PageFixer(Fixes(straighten = false, whiten = false, sharpen = false))
        assertEquals(3, asItIs.draw(yellowed, plan, dpi = 72f).picture.planes.size)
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
        val plan = fixer.look(page, rightToLeft = false).single()
        val cleaned = fixer.draw(page, plan, dpi = 72f)
        assertTrue(cleaned is Cleaned.Bilevel)
        val levels = cleaned.picture.planes.single().levels.map { it.toInt() and 0xFF }.toSet()
        assertEquals(setOf(0, WHITE), levels)
    }

    @Test
    fun `the preview keeps the page's size and shows the crop as a box`() {
        val page = scan()
        val preview = PageFixer(Fixes()).preview(page, dpi = 72f, rightToLeft = false)
        assertEquals(page.width, preview.after.width)
        assertEquals(page.height, preview.after.height)
        assertEquals(1, preview.keeps.size)
        assertNull(preview.gutter)
        assertFalse(preview.blank)
    }

    @Test
    fun `the preview of a two-page scan shows both halves and where it's split`() {
        val spread = Picture(listOf(Pages.sideBySide(Pages.text(seed = 1), Pages.text(seed = 2))))
        val preview = PageFixer(Fixes(split = true)).preview(spread, dpi = 72f, rightToLeft = true)
        assertEquals(spread.width, preview.after.width)
        assertEquals(2, preview.keeps.size)
        assertEquals(0.5f, preview.gutter!!, 0.06f)
        assertTrue(preview.keeps[0].right <= preview.gutter + 0.001f)
    }
}
