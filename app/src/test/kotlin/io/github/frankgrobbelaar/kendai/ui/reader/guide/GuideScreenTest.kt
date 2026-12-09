package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.TestKendaiApplication
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import io.github.frankgrobbelaar.kendai.ui.waitForText
import java.io.File
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Text is measured as a phone measures it, so the guide is laid out in rows.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class GuideScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
    private val readers = ViewModelStore()
    private val lines = SampleGuides.starfall().lines()
    private val total = lines.size

    @After
    fun leave() {
        readers.clear()
    }

    /** The Starfall walkthrough open in the guide reader, as the library opens it. */
    private fun open() {
        val file = SampleGuides.write(File(app.root, "Starfall.txt"), SampleGuides.starfall())
        val container = app.container
        val factory = viewModelFactory {
            initializer {
                GuideViewModel(
                    book = ReadBook(fingerprint = "starfall", path = file.path),
                    guides = container.guides,
                    places = container.places,
                    marks = container.marks,
                    settings = container.settings,
                    einkScreen = false,
                    appScope = container.scope,
                    savedState = SavedStateHandle(),
                )
            }
        }
        val reader = ViewModelProvider.create(readers, factory)[GuideViewModel::class]
        compose.setContent {
            KendaiTheme {
                val state by reader.state.collectAsState()
                val actions = remember(reader) { actionsOf(reader) }
                GuideScreen(state = state, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForText("Line 1 of $total")
    }

    @Test
    fun `a section opens from the sheet, and Back returns to where the reader was`() {
        open()
        val archive = lines.indexOf("[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE")

        compose.onNodeWithContentDescription("Sections").performClick()
        compose.onNodeWithText("The Sunken Archive").performClick()

        compose.waitForText("WLK03 · line ${archive + 1} of $total")
        compose.onNodeWithText("Back to line 1").performClick()
        compose.waitForText("Line 1 of $total")
    }

    @Test
    fun `a find goes to its line, and Back returns to where the search began`() {
        open()
        val line = lines.indexOf(" last. Inside, take the Tide Key from the")

        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("Search the guide").performTextInput("tide key")
        compose.onNodeWithContentDescription("Search the guide").performImeAction()
        compose.waitForText("line ${line + 1}")
        compose.onNodeWithText("line ${line + 1}").performClick()

        compose.waitForText(lines[line])
        compose.onNodeWithText("Back to line 1").performClick()
        compose.waitForText("Line 1 of $total")
    }

    @Test
    fun `a code in the text is a link to its section`() {
        open()
        val docks = lines.indexOf("[WLK02] CHAPTER 2: THE DOCKS")
        val listed = "  [WLK02] The Docks"

        // A tap on the code, in the third to ninth of the line's letters, all as wide as each
        // other.
        compose.onNodeWithText(listed).performTouchInput {
            click(Offset(width * CODE_MIDDLE / listed.length, centerY))
        }

        compose.waitForText("WLK02 · line ${docks + 1} of $total")
        compose.onNodeWithText("Back to line 1").assertExists()
    }

    private companion object {
        const val CODE_MIDDLE = 5.5f
    }
}

/** What the guide reader's screen asks [reader] for, as the route connects them. */
private fun actionsOf(reader: GuideViewModel) =
    GuideActions(
        onMove = reader::onMove,
        bookmark = reader::bookmark,
        bookmarks =
            BookmarkActions(rename = reader.bookmarks::rename, remove = reader.bookmarks::remove),
        jumped = reader::jumped,
        back = reader::back,
        search = SearchActions(find = reader.search::start, stop = reader.search::stop),
        toggleNight = reader::toggleNight,
    )
