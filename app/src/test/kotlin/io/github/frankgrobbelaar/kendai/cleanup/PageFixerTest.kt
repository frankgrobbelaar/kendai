package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.random.Random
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
    fun `a blank scan is blank, however dusty, with the scanner's edges and a shadow at its spine`() {
        // A page drawn to be looked at, as lightly and as heavily dusty as a scanner leaves one,
        // the specks blurred as scanning does, and a two-page spread, drawn smaller.
        val a4 = Pages.A4_LOOK_DPI
        assertTrue(blank(Pages.scanned(Pages.a4(), a4, specks = 25), a4))
        assertTrue(blank(Pages.scanned(Pages.a4(), a4, specks = 140, shadowMm = 15f), a4))
        val spread = Pages.SPREAD_LOOK_DPI
        assertTrue(blank(Pages.scanned(Pages.spread(), spread, specks = 280, seed = 2), spread))
    }

    @Test
    fun `small print isn't blank, a line or a page of it, even with letters no bigger than dust`() {
        val dpi = Pages.A4_LOOK_DPI
        // A line of 7 pt type, a book's last, under its narrow shadow.
        val line = Pages.a4()
        Pages.Print(7f, dpi).line(line, 160, 820, listOf(3, 3, 2, 4, 3))
        assertFalse(blank(Pages.scanned(line, dpi, specks = 25, shadowMm = 15f), dpi))
        // A page of 5 pt type, as a book's notes can be.
        val notes = Pages.a4()
        val tiny = Pages.Print(5f, dpi)
        val random = Random(3)
        for (row in 0 until 40) {
            val words = List(16) { random.nextInt(2, 8) }
            tiny.line(notes, 140, 200 + row * tiny.leading, words)
        }
        assertFalse(blank(Pages.scanned(notes, dpi, specks = 25), dpi))
        // A heading in spaced small capitals, each letter alone and no bigger than dust.
        val heading = Pages.a4()
        Pages.Print(7f, dpi, apart = 4, rising = false).line(heading, 480, 700, listOf(4, 3))
        assertFalse(blank(Pages.scanned(heading, dpi, specks = 25), dpi))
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

    @Test
    fun `a comic's page drawn to its edges in pale colours is kept whole`() {
        // Dark words in the middle of a page drawn edge to edge: pale yellow down its left, a soft
        // gradient from pink to light blue down its right, and maybe a white balloon.
        val words = Pages.text(margin = 120)
        fun drawn(balloon: Boolean) =
            colourPage(words) { x, y ->
                when {
                    balloon && x in 250 until 450 && y in 300 until 500 -> listOf(255, 255, 255)
                    x < 300 -> listOf(255, 245, 150)
                    else ->
                        listOf(250, 195, 215).zip(listOf(200, 220, 250)) { pink, blue ->
                            pink + (blue - pink) * y / 800
                        }
                }
            }
        val comic = PageFixer(Fixes.forComics)

        // With the balloon, the pale colours stand out from its white, the lightest, as paper's;
        // without it, the lightest colour, the yellow, is too tinted to be paper at all.
        for (balloon in listOf(true, false)) {
            val plan = comic.look(drawn(balloon), DPI, rightToLeft = false).single()
            assertEquals("With a balloon: $balloon", Share.Whole, plan.keep)
        }
    }

    @Test
    fun `a comic's page is cropped to its paper, but not where its art runs off the edge`() {
        // Dark words on white paper, and a pale yellow circle running off the page's right edge,
        // which whitening takes for paper.
        val page =
            colourPage(Pages.text(margin = 120)) { x, y ->
                val inCircle = (x - 600) * (x - 600) + (y - 400) * (y - 400) < 100 * 100
                if (inCircle) listOf(255, 245, 150) else listOf(255, 255, 255)
            }

        val keep = PageFixer(Fixes.forComics).look(page, DPI, rightToLeft = false).single().keep

        assertEquals(1f, keep.right)
        assertTrue("keep $keep", keep.left > 0.1f && keep.top > 0.1f && keep.bottom < 0.9f)
    }

    /** A page in colour: [words]' ink, and elsewhere the red, green and blue [colour] gives. */
    private fun colourPage(words: Plane, colour: (x: Int, y: Int) -> List<Int>): Picture {
        val planes = List(3) { Plane(words.width, words.height) }
        for (y in 0 until words.height) {
            for (x in 0 until words.width) {
                val levels = if (words[x, y] < 128) listOf(40, 40, 40) else colour(x, y)
                planes.forEachIndexed { i, plane -> plane[x, y] = levels[i] }
            }
        }
        return Picture(planes)
    }

    private fun look(page: Picture) =
        PageFixer(Fixes()).look(page, DPI, rightToLeft = false).single()

    /** Whether [page], drawn at [dpi], is found blank. */
    private fun blank(page: Plane, dpi: Float) =
        PageFixer(Fixes()).look(Picture(listOf(page)), dpi, rightToLeft = false).single().blank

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
