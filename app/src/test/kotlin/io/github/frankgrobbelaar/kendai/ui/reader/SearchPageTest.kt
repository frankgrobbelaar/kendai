package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import io.github.frankgrobbelaar.kendai.books.Snippet
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class SearchPageTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()
    private val actions = SearchActions(find = { asked += "find $it" }, stop = { asked += "stop" })

    private fun show(search: SearchUi<String>, guide: Boolean = false) {
        compose.setContent {
            KendaiTheme {
                SearchPage(
                    search = search,
                    actions = actions,
                    finds = rememberFindsScroll(search.words),
                    onGo = { asked += "go ${it.at}" },
                    onClose = { asked += "close" },
                    guide = guide,
                )
            }
        }
    }

    private fun row(key: String, chapter: String?, page: Int, snippet: Snippet) =
        FoundRow(key, at = key, page = page, chapter = chapter, snippet = snippet)

    @Test
    fun `finds show in their chapters as they're found, and each goes there`() {
        show(
            SearchUi(
                words = "white whale",
                found =
                    persistentListOf(
                        row(
                            "a",
                            "The Quarter-Deck",
                            189,
                            Snippet("…raises me that same ", "white whale", ", my boys!"),
                        ),
                        row("b", null, 214, Snippet("The ", "White Whale", " swam before him.")),
                    ),
                progress = SearchProgress.Searching(0.61f),
            )
        )

        // TalkBack is told what the search found once it's over, not each find on the way.
        compose.onNodeWithText("2 results", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Searching… 61%", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("The Quarter-Deck · page 189").assertExists()
        compose.onNodeWithText("…raises me that same white whale, my boys!").assertExists()
        compose.onNodeWithText("Page 214").assertExists()
        compose.onNodeWithText("The White Whale swam before him.").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Back to the book").performClick()

        assertEquals(listOf("go b", "stop", "close"), asked)
    }

    @Test
    fun `the words are looked for as the keyboard's search is pressed, and clearing clears them`() {
        show(SearchUi())

        compose.onNodeWithContentDescription("Search the book").performTextInput("lantern")
        compose.onNodeWithContentDescription("Search the book").performImeAction()
        compose.onNodeWithContentDescription("Clear the search").performClick()

        assertEquals(listOf("find lantern", "find "), asked)
    }

    @Test
    fun `a search that found nothing says so`() {
        show(SearchUi(words = "kraken", progress = SearchProgress.Done))

        compose.onNodeWithContentDescription("No results").assertExists()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
    }

    @Test
    fun `a search that found as many as it lists says where it stopped`() {
        show(SearchUi(words = "the", progress = SearchProgress.Full(0.1f)))

        compose
            .onNodeWithContentDescription(
                "Stopped 10% of the way through: that's as many as are listed",
                substring = true,
            )
            .assertExists()
    }

    @Test
    fun `a guide's search is said to be of the guide, not the book, to a screen reader`() {
        show(SearchUi(words = "boss", progress = SearchProgress.Searching(0.3f)), guide = true)

        // Said by the count's live region and by the progress line under it.
        compose.onAllNodesWithContentDescription("Searching the guide").assertCountEquals(2)
        compose.onNodeWithContentDescription("Searching the book").assertDoesNotExist()
    }

    @Test
    fun `a guide's search that couldn't read on says where, naming the guide`() {
        show(SearchUi(words = "boss", progress = SearchProgress.Failed(0.5f)), guide = true)

        compose
            .onNodeWithContentDescription(
                "Stopped 50% of the way through, where the guide couldn't be read",
                substring = true,
            )
            .assertExists()
    }
}
