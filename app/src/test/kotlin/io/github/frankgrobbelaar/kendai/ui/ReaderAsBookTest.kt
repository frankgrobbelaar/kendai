package io.github.frankgrobbelaar.kendai.ui

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.asBookKeyOf
import io.github.frankgrobbelaar.kendai.places.carryAsBookOver
import io.github.frankgrobbelaar.kendai.savedSoon
import io.github.frankgrobbelaar.kendai.ui.reader.Rendition
import io.github.frankgrobbelaar.kendai.ui.reader.Selected
import java.io.File
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner

/** A guide read as a book, in the reader of reflowed books. */
@RunWith(RobolectricTestRunner::class)
class ReaderAsBookTest : ReaderTests() {
    @Test
    fun `a guide read as a book keeps what's chosen in it by its key as a book, not the guide's`() =
        readingTest {
            val guide = File(folder.root, "Fox_tales.txt").apply { writeText(TALE) }
            val reader = reader(guide, title = "Fox tales", asBook = true)

            val reading = reader.reading()
            assertEquals("Fox tales", reading.title)
            assertTrue(reading.rendition is Rendition.Reflowed)

            reader.setScroll(true)
            savedSoon { places.scrollOf(asBookKeyOf("fingerprint")) == true }
            assertNull(places.scrollOf("fingerprint"))
        }

    @Test
    fun `a guide read as a book keeps its place and marks by its key as a book, not the guide's`() =
        readingTest {
            val guide = File(folder.root, "Fox_tales.txt").apply { writeText(TALE) }
            val reader = reader(guide, title = "Fox tales", asBook = true)
            reader.reading()
            val start = checkNotNull(reader.locatorAt(0.0))

            reader.onLocation(start.at(0.5))
            reader.bookmarks.add(start)
            reader.highlights.add(
                Selected(start.words("fox"), letters = null),
                HighlightColour.Sage,
            )
            readers.leave()

            val asBook = asBookKeyOf("fingerprint")
            savedSoon {
                places.of(asBook) != null &&
                    marks.bookmarks(asBook).first().isNotEmpty() &&
                    marks.highlights(asBook).first().isNotEmpty()
            }
            assertEquals(0.5, places.of(asBook)?.locations?.totalProgression)
            assertEquals(1, marks.bookmarks(asBook).first().size)
            assertEquals(1, marks.highlights(asBook).first().size)
            assertNull(places.of("fingerprint"))
            assertTrue(marks.bookmarks("fingerprint").first().isEmpty())
            assertTrue(marks.highlights("fingerprint").first().isEmpty())
        }

    @Test
    fun `a guide converted to UTF-8 takes what reading it as a book left to its copy, a book doesn't`() =
        readingTest {
            val asBook = asBookKeyOf("fingerprint")
            places.keep(asBook, HALFWAY)
            places.setScroll(asBook, true)
            marks.bookmark(asBook, HALFWAY)
            marks.highlight(asBook, HALFWAY.words("fox"), HighlightColour.Sage)

            carryAsBookOver("fingerprint", to = "converted", BookFormat.Txt, places, marks)
            carryAsBookOver("fingerprint", to = "book", BookFormat.Epub, places, marks)

            val converted = asBookKeyOf("converted")
            assertEquals(0.5, places.of(converted)?.locations?.totalProgression)
            assertEquals(true, places.scrollOf(converted))
            assertEquals(1, marks.bookmarks(converted).first().size)
            assertEquals(1, marks.highlights(converted).first().size)
            assertNull(places.of(asBookKeyOf("book")))
            assertNull(places.scrollOf(asBookKeyOf("book")))
        }

    /** The [words] in this chapter, as a page says they're selected. */
    private fun Locator.words(words: String) =
        copy(
            locations = Locator.Locations(progression = 0.1),
            text = Locator.Text(highlight = words),
        )

    private companion object {
        /** Halfway through the book made from a guide. */
        val HALFWAY =
            Locator(
                href = checkNotNull(Url("index.xhtml")),
                mediaType = MediaType.XHTML,
                locations = Locator.Locations(progression = 0.5, totalProgression = 0.5),
            )

        val TALE =
            listOf("Once upon a time, a fox lived by the river.", "", "The end.")
                .joinToString("\n", postfix = "\n")
    }
}
