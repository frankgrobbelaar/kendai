package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What's open over a book's page, or beside it, in a window wide enough for a panel there. */
@RunWith(RobolectricTestRunner::class)
class ReaderSheetsTest {
    /** Whether the bars were put away as the reader went somewhere. */
    private var putAway = false

    private fun sheets(beside: Boolean) =
        ReaderSheets(mutableStateOf(Sheet.None), Sheet.None, beside, Sheet::beside)

    @Test
    fun `beside the page, the contents stay open with the bars as the reader goes places`() {
        val sheets = sheets(beside = true)

        sheets.show(Sheet.Contents)
        sheets.afterGoing { putAway = true }

        assertEquals(Sheet.Contents, sheets.open)
        assertTrue(sheets.panelOpen)
        assertFalse(putAway)
        // Until their button hides them again.
        assertTrue(sheets.openBeside(Sheet.Contents))
        sheets.show(Sheet.Contents)
        assertEquals(Sheet.None, sheets.open)
    }

    @Test
    fun `over the page, a sheet closes as the reader goes places, and the bars are put away`() {
        val sheets = sheets(beside = false)

        sheets.show(Sheet.Search)
        sheets.afterGoing { putAway = true }

        assertEquals(Sheet.None, sheets.open)
        assertTrue(putAway)
    }

    @Test
    fun `beside the page, the appearance still opens over it, and isn't a panel`() {
        val sheets = sheets(beside = true)

        sheets.show(Sheet.Contents)
        sheets.show(Sheet.Appearance)

        assertEquals(Sheet.Appearance, sheets.open)
        assertFalse(sheets.panelOpen)
        assertFalse(sheets.openBeside(Sheet.Appearance))
        sheets.show(Sheet.Appearance)
        assertEquals(Sheet.Appearance, sheets.open)
    }
}
