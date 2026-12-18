package io.github.frankgrobbelaar.kendai.ui.move

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.ui.folders.FolderChoice
import io.github.frankgrobbelaar.kendai.ui.folders.Holding
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class MoveBooksScreenTest {
    @get:Rule val compose = createComposeRule()

    private val books = "/storage/emulated/0/Books"

    private fun state(here: Boolean = false, inLibrary: Boolean = true) =
        MoveBooksUiState(
            count = 3,
            size = 8_400_000,
            places = listOf(Place.Device, Place.OnServer("nas", "NAS")),
            crumbs = listOf(Crumb("", "/storage/emulated/0"), Crumb("Books", books)),
            folders =
                listOf(
                    FolderChoice("$books/Classics", "Classics", Holding.Books(BookCount(18))),
                    FolderChoice("$books/Travel", "Travel", Holding.Counting),
                ),
            here = here,
            inLibrary = inLibrary,
        )

    @Test
    fun `says what goes where, as on the board, and moves or copies it there`() {
        val asked = mutableListOf<String>()
        compose.setContent {
            KendaiTheme {
                MoveBooksScreen(
                    state = state(),
                    actions =
                        MoveActions(
                            onOpen = { asked += "open $it" },
                            onStart = { copies, named -> asked += "$copies $named" },
                        ),
                )
            }
        }

        compose.onNodeWithText("Move or copy 3 books").assertExists()
        compose.onNodeWithText("NAS").assertExists()
        compose.onNodeWithText("18 books").assertExists()
        compose.onNodeWithText("Counting books…").assertExists()
        compose.onNodeWithText("3 books, 8.4 MB, into Device › Books").assertExists()
        compose.onNodeWithText("Classics").performClick()
        compose.onNodeWithText("Copy here").performClick()
        compose.onNodeWithText("Move here").performClick()

        assertEquals(listOf("open $books/Classics", "true Books", "false Books"), asked)
    }

    @Test
    fun `a folder the books are in already, or the library doesn't look in, says so`() {
        var here by mutableStateOf(true)
        compose.setContent {
            KendaiTheme { MoveBooksScreen(state(here = here, inLibrary = false), MoveActions()) }
        }

        compose
            .onNodeWithText("3 books, 8.4 MB, into Device › Books, where they are already")
            .assertExists()
        compose.onNodeWithText("Move here").assertIsNotEnabled()
        here = false
        compose
            .onNodeWithText(
                "3 books, 8.4 MB, into Device › Books. The library doesn't look in this folder."
            )
            .assertExists()
    }

    @Test
    fun `books with copies elsewhere say those stay, and the crumbs are big enough to tap`() {
        compose.setContent {
            KendaiTheme { MoveBooksScreen(state().copy(others = 2), MoveActions()) }
        }

        compose
            .onNodeWithText(
                "3 books, 8.4 MB, into Device › Books. Other copies of 2 books stay where they are"
            )
            .assertExists()
        compose
            .onAllNodesWithText("Device")
            .filter(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .onFirst()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
    }
}
