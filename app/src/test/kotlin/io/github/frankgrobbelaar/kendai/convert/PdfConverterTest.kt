package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.PDF_AUTHORS
import io.github.frankgrobbelaar.kendai.library.authorsIn
import org.junit.Assert.assertEquals
import org.junit.Test

class PdfConverterTest {
    private fun authorsOf(author: String?): List<String> =
        PdfConverter.detailsOf("A Book", author, emptyList()).authors

    @Test
    fun `a converted PDF names the authors the library lists the PDF under`() {
        assertEquals(
            listOf("Neil Gaiman", "Terry Pratchett"),
            authorsOf("Neil Gaiman and Terry Pratchett"),
        )
        assertEquals(listOf("Doyle, Arthur Conan"), authorsOf("Doyle, Arthur Conan"))
        assertEquals(
            listOf("Ada Lovelace", "Charles Babbage"),
            authorsOf(" Ada Lovelace ;Charles Babbage;"),
        )
        assertEquals(emptyList<String>(), authorsOf(null))
        val lines =
            listOf("Simon and Garfunkel", "Le Guin, Ursula K.", "Terry Pratchett & Neil Gaiman")
        for (line in lines) {
            assertEquals(line, authorsIn(line, PDF_AUTHORS).map { it.name }, authorsOf(line))
        }
    }
}
