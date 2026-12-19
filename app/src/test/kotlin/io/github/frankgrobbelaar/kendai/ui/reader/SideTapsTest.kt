package io.github.frankgrobbelaar.kendai.ui.reader

import io.github.frankgrobbelaar.kendai.TapSides
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a tap at each side of the page does, as Settings has the sides. */
class SideTapsTest {
    @Test
    fun `each way of taking taps turns the pages its way, in a book read either way`() {
        // The turns a tap at the left and the right make, going on or back.
        val turns =
            TapSides.entries.associateWith { sides ->
                listOf(false, true).map { rightToLeft ->
                    listOf(0.1f, 0.5f, 0.9f).map { x ->
                        sides.turnAt(x)?.isForward(rightToLeft)?.let { if (it) "on" else "back" }
                    }
                }
            }

        assertEquals(
            mapOf(
                TapSides.Sides to listOf(listOf("back", null, "on"), listOf("on", null, "back")),
                TapSides.Reversed to listOf(listOf("on", null, "back"), listOf("back", null, "on")),
                TapSides.BothOn to listOf(listOf("on", null, "on"), listOf("on", null, "on")),
                TapSides.Neither to listOf(listOf(null, null, null), listOf(null, null, null)),
            ),
            turns,
        )
    }
}
