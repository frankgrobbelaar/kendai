package io.github.frankgrobbelaar.kendai.ui.details

import io.github.frankgrobbelaar.kendai.cleanup.DetailsOffer
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.cleanup.NewDetails
import io.github.frankgrobbelaar.kendai.cleanup.NewSeries
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Details
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailsFormStateTest {
    private val epub = checkNotNull(DetailsOffer.of(BookFormat.Epub))
    private val fb2 = checkNotNull(DetailsOffer.of(BookFormat.Fb2))
    private val cbz = checkNotNull(DetailsOffer.of(BookFormat.Cbz))
    private val holmes =
        DetailsFields.of(
            Details("The Valley of Fear", "Arthur Conan Doyle", "Sherlock Holmes", 4.0, "4")
        )

    @Test
    fun `the form starts as the book has its details, its number just as the book writes it`() {
        val form = DetailsFormState(holmes, epub)

        assertEquals(
            DetailsFields("The Valley of Fear", "Arthur Conan Doyle", "Sherlock Holmes", "4"),
            form.typed,
        )
        assertEquals("1A", DetailsFields.of(Details("Nemo", seriesNumber = "1A")).number)
        assertEquals("", DetailsFields.of(Details("Emma")).number)
        assertNull(form.changes)
        assertTrue(form.valid)
    }

    @Test
    fun `a number as the book has it is never wrong, until it's changed`() {
        for (number in listOf("2.5", "NaN", "Infinity", "1A")) {
            val has = holmes.copy(number = number)
            val form = DetailsFormState(has, fb2)

            assertFalse(form.numberWrong)
            assertNull(form.changes)
            // A fix alone, its series renamed, keeps the number as it was.
            val renamed = form.copy(typed = has.copy(series = "Holmes"))
            assertTrue(renamed.valid)
            assertEquals(NewDetails(series = NewSeries("Holmes")), renamed.changes)
        }
    }

    @Test
    fun `only the details typed differently are written, trimmed`() {
        val same =
            DetailsFormState(holmes, epub, typed = holmes.copy(title = " The Valley of Fear "))
        val author = DetailsFormState(holmes, epub, typed = holmes.copy(author = " A. C. Doyle "))

        assertNull(same.changes)
        assertEquals(NewDetails(author = "A. C. Doyle"), author.changes)
    }

    @Test
    fun `a series is written with its number, without it, or cleared`() {
        fun changes(series: String, number: String) =
            DetailsFormState(holmes, epub, typed = holmes.copy(series = series, number = number))
                .changes

        assertEquals(NewDetails(series = NewSeries("Holmes")), changes("Holmes", "4"))
        assertEquals(NewDetails(series = NewSeries("Holmes", "5")), changes("Holmes", "5"))
        assertEquals(NewDetails(series = NewSeries(number = "2.5")), changes(holmes.series, "2,5"))
        assertEquals(NewDetails(series = NewSeries(number = "")), changes(holmes.series, ""))
        assertEquals(NewDetails(series = NewSeries("")), changes(" ", "4"))
        // A number with no series to be in is nothing to write.
        val none = DetailsFormState(DetailsFields("Emma"), epub)
        assertNull(none.copy(typed = none.typed.copy(number = "2")).changes)
    }

    @Test
    fun `a blank title, or a number that isn't one, can't be written`() {
        fun form(typed: DetailsFields, offer: DetailsOffer = epub) =
            DetailsFormState(holmes, offer, typed = typed)

        assertTrue(form(holmes.copy(title = "  ")).titleMissing)
        assertFalse(form(holmes.copy(title = "  ")).valid)
        assertTrue(form(holmes.copy(number = "2.")).numberWrong)
        assertTrue(form(holmes.copy(number = "1A")).numberWrong)
        for (number in listOf("2.5", "2,5", "-1", "0")) {
            assertFalse(number, form(holmes.copy(number = number)).numberWrong)
        }
        // FB2 numbers a series in whole numbers.
        assertTrue(form(holmes.copy(number = "2.5"), fb2).numberWrong)
        assertFalse(form(holmes.copy(number = "-2"), fb2).numberWrong)
        // A comic's is short text, such as 1A, ½ or Annual.
        for (number in listOf("1A", "½", "Annual")) {
            assertFalse(number, form(holmes.copy(number = number), cbz).numberWrong)
        }
        assertTrue(form(holmes.copy(number = "A".repeat(17)), cbz).numberWrong)
        assertEquals(
            NewDetails(series = NewSeries(number = "2,5")),
            form(holmes.copy(number = "2,5"), cbz).changes,
        )
    }

    @Test
    fun `a PDF's title and author are written, as it has no place for a series or a cover`() {
        val pdf = checkNotNull(DetailsOffer.of(BookFormat.Pdf))
        val typed = holmes.copy(title = "Fear", series = "Holmes")
        val form = DetailsFormState(holmes, pdf, typed = typed, cover = NewCover.Page(2))

        assertEquals(NewDetails(title = "Fear"), form.changes)
        assertNull(DetailsOffer.of(BookFormat.Cbr))
        assertNull(DetailsOffer.of(BookFormat.Azw3))
    }

    @Test
    fun `a new cover is written alone`() {
        val form = DetailsFormState(holmes, cbz, cover = NewCover.Page(2))

        assertEquals(NewDetails(cover = NewCover.Page(2)), form.changes)
    }
}
