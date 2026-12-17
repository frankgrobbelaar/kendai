package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A group open in the groups view, its own books all finished and hidden. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class GroupsViewTest {
    @get:Rule val compose = createComposeRule()

    private val shown = mutableListOf<String>()

    private val games = GroupItem("games", "Games", groups = 1, count = BookCount(3))
    private val starfall =
        GroupItem("starfall", "Starfall Tactics", parent = "games", count = BookCount(1))

    /** Games open, with [groups] in it and [own] books of its own, none of them showing. */
    private fun open(groups: List<GroupItem>, own: Int) {
        val shelf =
            GroupShelf(group = games, crumbs = listOf(games), groups = groups, ownCount = own)
        compose.setContent {
            KendaiTheme {
                GroupsView(
                    state = LibraryUiState(view = LibraryView.Groups, groupShelf = shelf),
                    taps = BookTaps(onOpen = {}, onToggle = {}),
                    groupTaps =
                        GroupTaps(onOpen = { shown += "group $it" }, onMenu = {}, onNew = {}),
                    onShowFinishedBooks = { shown += "finished books" },
                )
            }
        }
    }

    @Test
    fun `a group with groups in it says its own books are finished and hidden, under them`() {
        open(groups = listOf(starfall), own = 2)

        compose.onNodeWithText("Starfall Tactics").assertIsDisplayed()
        compose.onNodeWithText("IN GAMES").assertIsDisplayed()
        val note = compose.onNodeWithText("Every book here is finished")
        note.assertIsDisplayed()
        assertTrue(
            note.getUnclippedBoundsInRoot().top >
                compose.onNodeWithText("Starfall Tactics").getUnclippedBoundsInRoot().bottom
        )
        compose.onNodeWithText("Show finished books").performClick()

        assertEquals(listOf("finished books"), shown)
    }

    @Test
    fun `a group with only groups in it says nothing of books`() {
        open(groups = listOf(starfall), own = 0)

        compose.onNodeWithText("Starfall Tactics").assertIsDisplayed()
        compose.onNodeWithText("IN GAMES").assertDoesNotExist()
        compose.onNodeWithText("Every book here is finished").assertDoesNotExist()
    }

    @Test
    fun `a group with only books in it, all finished and hidden, says so`() {
        open(groups = emptyList(), own = 2)

        compose.onNodeWithText("Every book here is finished").assertIsDisplayed()
        compose.onNodeWithText("Nothing in Games yet").assertDoesNotExist()
    }

    @Test
    fun `a group with nothing in it says it's empty`() {
        open(groups = emptyList(), own = 0)

        compose.onNodeWithText("Nothing in Games yet").assertIsDisplayed()
        compose.onNodeWithText("Every book here is finished").assertDoesNotExist()
    }
}
