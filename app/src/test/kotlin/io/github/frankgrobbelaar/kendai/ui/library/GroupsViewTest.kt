package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A group open in the groups view: its own books all finished and hidden, or missing. */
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

    /** Games, with only [missing] in it. */
    private fun showMissing(missing: MissingBook) {
        val shelf =
            GroupShelf(
                group = games,
                crumbs = listOf(games),
                missing = listOf(missing),
                ownCount = 0,
            )
        compose.setContent {
            KendaiTheme {
                GroupsView(
                    state = LibraryUiState(view = LibraryView.Groups, groupShelf = shelf),
                    taps = BookTaps(onOpen = {}, onToggle = {}),
                    groupTaps =
                        GroupTaps(
                            onOpen = {},
                            onMenu = {},
                            onNew = {},
                            missing = MissingActions(onFind = { shown += "find $it" }),
                        ),
                    onShowFinishedBooks = {},
                )
            }
        }
    }

    @Test
    fun `a book missing is listed with its badge, and a tap opens its sheet`() {
        showMissing(valley)

        compose.onNodeWithText("Nothing in Games yet").assertDoesNotExist()
        compose.onNodeWithText("IN GAMES").assertIsDisplayed()
        compose.onNodeWithText("Missing").assertIsDisplayed()
        compose
            .onNodeWithText("The Valley of Fear")
            .assert(
                SemanticsMatcher("taps to find it or remove it") {
                    it.config.getOrNull(SemanticsActions.OnClick)?.label == "Find it or remove it"
                }
            )
            .performClick()
        compose.onNodeWithText("Last seen in Device › Books").assertIsDisplayed()
        compose.onNodeWithText("Find it").performClick()

        assertEquals(listOf("find valley"), shown)
    }

    @Test
    fun `a book missing's long title ends before its badge`() {
        val title = List(4) { "The Valley of Fear" }.joinToString(", ")
        showMissing(valley.copy(book = valley.book.copy(title = title)))

        val words = compose.onNodeWithText(title, useUnmergedTree = true)
        val badge = compose.onNodeWithText("Missing", useUnmergedTree = true)
        assertTrue(words.getUnclippedBoundsInRoot().right <= badge.getUnclippedBoundsInRoot().left)
    }

    @Test
    fun `a book missing's sheet says where it was, and how looking for it went`() {
        var seeking by mutableStateOf<Seeking?>(null)
        compose.setContent {
            KendaiTheme {
                MissingSheet(
                    missing = valley,
                    seeking = seeking,
                    onFind = { shown += "find" },
                    onRemove = { shown += "remove" },
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText("Last seen in Device › Books").assertIsDisplayed()
        compose.onNodeWithText("Find it").performClick()
        seeking = Seeking("valley")
        compose.onNodeWithText("Looking for it…").assertIsNotEnabled()
        // Said by TalkBack as it changes: there all along, saying nothing till then.
        val live =
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        val region = compose.onNode(live).fetchSemanticsNode().id
        seeking = Seeking("valley", Sought.NotFound())
        compose.onNodeWithText("Find it").assertIsEnabled()
        compose.onNodeWithText("It isn't in any", substring = true).assertIsDisplayed().assert(live)
        assertEquals(region, compose.onNode(live).fetchSemanticsNode().id)
        // A look that couldn't finish says to try again.
        seeking = Seeking("valley", Sought.NotFound(LookFailed.Unfinished(server = null)))
        compose
            .onNodeWithText("Kendai couldn't finish looking for it. Try again in a moment.")
            .assertIsDisplayed()
        // A server it couldn't reach may have it.
        seeking = Seeking("valley", Sought.NotFound(LookFailed.OutOfReach("NAS")))
        compose
            .onNodeWithText("but it couldn't reach NAS, where it may be", substring = true)
            .assertIsDisplayed()
        // Found, it's looking until its group shows it found, closing the sheet.
        seeking = Seeking("valley", Sought.Found)
        compose.onNodeWithText("Looking for it…").assertIsNotEnabled()
        compose.onNodeWithText("Remove from library").performClick()

        assertEquals(listOf("find", "remove"), shown)
    }

    private val valley =
        MissingBook(
            BookItem(
                fingerprint = "valley",
                path = "/storage/emulated/0/Books/Valley.fb2",
                title = "The Valley of Fear",
                author = "Arthur Conan Doyle",
                format = BookFormat.Fb2,
                meta = "Arthur Conan Doyle · FB2",
                cover = null,
                kind = BookKind.Book,
                excerpt = "",
                addedAt = 0,
            ),
            lastSeen = "Device › Books",
        )
}
