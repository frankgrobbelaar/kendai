package io.github.frankgrobbelaar.kendai.library

import org.junit.Assert.assertEquals
import org.junit.Test

class MigratedAuthorsTest {
    @Test
    fun `version 10 parts a comic's authors by commas and a PDF's by semicolons alone`() {
        assertEquals(
            listOf("Alan Moore", "Dave Gibbons"),
            MigratedAuthors.ofVersion10(" Alan Moore,Dave  Gibbons, alan moore", "Cbz"),
        )
        assertEquals(
            listOf("Doyle, Arthur Conan", "Joseph Bell"),
            MigratedAuthors.ofVersion10("Doyle, Arthur Conan; Joseph Bell", "Pdf"),
        )
        // As kendai parted them then, however it parts them now.
        assertEquals(
            listOf("Neil Gaiman and Terry Pratchett"),
            MigratedAuthors.ofVersion10("Neil Gaiman and Terry Pratchett", "Pdf"),
        )
        assertEquals(listOf("Smith; Jones"), MigratedAuthors.ofVersion10("Smith; Jones", "Epub"))
        assertEquals(emptyList<String>(), MigratedAuthors.ofVersion10("  ", "Pdf"))
    }

    @Test
    fun `version 15 parts a PDF's authors listed with commas or and, if each is a whole name`() {
        assertEquals(
            listOf("Neil Gaiman", "Terry Pratchett"),
            MigratedAuthors.ofVersion15("Neil Gaiman and Terry Pratchett"),
        )
        assertEquals(
            listOf("Jane Austen", "Charlotte Brontë", "Emily Brontë"),
            MigratedAuthors.ofVersion15("Jane Austen, Charlotte Brontë, & Emily Brontë"),
        )
        for (name in
            listOf(
                "Doyle, Arthur Conan",
                "Le Guin, Ursula K.",
                "Le Guin, Ursula Kroeber",
                "Jane Doe, Product Manager",
                "Simon and Garfunkel",
            )) {
            assertEquals(listOf(name), MigratedAuthors.ofVersion15(name))
        }
    }
}
