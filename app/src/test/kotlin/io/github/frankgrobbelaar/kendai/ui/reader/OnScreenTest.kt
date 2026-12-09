package io.github.frankgrobbelaar.kendai.ui.reader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnScreenTest {
    @Test
    fun `a place is on a screen from its start up to where the next screen starts`() {
        assertTrue(onScreen(0.2, start = 0.2, end = 0.4))
        assertTrue(onScreen(0.39, start = 0.2, end = 0.4))
        assertFalse(onScreen(0.4, start = 0.2, end = 0.4))
        assertFalse(onScreen(0.19, start = 0.2, end = 0.4))
        // The chapter's last screen holds its end.
        assertTrue(onScreen(1.0, start = 0.8, end = 1.0))
    }

    @Test
    fun `a right-to-left chapter's screens run backwards, its first one down to its start`() {
        // Readium says a screen there starts at its larger number, where a place marked on it is.
        assertTrue(onScreen(0.4, start = 0.4, end = 0.2))
        assertTrue(onScreen(0.21, start = 0.4, end = 0.2))
        assertFalse(onScreen(0.2, start = 0.4, end = 0.2))
        assertFalse(onScreen(0.41, start = 0.4, end = 0.2))
        assertTrue(onScreen(0.0, start = 0.2, end = 0.0))
        assertTrue(onScreen(1.0, start = 1.0, end = 0.8))
    }

    @Test
    fun `a place a pixel off where a screen starts is on that screen, and only that one`() {
        // A right-to-left chapter of twelve screens, as Readium had it, marked a pixel off.
        val marked = 0.16674382716049385

        assertTrue(onScreen(marked, start = 0.16666666666666663, end = 0.08333333333333331))
        assertFalse(onScreen(marked, start = 0.25, end = 0.16666666666666663))
    }
}
