package io.github.frankgrobbelaar.kendai.cleanup

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GreyPngTest {
    private fun plane(width: Int, height: Int, level: (Int, Int) -> Int) =
        Plane(width, height).apply {
            for (y in 0 until height) for (x in 0 until width) this[x, y] = level(x, y)
        }

    private fun grey(png: ByteArray, x: Int, y: Int): Int {
        val image = ImageIO.read(ByteArrayInputStream(png))
        return image.raster.getSample(x, y, 0)
    }

    @Test
    fun `grey levels are written as they are, a byte a pixel`() {
        // Levels that rise and fall from row to row, as each row is written less the one above.
        val level = { x: Int, y: Int -> (x * 53 + y * 151) % 256 }
        val png = GreyPng.of(plane(7, 5, level), bilevel = false)

        val image = ImageIO.read(ByteArrayInputStream(png))
        assertEquals(7 to 5, image.width to image.height)
        assertEquals(8, image.colorModel.pixelSize)
        for (y in 0 until 5) for (x in 0 until 7) {
            assertEquals(level(x, y), image.raster.getSample(x, y, 0))
        }
    }

    @Test
    fun `black and white is written a bit a pixel, over a width that isn't whole bytes`() {
        val page = plane(11, 2) { x, y -> if ((x + y) % 2 == 0) 255 else 0 }

        val png = GreyPng.of(page, bilevel = true)

        val image = ImageIO.read(ByteArrayInputStream(png))
        assertEquals(1, image.colorModel.pixelSize)
        for (y in 0 until 2) for (x in 0 until 11) {
            assertEquals(if ((x + y) % 2 == 0) 1 else 0, grey(png, x, y))
        }
    }

    @Test
    fun `a black and white page is far smaller than a grey one`() {
        val page = plane(800, 600) { x, y -> if ((x / 7 + y / 5) % 3 == 0) 0 else 255 }

        assertTrue(GreyPng.of(page, bilevel = true).size < GreyPng.of(page, bilevel = false).size)
    }
}
