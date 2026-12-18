package io.github.frankgrobbelaar.kendai.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where a book is laid out, as it opens or as the phone turns, isn't a move; another page after it
 * is, and only then is the reader's place where they read on to.
 */
class MovesTest {
    private var turns = 0
    private var now = 0L
    private val moves = Moves<String>(turns = { turns }, now = { now })

    @Test
    fun `where the book opens is where it's laid out, and so is a page either side, at once`() {
        assertEquals(Move.LaidOut, moves.on(180, "180"))
        assertTrue(moves.laidOut("180"))
        now += 1_000
        assertEquals(Move.Stayed, moves.on(180, "180"))
        assertTrue(moves.laidOut("180"))
        assertEquals(Move.LaidOut, moves.on(179, "179"))
        assertTrue(moves.laidOut("179"))

        assertEquals(Move.Moved, moves.on(180, "180"))
        assertFalse(moves.laidOut("180"))
        assertEquals(Move.Moved, moves.on(179, "179"))
    }

    @Test
    fun `a jump is the reader's move, however soon after the book was laid out`() {
        moves.on(180, "180")
        moves.jumped()

        assertFalse(moves.laidOut("180"))
        assertEquals(Move.Moved, moves.on(181, "181"))
        assertFalse(moves.laidOut("181"))
    }

    @Test
    fun `a screen further down the page is the reader's, though it's on the same page`() {
        moves.on(180, "180")

        assertEquals(Move.Stayed, moves.on(180, "180, further down"))
        assertFalse(moves.laidOut("180, further down"))
    }

    @Test
    fun `a page turned once the book is laid out, or further than a page, is moved`() {
        moves.on(180, "180")
        now += 3_000

        assertEquals(Move.Moved, moves.on(181, "181"))

        moves.on(182, "182")
        turns++
        moves.on(182, "182")

        assertEquals(Move.Moved, moves.on(184, "184"))
        assertFalse(moves.laidOut("184"))
    }

    @Test
    fun `turned, the book comes out on the reader's page or one either side of it`() {
        moves.on(180, "180")
        now += 60_000
        moves.on(182, "182")

        turns++
        // Said where the reader was, then laid out a page back.
        assertEquals(Move.LaidOut, moves.on(182, "182"))
        now += 1_000
        assertEquals(Move.LaidOut, moves.on(181, "181"))
        assertTrue(moves.laidOut("181"))
        assertEquals(Move.Moved, moves.on(182, "182"))
    }

    @Test
    fun `back from the background, where nothing was laid out anew, a page on is a move`() {
        moves.on(180, "180")

        moves.cameBack()

        assertEquals(Move.Moved, moves.on(181, "181"))
    }
}
