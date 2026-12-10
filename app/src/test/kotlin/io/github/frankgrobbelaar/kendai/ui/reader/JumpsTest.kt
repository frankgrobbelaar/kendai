package io.github.frankgrobbelaar.kendai.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JumpsTest {
    @Test
    fun `Back goes to where the latest jump started, then the one before`() {
        val jumps =
            Jumps<String>()
                .jumping("chapter 1", fromPage = 3)
                .arrived(page = 120)
                .jumping("chapter 9", fromPage = 121)
                .arrived(page = 300)

        assertEquals(Jump("chapter 9", fromPage = 121, landedOn = 300), jumps.latest)
        assertEquals(Jump("chapter 1", fromPage = 3, landedOn = 120), jumps.back().latest)
        assertNull(jumps.back().back().latest)
    }

    @Test
    fun `reading on more than a few pages from where a jump landed forgets the jumps`() {
        val landed = Jumps<String>().jumping("chapter 1", fromPage = 3).arrived(page = 120)

        assertEquals(landed, landed.movedTo(125).movedTo(115))
        assertNull(landed.movedTo(126).latest)
        assertNull(landed.movedTo(114).latest)
    }

    @Test
    fun `how far the reader can read on is the jump's own, as it was when the jump was made`() {
        // A guide's jumps count in lines: five screens of 60 lines when the jump was made.
        val landed =
            Jumps<String>().jumping("line 100", fromPage = 100, readOn = 300).arrived(page = 30_000)

        assertEquals(landed, landed.movedTo(30_300).movedTo(29_700))
        assertNull(landed.movedTo(30_301).latest)
        assertEquals(
            Jump("line 100", fromPage = 100, landedOn = 30_000, readOn = 300),
            landed.latest,
        )
    }

    @Test
    fun `the pages a jump passes on its way don't count as reading on`() {
        val going = Jumps<String>().jumping("chapter 1", fromPage = 3)

        val landed = going.movedTo(1).movedTo(400).arrived(page = 120)

        assertEquals(Jump("chapter 1", fromPage = 3, landedOn = 120), landed.latest)
    }

    @Test
    fun `nor do the pages Back passes on its way`() {
        val twoJumps =
            Jumps<String>()
                .jumping("chapter 1", fromPage = 3)
                .arrived(page = 120)
                .jumping("chapter 9", fromPage = 122)
                .arrived(page = 300)

        val back = twoJumps.back().movedTo(1).arrived(page = 122)

        assertEquals(Jump("chapter 1", fromPage = 3, landedOn = 120), back.latest)
        assertNull(back.movedTo(130).latest)
    }

    @Test
    fun `a jump made while the last is still on its way goes back to where that started`() {
        val jumps =
            Jumps<String>()
                .jumping("chapter 1", fromPage = 3)
                .jumping("halfway", fromPage = 60)
                .arrived(page = 60)
                .arrived(page = 200)

        assertEquals(Jump("chapter 1", fromPage = 3, landedOn = 200), jumps.latest)
        assertNull(jumps.back().latest)
    }

    @Test
    fun `a jump that lands on the page it started from is forgotten`() {
        val landed = Jumps<String>().jumping("chapter 1", fromPage = 3).arrived(page = 120)

        val nowhere = landed.jumping("a note on the page", fromPage = 120).arrived(page = 120)

        assertEquals(landed, nowhere)
    }

    @Test
    fun `a jump elsewhere on the page it started from is kept, as a find down a long line is`() {
        val elsewhere =
            Jumps<String>().jumping("line 10", fromPage = 10).arrived(page = 10, elsewhere = true)

        assertEquals("line 10", elsewhere.latest?.from)
        assertEquals(10, elsewhere.latest?.landedOn)
    }

    @Test
    fun `Back before a jump gets there leaves nothing to go back to, and the next jump counts`() {
        val back =
            Jumps<String>()
                .jumping("chapter 1", fromPage = 3)
                .back()
                .arrived(page = 120)
                .arrived(page = 3)

        assertNull(back.latest)
        assertEquals(
            Jump("chapter 9", fromPage = 3, landedOn = 300),
            back.jumping("chapter 9", fromPage = 3).arrived(page = 300).latest,
        )
    }

    @Test
    fun `jumps that landed are kept while kendai is stopped, and read back as they were`() {
        val from = buildString {
            appendLine("a place written")
            append("over two lines")
        }
        val jumps =
            Jumps<String>()
                .jumping("chapter 1", fromPage = 3)
                .arrived(page = 120)
                .jumping(from, fromPage = 121, readOn = 240)
                .arrived(page = 300)

        assertEquals(jumps.made, jumpsKept(keptJumps(jumps) { it }) { it }.made)
    }

    @Test
    fun `a jump on its way isn't kept, nor one that can't be read back`() {
        val going =
            Jumps<String>()
                .jumping("chapter 1", fromPage = 3)
                .arrived(page = 120)
                .jumping("chapter 9", fromPage = 121)

        val kept = keptJumps(going) { it }

        assertEquals(
            listOf(Jump("chapter 1", fromPage = 3, landedOn = 120)),
            jumpsKept(kept + "not a jump") { it }.made,
        )
        assertEquals(emptyList<Jump<String>>(), jumpsKept<String>(kept) { null }.made)
        assertEquals(emptyList<Jump<String>>(), jumpsKept<String>(null) { it }.made)
    }

    @Test
    fun `only the latest twenty jumps are kept`() {
        val jumps =
            (1..25).fold(Jumps<Int>()) { jumps, page ->
                jumps.jumping(page, fromPage = page).arrived(page + 100)
            }

        val backs = generateSequence(jumps) { it.back().takeIf { back -> back.latest != null } }

        assertEquals(20, backs.count())
        assertEquals(6, backs.last().latest?.from)
    }
}
