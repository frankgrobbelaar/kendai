package io.github.frankgrobbelaar.kendai.ui.folders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ticking and unticking folders in the chooser, as the changes it saves. */
class ChooseFoldersUiStateTest {
    private val media = "server:nas/Media"
    private val books = "$media/Books"

    @Test
    fun `ticking a folder just unticked undoes it, leaving what's left out in it so`() {
        val saved = ChooseFoldersUiState(held = setOf(books), leftOut = setOf("$books/Comics/Old"))

        val undone = saved.unticking("$books/Comics").ticking("$books/Comics")

        assertEquals(saved, undone)
        assertFalse(undone.changed)
    }

    @Test
    fun `ticking a folder left out puts it back with what's left out in it`() {
        val saved =
            ChooseFoldersUiState(
                held = setOf(books, "$books/Comics/Older"),
                leftOut = setOf("$books/Comics", "$books/Comics/Older/Spoilers"),
            )

        val ticked = saved.ticking("$books/Comics")

        assertEquals(setOf("$books/Comics", "$books/Comics/Older/Spoilers"), ticked.puttingBack)
        assertEquals(emptySet<String>(), ticked.chosen)
    }

    @Test
    fun `ticking a folder around one of the library's keeps what's left out of that one`() {
        val saved = ChooseFoldersUiState(held = setOf(books), leftOut = setOf("$books/Comics"))

        val ticked = saved.ticking(media)

        assertEquals(setOf(media), ticked.chosen)
        assertEquals(emptySet<String>(), ticked.puttingBack)
        assertFalse(ticked.ticked("$books/Comics"))
    }

    @Test
    fun `unticking one of the library's folders takes it out, and ticking it again undoes that`() {
        val saved = ChooseFoldersUiState(held = setOf(books), leftOut = setOf("$books/Comics"))

        val unticked = saved.unticking(books)

        assertEquals(setOf(books), unticked.takingOut)
        assertFalse(unticked.ticked(books))
        assertFalse(unticked.ticked("$books/Classics"))
        assertEquals(null, unticked.whyOf(books))
        assertTrue(unticked.changed)
        assertEquals(saved, unticked.ticking(books))
    }

    @Test
    fun `one of the library's folders in one chosen is left out of that too, when unticked`() {
        val chosen = ChooseFoldersUiState(held = setOf(books)).ticking(media)

        val unticked = chosen.unticking(books)

        assertEquals(setOf(books), unticked.takingOut)
        assertEquals(setOf(books), unticked.leavingOut)
        assertFalse(unticked.ticked("$books/Classics"))
        assertTrue(unticked.ticked("$media/Films"))
        assertEquals(chosen, unticked.ticking(books))
    }

    @Test
    fun `a folder in one of the library's is in the library with it, and in one chosen, chosen`() {
        val state =
            ChooseFoldersUiState(
                held = setOf(books, "$books/Comics/Older"),
                leftOut = setOf("$books/Comics"),
                chosen = setOf("$books/Comics/Newer"),
            )

        assertEquals(TickWhy.InLibraryWithFolder, state.whyOf("$books/Classics"))
        assertEquals(TickWhy.InLibraryWithFolder, state.whyOf("$books/Comics/Older/Spoilers"))
        assertEquals(TickWhy.WithFolder, state.whyOf("$books/Comics/Newer/Annuals"))
        assertEquals(null, state.whyOf("$books/Comics/Newer"))
        assertEquals(TickWhy.InLibrary, state.whyOf("$books/Comics/Older"))
    }
}
