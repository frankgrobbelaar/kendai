package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The library's sheets and questions about the books chosen as kendai comes back, after Android
 * closed it behind its back, and the books a question holds as it's asked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class ComingBackTest {
    @get:Rule val compose = createComposeRule()

    private var asked = 0

    private fun show(state: () -> LibraryUiState) {
        compose.setContent { Library(state()) }
    }

    @Composable
    private fun Library(state: LibraryUiState) {
        KendaiTheme {
            LibraryScreen(
                state = state,
                onView = {},
                onOpenFolder = {},
                onPlace = {},
                onRefresh = {},
                onAllowAccess = {},
                onChooseFolders = {},
                onOpenBook = {},
                onToggle = {},
                onSelectAll = {},
                onClearSelection = {},
                onConvert = {},
                organise = OrganiseActions(),
                sheet = SheetActions(onAsking = { asked++ }),
            )
        }
    }

    private fun book(title: String) =
        BookItem(
            fingerprint = title,
            path = "/storage/emulated/0/Books/$title.epub",
            title = title,
            author = "",
            format = BookFormat.Epub,
            meta = "EPUB · Books",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
            where = "Books",
        )

    private val games =
        GroupItem("games", "Games", groups = 1, count = BookCount(22, BookKind.Guide))
    private val starfall =
        GroupItem("starfall", "Starfall Tactics", parent = "games", count = BookCount(9))
    private val toRead = GroupItem("to-read", "To read", count = BookCount(8))
    private val lines = listOf(GroupLine(games, 0), GroupLine(starfall, 1), GroupLine(toRead, 0))

    @Test
    fun `the sheets for the books chosen come back with them, after kendai's closed behind its back`() {
        val kokoro = book("Kokoro")
        val closeAndComeBack = showClosing {
            LibraryUiState(
                recent = listOf(kokoro),
                groups = lines,
                selected = setOf(kokoro.path),
                chosen = listOf(kokoro),
                chosenFiles = listOf(listOf(kokoro)),
            )
        }

        compose.onNodeWithContentDescription("More options").performClick()
        closeAndComeBack()
        compose.onNodeWithText("Mark new").assertIsDisplayed()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        closeAndComeBack()
        compose.onNodeWithText("Delete Kokoro for good?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Add to group").performClick()
        closeAndComeBack()
        compose.onNodeWithText("Add 1 book to groups").assertIsDisplayed()
    }

    @Test
    fun `a question about the books chosen holds them as they are, as it's asked`() {
        val kokoro = book("Kokoro")
        show {
            LibraryUiState(
                recent = listOf(kokoro),
                groups = lines,
                selected = setOf(kokoro.path),
                chosen = listOf(kokoro),
                chosenFiles = listOf(listOf(kokoro)),
            )
        }

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        assertEquals(1, asked)
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Add to group").performClick()
        assertEquals(2, asked)
    }

    @Test
    fun `a question left open goes, if kendai comes back without the books it was about`() {
        val kokoro = book("Kokoro")
        val botchan = book("Botchan")
        // As when too many were chosen to keep, or they were on a server that's out of reach.
        var chosenThen by mutableStateOf(emptyList<BookItem>())
        val closeAndComeBack = showClosing { cameBack ->
            val chosen = if (cameBack) chosenThen else listOf(kokoro)
            LibraryUiState(
                recent = listOf(kokoro, botchan),
                selected = chosen.mapTo(mutableSetOf()) { it.path },
                chosen = chosen,
                chosenFiles = chosen.map { listOf(it) },
            )
        }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        compose.onNodeWithText("Delete Kokoro for good?").assertIsDisplayed()

        closeAndComeBack()
        compose.onNodeWithText("Delete Kokoro for good?").assertDoesNotExist()

        // Nor is it asked of the next book chosen.
        chosenThen = listOf(botchan)
        compose.onNodeWithContentDescription("More options").assertIsDisplayed()
        compose.onNodeWithText("Delete Botchan for good?").assertDoesNotExist()
    }

    @Test
    fun `the Sort and view sheet comes back too, after kendai's closed behind its back`() {
        val closeAndComeBack = showClosing {
            LibraryUiState(recent = listOf(book("Moby-Dick")), seeing = HomeList.RecentlyAdded)
        }

        compose.onNodeWithContentDescription("More options").performClick()
        closeAndComeBack()
        compose.onNodeWithText("SORT BY").assertIsDisplayed()
    }

    /**
     * Shows the library as [state] has it, to be closed behind its back and come back by what this
     * returns: Android closes kendai once it's saved what's open, and kendai comes back before the
     * library's loaded, with no books chosen and no list showing, until it has, as [state] has it
     * once it's come back.
     */
    private fun showClosing(state: (cameBack: Boolean) -> LibraryUiState): () -> Unit {
        var loaded by mutableStateOf(true)
        var cameBack by mutableStateOf(false)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            DisposableEffect(Unit) { onDispose { loaded = false } }
            Library(if (loaded) state(cameBack) else LibraryUiState(loaded = false))
        }
        return {
            restoration.emulateSavedInstanceStateRestore()
            compose.onNodeWithContentDescription("More options").assertDoesNotExist()
            cameBack = true
            loaded = true
        }
    }
}
