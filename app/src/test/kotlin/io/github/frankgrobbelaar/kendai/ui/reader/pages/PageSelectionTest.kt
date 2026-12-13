package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.ui.geometry.Offset
import io.github.frankgrobbelaar.kendai.books.DrawnText
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PageSelectionTest {
    private val pdf =
        FakePdf(
            listOf(
                listOf(line("Call me Ishmael. Some", row = 0), line("years ago.", row = 1)),
                emptyList(),
                listOf(line("Broken", row = 0)),
            ),
            broken = setOf(2),
        )

    @Test
    fun `a long press selects the word there, or beside it, and none on the margin`() = runTest {
        val selection = selection()
        val text = textOf(0)

        selection.selectWordAt(0, text.centreOf(10))
        runCurrent()
        assertEquals(8..14, selection.words?.range)
        assertEquals(0, selection.words?.page)
        // On the full stop after a word, it's that word, and on a space, the nearest word.
        selection.selectWordAt(0, text.centreOf(15))
        runCurrent()
        assertEquals(8..14, selection.words?.range)
        selection.selectWordAt(0, text.centreOf(16))
        runCurrent()
        assertEquals(17..20, selection.words?.range)

        selection.putAway()
        selection.selectWordAt(0, Offset(0.5f, 0.9f))
        runCurrent()
        assertNull(selection.words)
    }

    @Test
    fun `a page without text, or one PDFium can't open, has nothing to select`() = runTest {
        val selection = selection()

        selection.selectWordAt(1, Offset(0.5f, 0.1f))
        selection.selectPage(1)
        selection.selectWordAt(2, Offset(0.5f, 0.1f))
        runCurrent()

        assertNull(selection.words)
    }

    @Test
    fun `a handle moves its end a letter at a time, and the ends swap as they cross`() = runTest {
        val selection = selection()
        val text = textOf(0)
        selection.selectWordAt(0, text.centreOf(10))
        runCurrent()

        // Taken a little under the end, as a handle hangs under it, and dragged on to "Some".
        selection.grab(SelectionEnd.End, text.centreOf(14) + Offset(0.01f, 0.02f))
        assertTrue(selection.holding)
        selection.dragTo(text.centreOf(20) + Offset(0.01f, 0.02f))
        assertEquals(8..20, selection.words?.range)
        // On to the next line, and back before the start, which it becomes.
        selection.dragTo(text.centreOf(25) + Offset(0.01f, 0.02f))
        assertEquals(8..25, selection.words?.range)
        selection.dragTo(text.centreOf(2) + Offset(0.01f, 0.02f))
        assertEquals(2..8, selection.words?.range)
        selection.letGo()
        assertFalse(selection.holding)

        selection.grab(SelectionEnd.Start, text.centreOf(2))
        selection.dragTo(text.centreOf(5))
        assertEquals(5..8, selection.words?.range)
    }

    @Test
    fun `TalkBack selects a page's text whole`() = runTest {
        val selection = selection()

        selection.selectPage(0)
        runCurrent()

        assertEquals("Call me Ishmael. Some years ago.", selection.words?.text?.wordsOf(0..32))
        assertEquals(0..32, selection.words?.range)
    }

    @Test
    fun `words put away while their page is read stay away`() = runTest {
        val read = CompletableDeferred<Unit>()
        pdf.beforeRead = { read.await() }
        val selection = selection()

        selection.selectWordAt(0, Offset(0.3f, 0.09f))
        runCurrent()
        selection.putAway()
        read.complete(Unit)
        runCurrent()

        assertNull(selection.words)
        assertFalse(selection.holding)
    }

    private fun TestScope.selection() =
        PageSelection(PageTexts(pdf), backgroundScope, Locale.ENGLISH)

    private suspend fun textOf(page: Int): DrawnText =
        checkNotNull(pdf.readText(page) { it.drawnText })

    /** Where the middle of letter [letter] is, as shares of its page. */
    private fun DrawnText.centreOf(letter: Int): Offset {
        val box = boxesOf(letter..letter).single()
        return Offset((box.left + box.right) / 2, (box.top + box.bottom) / 2)
    }
}
