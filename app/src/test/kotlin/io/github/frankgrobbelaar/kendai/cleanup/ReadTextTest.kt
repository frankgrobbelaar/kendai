package io.github.frankgrobbelaar.kendai.cleanup

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadTextTest {
    @Test
    fun `a big page drawn under 200 dpi to fit a page's pixels is read with no more of them`() =
        runTest {
            // An A1 page, 594 by 841 mm, drawn at 108 dpi to fit 9 million pixels, and a page 2 by
            // 3 inches at 150 dpi, scaled up to 300, which a device with less memory allows only
            // half as far.
            val a1 = Plane(2520, 3567)
            val small = Plane(300, 450)
            val engine = FakeRecogniser()

            readText(engine, a1, 108f, MOST_PIXELS) {}
            readText(engine, small, 150f, MOST_PIXELS) {}
            readText(engine, small, 150f, small.width * small.height * 9 / 4) {}

            val read =
                listOf(
                    FakeRecogniser.Read(2520, 3567, 108f),
                    FakeRecogniser.Read(600, 900, 300f),
                    FakeRecogniser.Read(450, 675, 225f),
                )
            assertEquals(read, engine.pages)
        }
}
