package io.github.frankgrobbelaar.kendai.convert

import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class OnePassTest {
    @Test
    fun `each match is replaced, next to another or empty, and a text with none is kept`() {
        val plain = "nothing to see"

        assertEquals("[a]-[b][c]", Regex("[a-c]").replaceIn("a-bc") { "[${it.value}]" })
        assertEquals("<>x<>y<>", Regex("").replaceIn("xy") { "<>" })
        assertSame(plain, Regex("z").replaceIn(plain) { "!" })
    }

    @Test
    fun `a group that took no part in a match is empty`() {
        assertEquals("a,|,b", Regex("(a)|(b)").replaceIn("a|b") { "${it[1]},${it[2]}" })
    }

    @Test
    fun `each match is found in turn, where it is`() {
        val found = mutableListOf<Pair<String, IntRange>>()

        Regex("""\d+""").forEachIn("a1b22c333") { found += it.value to it.range }

        assertEquals(listOf("1" to 1..1, "22" to 3..4, "333" to 6..8), found)
    }

    @Test
    fun `a pass tells how far it's got as it goes far, or finds many, and at the end of a long one`() {
        val far = (".".repeat(TICK_CHARS - 1) + ";").repeat(4)
        val many = ";".repeat(3 * REPORT_EVERY)
        val none = ".".repeat(TICK_CHARS)
        for ((text, ticks) in listOf(far to 4, many to 3, none to 1)) {
            var replacing = 0
            var finding = 0

            Regex(";").replaceIn(text, tick = { replacing++ }) { "," }
            Regex(";").forEachIn(text, tick = { finding++ }) {}

            assertEquals(ticks, replacing)
            assertEquals(ticks, finding)
        }
    }

    @Test
    fun `a pass stops when its tick throws, as Cancel's does, after a few matches more at most`() {
        val text = ";".repeat(10 * REPORT_EVERY)
        var replaced = 0
        var found = 0

        assertThrows(CancellationException::class.java) {
            Regex(";").replaceIn(text, tick = { throw CancellationException() }) {
                replaced++
                ","
            }
        }
        assertThrows(CancellationException::class.java) {
            Regex(";").forEachIn(text, tick = { throw CancellationException() }) { found++ }
        }

        assertEquals(REPORT_EVERY, replaced)
        assertEquals(REPORT_EVERY, found)
    }
}
