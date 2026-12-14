package io.github.frankgrobbelaar.kendai.cleanup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaneTest {
    /** A 3 by 2 plane: 1 2 3 above 4 5 6. */
    private fun small() = Plane(3, 2, byteArrayOf(1, 2, 3, 4, 5, 6))

    @Test
    fun `a quarter turn clockwise puts the left column along the top`() {
        val turned = small().turned(1)
        assertEquals(2, turned.width)
        assertEquals(3, turned.height)
        assertArrayEquals(byteArrayOf(4, 1, 5, 2, 6, 3), turned.levels)
    }

    @Test
    fun `half a turn and three quarters turn it round`() {
        assertArrayEquals(byteArrayOf(6, 5, 4, 3, 2, 1), small().turned(2).levels)
        assertArrayEquals(byteArrayOf(3, 6, 2, 5, 1, 4), small().turned(3).levels)
        assertArrayEquals(small().levels, small().turned(4).levels)
        assertArrayEquals(small().turned(3).levels, small().turned(-1).levels)
    }

    @Test
    fun `cropping keeps the part asked for`() {
        val part = small().cropped(1, 0, 3, 2)
        assertEquals(2, part.width)
        assertArrayEquals(byteArrayOf(2, 3, 5, 6), part.levels)
    }

    @Test
    fun `shrinking averages each block`() {
        val plane = Plane(4, 2, byteArrayOf(0, 100, 50, 50, 100, 0, 50, 50))
        val small = plane.shrunk(2)
        assertEquals(2, small.width)
        assertEquals(1, small.height)
        assertEquals(50, small[0, 0])
        assertEquals(50, small[1, 0])
    }

    @Test
    fun `otsu splits ink from paper`() {
        val histogram = IntArray(LEVELS)
        histogram[40] = 300
        histogram[45] = 200
        histogram[220] = 4000
        histogram[230] = 3000
        val threshold = otsu(histogram)
        assertTrue("threshold $threshold", threshold in 46..220)
    }

    @Test
    fun `blurring leaves a flat plane flat and softens an edge`() {
        val flat = Plane(20, 20).apply { levels.fill(120.toByte()) }
        assertTrue(flat.blurred(1.5f).levels.all { (it.toInt() and 0xFF) == 120 })
        val edge = Plane(20, 1).apply { for (x in 10 until 20) this[x, 0] = WHITE }
        val soft = edge.blurred(1.5f)
        assertTrue(soft[9, 0] in 1 until WHITE)
        assertEquals(0, soft[0, 0])
        assertEquals(WHITE, soft[19, 0])
    }

    @Test
    fun `levelling by nothing changes nothing, and fills the corners turned in`() {
        val page = Pages.text(width = 200, height = 200)
        assertArrayEquals(page.levels, page.levelled(0f, WHITE).levels)
        val turned = Pages.blank(width = 200, height = 200, paper = 100).levelled(5f, WHITE)
        assertEquals(WHITE, turned[0, 0])
        assertTrue(turned[100, 100] in 90..110)
    }

    @Test
    fun `sharpening darkens ink beside paper and leaves flat paper alone`() {
        val page =
            Plane(30, 1).apply {
                levels.fill(200.toByte())
                for (x in 15 until 30) this[x, 0] = 80
            }
        val sharp = page.sharpened(1f, 1f)
        assertTrue(sharp[15, 0] < 80)
        assertTrue(sharp[14, 0] > 200)
        assertEquals(200, sharp[2, 0])
    }

    @Test
    fun `a grey picture made from colours keeps one plane, a coloured one three`() {
        val grey = Picture.of(4, 4) { _, row -> row.fill(0xFF808080.toInt()) }
        assertTrue(grey.grey)
        assertEquals(128, grey.planes[0][1, 1])
        val red = Picture.of(4, 4) { _, row -> row.fill(0xFFCC2020.toInt()) }
        assertEquals(3, red.planes.size)
        val row = IntArray(4)
        red.argbRow(0, row)
        assertEquals(0xFFCC2020.toInt(), row[0])
    }

    @Test
    fun `see-through pixels are taken on white`() {
        val clear = Picture.of(2, 2) { _, row -> row.fill(0x00000000) }
        assertEquals(WHITE, clear.planes[0][0, 0])
    }
}
