package io.github.frankgrobbelaar.kendai.library

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The asks for a look: answered together by one look, which is the only one they bring. */
class LookAsksTest {
    private val asks = LookAsks()

    @Test
    fun `asks made together are taken together, with the servers they name`() {
        val first = asks.ask(setOf("nas"))
        val second = asks.ask(setOf("box"))

        val taken = asks.take()

        assertEquals(listOf(first, second), taken.answered)
        assertEquals(setOf("nas", "box"), taken.servers)
        assertEquals(Asked(emptyList(), emptySet()), asks.take())
    }

    @Test
    fun `taking asks takes the signals they sent, so no empty look follows`() {
        // As when a second ask lands after the loop has been told of the first, but before it takes
        // them: the look it takes them for answers both.
        asks.ask(emptySet())
        asks.ask(emptySet())

        asks.take()

        assertFalse(asks.signalled())
    }

    @Test
    fun `an ask after the others were taken brings a look of its own`() {
        asks.ask(emptySet())
        asks.take()

        val later = asks.ask(setOf("nas"))

        assertTrue(asks.signalled())
        assertEquals(Asked(listOf(later), setOf("nas")), asks.take())
    }

    @Test
    fun `the next look waits for an ask`() = runTest {
        val answer = asks.ask(setOf("nas"))

        val asked = asks.next()

        assertEquals(listOf(answer), asked.answered)
        assertFalse(asks.signalled())
    }
}
