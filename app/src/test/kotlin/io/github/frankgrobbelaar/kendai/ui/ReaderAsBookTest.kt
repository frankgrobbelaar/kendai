package io.github.frankgrobbelaar.kendai.ui

import io.github.frankgrobbelaar.kendai.places.asBookKeyOf
import io.github.frankgrobbelaar.kendai.savedSoon
import io.github.frankgrobbelaar.kendai.ui.reader.Rendition
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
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

    private companion object {
        val TALE =
            listOf("Once upon a time, a fox lived by the river.", "", "The end.")
                .joinToString("\n", postfix = "\n")
    }
}
