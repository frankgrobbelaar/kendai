package io.github.frankgrobbelaar.kendai.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpokenPageTest {
    /**
     * A page's text as PDFium reads it: its [lines], a carriage return and a new line after each.
     */
    private fun page(vararg lines: String) = lines.joinToString("\r\n")

    /**
     * What of [page] is marked for the [sentence] of [spoken], a page's text read aloud: the
     * sentence's letters and what's between them, as PDFium has them.
     */
    private fun marked(spoken: String, sentence: String, page: String, after: Int = 0): String? {
        val at = spoken.indexOf(sentence, after)
        return drawnRange(spoken, at until at + sentence.length, page)?.let(page::substring)
    }

    @Test
    fun `a sentence is found by its letters, whatever lines the page has them on`() {
        val spoken = "It was the best of times. It was the worst of times."
        val page = page("It was the best of", "times. It was the", "worst of times.")

        assertEquals(
            "It was the best of\r\ntimes",
            marked(spoken, "It was the best of times.", page),
        )
        assertEquals(
            "It was the\r\nworst of times",
            marked(spoken, "It was the worst of times.", page),
        )
    }

    @Test
    fun `a word broken across lines, or ligatures, don't stop a sentence being found`() {
        val spoken = "The first floor of the garden house."
        val page = page("The ﬁrst ﬂoor of the gar-", "den house.")
        val soft = page("The first floor of the gar\u0002", "den house.")

        assertEquals(
            "The ﬁrst ﬂoor of the gar-\r\nden house",
            marked(spoken, spoken, page),
        )
        assertEquals("The first floor of the gar\u0002\r\nden house", marked(spoken, spoken, soft))
    }

    @Test
    fun `whatever their case and accents`() {
        val spoken = "Café society."
        val page = page("CAFE\u0301 SOCIETY.")

        assertEquals("CAFE\u0301 SOCIETY", marked(spoken, spoken, page))
    }

    @Test
    fun `a sentence whose words come more than once on the page is found by what's around it`() {
        val lines = listOf("“Will you come?”", "“Yes.”", "“Now?”", "“Yes.”")
        val spoken = lines.joinToString("\n")
        val page = page(*lines.toTypedArray())
        val second = spoken.lastIndexOf("Yes")

        val range = drawnRange(spoken, second until second + 3, page)

        assertEquals(page.lastIndexOf("Yes") until page.lastIndexOf("Yes") + 3, range)
    }

    @Test
    fun `a heading that's the running head too is found where it's a heading`() {
        // Read aloud, the running head and the page number are left out.
        val spoken = "Chapter One\nIt was a dark night."
        val page = page("Chapter One 12", "Chapter One", "It was a dark night.")

        val range = drawnRange(spoken, 0 until "Chapter One".length, page)

        val heading = page.indexOf("Chapter One", 1)
        assertEquals(heading until heading + "Chapter One".length, range)
    }

    @Test
    fun `a sentence whose drop cap PDFium reads apart from it is found without it`() {
        val spoken = "Chapter One\nThe night was dark."
        val page = page("T", "Chapter One", "he night was dark.")

        assertEquals("he night was dark", marked(spoken, "The night was dark.", page))
    }

    @Test
    fun `a sentence that isn't on the page, or has no letters, isn't found`() {
        val page = page("Nothing like it here.")

        assertNull(marked("Something else.", "Something else.", page))
        assertNull(marked("Nothing like it here. …", "…", page))
    }

    @Test
    fun `a letter outside Unicode's first plane is marked whole`() {
        // Mathematical bold capitals, each two of a string's characters.
        val page = page("Bold 𝐀𝐁")

        assertEquals("𝐀𝐁", marked("Bold AB", "AB", page))
    }

    @Test
    fun `a sentence is found in the paragraph its locator names, after the text before it`() {
        val spoken = SpokenPage(listOf("Yes. Yes.", "Yes. No. Yes."))

        assertEquals(10 until 14, spoken.rangeOf(1, before = "", highlight = "Yes."))
        assertEquals(19 until 23, spoken.rangeOf(1, before = "Yes. No. ", highlight = "Yes."))
        assertEquals(5 until 9, spoken.rangeOf(0, before = "Yes. ", highlight = "Yes."))
    }

    @Test
    fun `without its paragraph, a sentence is found where it first comes on the page`() {
        val spoken = SpokenPage(listOf("One. Two.", "Two. Three."))

        assertEquals("One. Two.\nTwo. Three.", spoken.text)
        assertEquals(5 until 9, spoken.rangeOf(null, before = "", highlight = "Two."))
        assertEquals(5 until 9, spoken.rangeOf(7, before = "", highlight = "Two."))
        assertNull(spoken.rangeOf(1, before = "", highlight = "Four."))
    }
}
