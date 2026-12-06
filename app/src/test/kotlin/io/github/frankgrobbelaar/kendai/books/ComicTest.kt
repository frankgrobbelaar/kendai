package io.github.frankgrobbelaar.kendai.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComicTest {
    @Test
    fun `ComicInfo's fields are the root's children, even those holding elements of their own`() {
        val fields =
            comicInfoOf(
                """<?xml version="1.0"?>
                <ComicInfo>
                  <Title>Slumberland</Title>
                  <Pages><Page Image="0" Type="FrontCover"><Note>cover</Note></Page></Pages>
                  <Manga>YesAndRightToLeft</Manga>
                </ComicInfo>"""
            )

        assertEquals("Slumberland", fields["Title"])
        assertEquals("YesAndRightToLeft", fields["Manga"])
        assertNull(fields["Note"])
    }

    @Test
    fun `a broken ComicInfo gives the fields before the break`() {
        val fields = comicInfoOf("<ComicInfo><Series>Little Nemo</Series><Number>1</Num")

        assertEquals("Little Nemo", fields["Series"])
    }

    @Test
    fun `a comic's title is its own, or else its series and number`() {
        assertEquals(
            "Slumberland",
            comicTitleOf(mapOf("Title" to "Slumberland", "Series" to "Nemo")),
        )
        assertEquals(
            "Little Nemo 1",
            comicTitleOf(mapOf("Title" to " ", "Series" to "Little Nemo", "Number" to "1")),
        )
        assertNull(comicTitleOf(emptyMap()))
    }

    @Test
    fun `a comic's pages are its pictures, in the order their names number them`() {
        val files =
            listOf(
                "ch2/page1.png",
                "ch1/page10.jpg",
                "__MACOSX/ch1/._page2.jpg",
                "ch1/.thumbnail.jpg",
                "ComicInfo.xml",
                "ch1/page2.JPG",
                "notes.txt",
            )

        assertEquals(
            listOf("ch1/page2.JPG", "ch1/page10.jpg", "ch2/page1.png"),
            comicPagesOf(files),
        )
        assertTrue(isComicInfo("comicinfo.xml"))
        assertFalse(isComicPage("Covers/.hidden.png"))
    }
}
