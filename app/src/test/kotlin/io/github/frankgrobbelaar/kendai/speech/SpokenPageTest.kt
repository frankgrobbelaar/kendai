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
     * sentence's letters and what's between them, as PDFium has them, and its punctuation around
     * them.
     */
    private fun marked(spoken: String, sentence: String, page: String, after: Int = 0): String? {
        val at = spoken.indexOf(sentence, after)
        return drawnRange(Letters.of(spoken), at until at + sentence.length, Letters.of(page))
            ?.let(page::substring)
    }

    @Test
    fun `a sentence is found by its letters, whatever lines the page has them on`() {
        val spoken = "It was the best of times. It was the worst of times."
        val page = page("It was the best of", "times. It was the", "worst of times.")

        assertEquals(
            "It was the best of\r\ntimes.",
            marked(spoken, "It was the best of times.", page),
        )
        assertEquals(
            "It was the\r\nworst of times.",
            marked(spoken, "It was the worst of times.", page),
        )
    }

    @Test
    fun `a word broken across lines, or ligatures, don't stop a sentence being found`() {
        val spoken = "The first floor of the garden house."
        val page = page("The ﬁrst ﬂoor of the gar-", "den house.")
        val soft = page("The first floor of the gar\u0002", "den house.")

        assertEquals(
            "The ﬁrst ﬂoor of the gar-\r\nden house.",
            marked(spoken, spoken, page),
        )
        assertEquals(
            "The first floor of the gar\u0002\r\nden house.",
            marked(spoken, spoken, soft),
        )
    }

    @Test
    fun `whatever their case and accents`() {
        val spoken = "Café society."
        val page = page("CAFÉ SOCIETY.")

        assertEquals("CAFÉ SOCIETY.", marked(spoken, spoken, page))
    }

    @Test
    fun `a sentence whose words come more than once on the page is found by what's around it`() {
        val lines = listOf("“Will you come?”", "“Yes.”", "“Now?”", "“Yes.”")
        val spoken = lines.joinToString("\n")
        val page = page(*lines.toTypedArray())
        val second = spoken.lastIndexOf("Yes")

        val range = drawnRange(Letters.of(spoken), second until second + 3, Letters.of(page))

        assertEquals(page.lastIndexOf("Yes") until page.lastIndexOf("Yes") + 3, range)
    }

    @Test
    fun `a heading that's the running head too is found where it's a heading`() {
        // Read aloud, the running head and the page number are left out.
        val spoken = "Chapter One\nIt was a dark night."
        val page = page("Chapter One 12", "Chapter One", "It was a dark night.")

        val range = drawnRange(Letters.of(spoken), 0 until "Chapter One".length, Letters.of(page))

        val heading = page.indexOf("Chapter One", 1)
        assertEquals(heading until heading + "Chapter One".length, range)
    }

    @Test
    fun `a sentence whose drop cap PDFium reads apart from it is found without it`() {
        val spoken = "Chapter One\nThe night was dark."
        val page = page("T", "Chapter One", "he night was dark.")

        assertEquals("he night was dark.", marked(spoken, "The night was dark.", page))
    }

    @Test
    fun `a sentence is marked from its opening quote through its closing punctuation`() {
        val spoken = "“Will you come?” she asked. “Yes.” The sage grew tall."
        val page = page("“Will you come?” she", "asked. “Yes.” The sage grew tall.")

        assertEquals("“Yes.”", marked(spoken, "“Yes.”", page))
        assertEquals("The sage grew tall.", marked(spoken, "The sage grew tall.", page))
        assertEquals(
            "“Will you come?” she\r\nasked.",
            marked(spoken, "“Will you come?” she asked.", page),
        )
    }

    @Test
    fun `punctuation the page doesn't have next to the sentence isn't marked`() {
        // PDFium can read a full stop drawn apart from its word on a line of its own.
        val page = page("“The end", ".")

        assertEquals("“The end", marked("“The end.”", "“The end.”", page))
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
    fun `a page is read a sentence at a time, each on a line of its own`() {
        val spoken = SpokenPage(listOf(listOf("One.", "Two."), listOf("Three.")))

        assertEquals(listOf("One.", "Two.", "Three."), spoken.sentences)
        assertEquals("One.\nTwo.\nThree.", spoken.text)
    }

    @Test
    fun `a sentence is found in the one its locator names, after the text before it there`() {
        // Readium can read what kendai takes for one sentence as two.
        val spoken = SpokenPage(listOf(listOf("Yes.", "Yes."), listOf("Yes. No. Yes.")))

        assertEquals(5 until 9, spoken.rangeOf(1, before = "", highlight = "Yes."))
        assertEquals(19 until 23, spoken.rangeOf(2, before = "Yes. No. ", highlight = "Yes."))
        assertEquals(10 until 14, spoken.rangeOf(2, before = "Elsewhere. ", highlight = "Yes."))
    }

    @Test
    fun `without its sentence, a sentence is found where it first comes on the page`() {
        val spoken = SpokenPage(listOf(listOf("One.", "Two."), listOf("Two.", "Three.")))

        assertEquals(5 until 9, spoken.rangeOf(null, before = "", highlight = "Two."))
        assertEquals(5 until 9, spoken.rangeOf(7, before = "", highlight = "Two."))
        assertNull(spoken.rangeOf(1, before = "", highlight = "Four."))
    }

    @Test
    fun `a paragraph is read from its first sentence`() {
        val spoken = SpokenPage(listOf(listOf("One.", "Two."), listOf("Three.", "Four.")))

        assertEquals(0, spoken.paragraphStartAt(spoken.text.indexOf("Two.")))
        assertEquals(2, spoken.paragraphStartAt(spoken.text.indexOf("Three.")))
        assertEquals(2, spoken.paragraphStartAt(spoken.text.indexOf("Four.") + 2))
    }
}
