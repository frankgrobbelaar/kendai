package io.github.frankgrobbelaar.kendai.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaceTest {
    private var time = 0L
    private val timer = PageTimer { time }

    private fun after(seconds: Int) {
        time += seconds * 1_000L
    }

    @Test
    fun `an average reader's pace comes first, and each page timed moves it a tenth of the way`() {
        val pace = Pace()
        assertEquals(36.0, pace.secondsPerPage, 0.0)
        assertEquals(0.6, pace.minutesPerPage, 1e-9)

        assertEquals(38.4, pace.learned(60.0).secondsPerPage, 1e-9)
        // A chapter's worth of slow pages brings it most of the way to the reader's own.
        val slow = (1..40).fold(pace) { learning, _ -> learning.learned(60.0) }
        assertEquals(60.0, slow.secondsPerPage, 1.0)
    }

    @Test
    fun `a page is timed from the turn that brought the reader to it till they read on`() {
        timer.on(10, Move.LaidOut)
        after(seconds = 50)
        // The page the book opened on may have been partly read before, so it isn't timed.
        assertNull(timer.on(11, Move.Moved))
        after(seconds = 20)
        assertNull(timer.on(11, Move.Stayed))
        after(seconds = 20)

        assertEquals(40.0, timer.on(12, Move.Moved)!!, 0.0)
    }

    @Test
    fun `a screen holding a few pages shares its time among them`() {
        timer.on(10, Move.Moved)
        after(seconds = 60)

        assertEquals(20.0, timer.on(13, Move.Moved)!!, 0.0)
    }

    @Test
    fun `skimming, putting the book down, going back and jumping ahead don't count`() {
        timer.on(10, Move.Moved)
        after(seconds = 2)
        assertNull(timer.on(11, Move.Moved))
        after(seconds = 600)
        assertNull(timer.on(12, Move.Moved))
        after(seconds = 30)
        assertNull(timer.on(11, Move.Moved))
        after(seconds = 30)
        assertNull(timer.on(40, Move.Moved))
        after(seconds = 30)
        // Timed again from the page jumped to.
        assertEquals(30.0, timer.on(41, Move.Moved)!!, 0.0)
    }

    @Test
    fun `the book laid out again, or the timing lost, times afresh from the next page`() {
        timer.on(10, Move.Moved)
        after(seconds = 30)
        assertNull(timer.on(11, Move.LaidOut))
        after(seconds = 30)
        assertNull(timer.on(12, Move.Moved))
        after(seconds = 30)
        assertEquals(30.0, timer.on(13, Move.Moved)!!, 0.0)

        timer.lost()
        after(seconds = 30)

        assertNull(timer.on(14, Move.Moved))
        after(seconds = 25)
        assertEquals(25.0, timer.on(15, Move.Moved)!!, 0.0)
    }
}
