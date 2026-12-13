package io.github.frankgrobbelaar.kendai.ui.reader

import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.frankgrobbelaar.kendai.places.Highlight
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class SelectionMenuTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()

    /** The screen's safe area, and a menu 900 pixels wide and 300 high. */
    private val area = IntRect(left = 36, top = 100, right = 1044, bottom = 2200)
    private val menu = IntSize(900, 300)

    @Test
    fun `the menu floats above the selection, centred on it`() {
        val selection = Rect(left = 400f, top = 1000f, right = 700f, bottom = 1100f)

        assertEquals(IntOffset(100, 680), menuPlace(selection, menu, area, above = 20, below = 80))
    }

    @Test
    fun `with no room above, the menu goes below the selection, clear of its handles`() {
        val selection = Rect(left = 100f, top = 150f, right = 300f, bottom = 200f)

        assertEquals(IntOffset(36, 280), menuPlace(selection, menu, area, above = 20, below = 80))
    }

    @Test
    fun `with room on neither side, the menu goes on the side with more`() {
        val tall = Rect(left = 100f, top = 300f, right = 900f, bottom = 2150f)
        val low = Rect(left = 100f, top = 150f, right = 900f, bottom = 2000f)

        assertEquals(IntOffset(50, 100), menuPlace(tall, menu, area, above = 20, below = 80))
        assertEquals(IntOffset(50, 1900), menuPlace(low, menu, area, above = 20, below = 80))
    }

    @Test
    fun `selected text can be highlighted in a colour, noted, looked up, copied or shared`() {
        compose.setContent { KendaiTheme { Card() } }

        compose.onNodeWithContentDescription("Highlight in ochre").performClick()
        compose.onNodeWithText("Note").performClick()
        compose.onNodeWithText("Look up").performClick()
        compose.onNodeWithText("Copy").performClick()
        compose.onNodeWithText("Share").performClick()

        assertEquals(listOf("highlight Ochre", "note", "look up", "copy", "share"), asked)
    }

    @Test
    fun `e-ink highlights with one button, as it has no colours, which leaves the colour open`() {
        compose.setContent { KendaiTheme(eink = true) { Card() } }

        compose.onNodeWithContentDescription("Highlight in ochre").assertDoesNotExist()
        compose.onNodeWithText("Highlight").performClick()

        assertEquals(listOf("highlight null"), asked)
    }

    @Test
    fun `words in a highlight show its colour as chosen`() {
        compose.setContent { KendaiTheme { Card(chosen = HighlightColour.Sage) } }

        compose.onNodeWithContentDescription("Highlight in sage").assertIsSelected()
        compose
            .onNodeWithContentDescription("Highlight in ochre")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test
    fun `the menu shows at once, and reads what's selected once while it stays the same`() {
        var looked = 0
        var read = 0
        showMenu(
            lookAt = {
                looked++
                SelectionLook(box, "Ishmael")
            },
            find = {
                read++
                Selected(ishmael, letters = 6..12, highlight = inSage)
            },
        )

        compose.runOnIdle { selection.onCreateActionMode(null, null) }
        // A frame to start looking, one to look, one to show what it saw, and one to show what's
        // selected is in a highlight.
        repeat(4) { nextFrame() }

        compose.onNodeWithText("Copy").assertExists()
        compose.onNodeWithContentDescription("Highlight in sage").assertIsSelected()
        assertEquals(1, looked)
        passTime(2_000)
        assertEquals(1, read)
        assertTrue("It looked $looked times", looked >= 5)
    }

    @Test
    fun `other words selected in the same box put the menu away, which shows again for them`() {
        var words = "Ishmael"
        val read = mutableListOf<String>()
        showMenu(
            lookAt = { SelectionLook(box, words) },
            find = {
                read += it
                val highlight = if (it == "Ishmael") inSage else inOchre
                Selected(ishmael, letters = 6..12, highlight = highlight)
            },
        )
        compose.runOnIdle { selection.onCreateActionMode(null, null) }
        passTime(500)
        compose.onNodeWithContentDescription("Highlight in sage").assertIsSelected()

        // A handle moves along a line inside the box, which stays as it was.
        words = "Ishmael. Some"
        passTime(LOOK)

        compose.onNodeWithText("Copy").assertDoesNotExist()
        passTime(LOOK + 100)
        compose.onNodeWithContentDescription("Highlight in ochre").assertIsSelected()
        assertEquals(listOf("Ishmael", "Ishmael. Some"), read)
    }

    @Test
    fun `a selection that's gone from the screen, once it's been seen there, is put away`() {
        var look: SelectionLook<String>? = null
        showMenu(lookAt = { look }, find = { Selected(ishmael, letters = 6..12) })
        compose.runOnIdle { selection.onCreateActionMode(null, null) }
        passTime(1_000)
        assertEquals(emptyList<String>(), asked)

        look = SelectionLook(box, "Ishmael")
        passTime(LOOK + 100)
        compose.onNodeWithText("Copy").assertExists()
        // Its page has gone from the screen, as another chapter took its place.
        look = null
        passTime(3 * LOOK)

        assertEquals(listOf("done"), asked)
    }

    @Test
    fun `a choice puts the menu away at once, but holds taps until it's made`() {
        val words = CompletableDeferred<Selected>()
        showMenu(lookAt = { SelectionLook(box, "Ishmael") }, find = { words.await() })
        compose.runOnIdle { selection.onCreateActionMode(null, null) }
        passTime(LOOK)

        compose.onNodeWithText("Copy").performClick()
        nextFrame()

        compose.onNodeWithText("Copy").assertDoesNotExist()
        assertEquals(true, selection.holdsTaps)
        assertEquals(emptyList<String>(), asked)
        words.complete(Selected(ishmael, letters = 6..12))
        passTime(LOOK)
        assertEquals(listOf("done"), asked)
        assertEquals("Ishmael", clipboard().primaryClip?.getItemAt(0)?.text)
    }

    @Test
    fun `e-ink's Highlight keeps the colour of the highlight the words are in, once read`() {
        val words = CompletableDeferred<Selected>()
        showMenu(
            lookAt = { SelectionLook(box, "Ishmael") },
            find = { words.await() },
            eink = true,
        )
        compose.runOnIdle { selection.onCreateActionMode(null, null) }
        passTime(LOOK)

        compose.onNodeWithText("Highlight").performClick()
        words.complete(Selected(ishmael, letters = 6..12, highlight = inSage))
        passTime(LOOK)

        assertEquals(listOf("highlight Sage", "done"), asked)
    }

    @Test
    fun `words that can't be read say so, and are put away`() {
        showMenu(lookAt = { SelectionLook(box, "Ishmael") }, find = { null })
        compose.runOnIdle { selection.onCreateActionMode(null, null) }
        passTime(LOOK)

        compose.onNodeWithText("Copy").performClick()
        passTime(LOOK)

        assertEquals(
            "Kendai couldn't read the words selected. Select them again.",
            ShadowToast.getTextOfLatestToast(),
        )
        assertEquals(listOf("done"), asked)
    }

    @Test
    fun `Look up hands over a few hundred letters at most, without cutting one in two`() {
        // A face with tears of joy, two of Java's characters, straddling the 500th.
        val words = "a".repeat(499) + "\uD83D\uDE02" + "b".repeat(5_000)
        val long = ishmael.copy(text = Locator.Text(highlight = words))
        showMenu(lookAt = { SelectionLook(box, "Ishmael") }, find = { Selected(long, null) })
        compose.runOnIdle { selection.onCreateActionMode(null, null) }
        passTime(LOOK)

        compose.onNodeWithText("Look up").performClick()
        passTime(LOOK)

        val lookUp = checkNotNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
        assertEquals("a".repeat(499), lookUp.getStringExtra(Intent.EXTRA_PROCESS_TEXT))
    }

    @Test
    fun `the menu stops looking while kendai is away from the screen`() {
        var looked = 0
        showMenu(
            lookAt = {
                looked++
                SelectionLook(box, "Ishmael")
            },
            find = { Selected(ishmael, letters = 6..12) },
        )
        compose.runOnIdle { selection.onCreateActionMode(null, null) }
        passTime(1_000)
        assertTrue("It looked $looked times", looked > 0)

        compose.runOnIdle { screen.lifecycle.currentState = Lifecycle.State.STARTED }
        val away = looked
        passTime(2_000)
        assertEquals(away, looked)

        compose.runOnIdle { screen.lifecycle.currentState = Lifecycle.State.RESUMED }
        passTime(1_000)
        assertTrue("It looked $looked times", looked > away)
    }

    @Test
    fun `selected words are kept without the spaces either side, which go to the text around`() {
        val selected =
            ishmael.copy(
                text = Locator.Text(before = "Call me", highlight = " Ishmael.\n ", after = "Some")
            )

        assertEquals(
            Locator.Text(before = "Call me ", highlight = "Ishmael.", after = "\n Some"),
            selected.trimmed()?.text,
        )
        assertEquals(null, ishmael.copy(text = Locator.Text(highlight = " \n")).trimmed())
    }

    private val selection = TextSelection()

    /** The screen kendai's on, which it can leave. */
    private val screen =
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }

    /** Where the words are on the screen, in pixels from its corner. */
    private val box = Rect(left = 100f, top = 400f, right = 300f, bottom = 440f)

    private val ishmael =
        Locator(
            href = checkNotNull(Url("OEBPS/ch1.xhtml")),
            mediaType = MediaType.XHTML,
            text = Locator.Text(before = "Call me ", highlight = "Ishmael", after = "."),
        )

    private val inSage = Highlight("mark-1", ishmael, HighlightColour.Sage, note = "")
    private val inOchre = Highlight("mark-2", ishmael, HighlightColour.Ochre, note = "")

    private fun clipboard() =
        checkNotNull(RuntimeEnvironment.getApplication().getSystemService<ClipboardManager>())

    /** Moves the menu's clock on a frame, and lets what that starts run. */
    private fun nextFrame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    /** Moves the menu's clock on [millis], a frame at a time. */
    private fun passTime(millis: Long) {
        val until = compose.mainClock.currentTime + millis
        while (compose.mainClock.currentTime < until) nextFrame()
    }

    /** The menu over a page, on the [screen], its clock moved on by hand; in e-ink if [eink]. */
    private fun showMenu(
        lookAt: suspend () -> SelectionLook<String>?,
        find: suspend (String) -> Selected?,
        eink: Boolean = false,
    ) {
        screen.lifecycle.currentState = Lifecycle.State.RESUMED
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                KendaiTheme(eink = eink) {
                    Box(Modifier.fillMaxSize()) {
                        SelectionMenu(
                            selecting = selection.selecting,
                            lookAt = lookAt,
                            find = find,
                            onHighlight = { _, colour -> asked += "highlight $colour" },
                            onNote = { asked += "note" },
                            onDone = { asked += "done" },
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun Card(chosen: HighlightColour? = null) {
        SelectionCard(
            chosen = chosen,
            onHighlight = { asked += "highlight $it" },
            onNote = { asked += "note" },
            onLookUp = { asked += "look up" },
            onCopy = { asked += "copy" },
            onShare = { asked += "share" },
        )
    }

    private companion object {
        /** How often the menu looks at the selection. */
        const val LOOK = 250L
    }
}
