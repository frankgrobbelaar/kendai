package io.github.frankgrobbelaar.kendai.ui.cleanup

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.frankgrobbelaar.kendai.cleanup.DetailsOffer
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.recognition.Language
import io.github.frankgrobbelaar.kendai.recognition.LanguageState
import io.github.frankgrobbelaar.kendai.ui.details.DetailsActions
import io.github.frankgrobbelaar.kendai.ui.details.DetailsFields
import io.github.frankgrobbelaar.kendai.ui.details.DetailsFormState
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class CleanUpScreenTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()
    private val actions =
        CleanUpActions(
            setFixes = { asked += "fixes $it" },
            showPages = { asked += "pages" },
            showPreview = { asked += "preview" },
            back = { asked += "back" },
            toggle = { asked += "toggle $it" },
            turn = { asked += "turn $it" },
            move = { asked += "move $it" },
            remove = { asked += "remove" },
            putBack = { asked += "put back" },
            preview = { asked += "preview $it" },
            start = { asked += "start" },
            thumbnail = { null },
            recognise = { asked += "recognise $it" },
            downloadLanguage = { asked += "download" },
            dismissLanguage = { asked += "not now" },
            leaveOutLanguages = { asked += "leave out $it" },
            details =
                DetailsActions(
                    type = { asked += "type $it" },
                    changeCover = { asked += "change cover" },
                    keepCover = { asked += "keep cover" },
                    coverOf = { null },
                ),
            chooseCover = { asked += "cover $it" },
        )

    /** The design's router manual: a scan of 64 pages, 18 MB, in Download. */
    private val manual =
        CleanUpUiState(
            title = "Router manual",
            format = BookFormat.Pdf,
            size = 18_000_000,
            folder = "Download",
            count = 64,
            fixes = Fixes.forScans,
            pages = List(64) { PageChoice(it) }.toImmutableList(),
        )

    /** What's shown, once it is, so a test can show it changed. */
    private var shown: MutableState<CleanUpUiState>? = null

    private fun show(state: CleanUpUiState) {
        shown?.let {
            it.value = state
            return
        }
        val now = mutableStateOf(state).also { shown = it }
        compose.setContent {
            KendaiTheme {
                CleanUpScreen(state = now.value, actions = actions, onClose = { asked += "close" })
            }
        }
    }

    @Test
    fun `the book says what it is, and each fix is a switch`() {
        show(manual)

        compose.onNodeWithText("Scanned PDF · 64 pages · 18 MB · Download").assertExists()
        compose.onNodeWithText("Black and white").performClick()
        compose.onNodeWithText("Turn, move or remove pages").performClick()
        compose.onNodeWithText("Preview").performClick()
        compose.onNodeWithContentDescription("Close").performClick()

        val fixes = Fixes.forScans.copy(blackAndWhite = true)
        assertEquals(listOf("fixes $fixes", "pages", "preview", "close"), asked)
        // A scan has no text to lose.
        compose.onNodeWithText(PICTURES, substring = true).assertDoesNotExist()
    }

    @Test
    fun `Shrink is a switch under Text and size, on for scans and comics`() {
        show(manual)

        compose.onNodeWithText("TEXT AND SIZE").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Recompress oversized scans").assertExists()
        compose.onNodeWithText("Shrink").performScrollTo().performClick()

        assertEquals(listOf("fixes ${Fixes.forScans.copy(shrink = false)}"), asked)
        assertTrue(Fixes.forScans.shrink && Fixes.forComics.shrink)
        // A PDF with text is mostly made on a computer, its pictures no bigger than they need be.
        assertFalse(Fixes.forText.shrink)
        assertEquals(6, Fixes.forScans.count)
    }

    @Test
    fun `a PDF protected from changes is told its copy won't be`() {
        show(manual.copy(protectedFromChanges = true))

        compose.onNodeWithText("A password protects this PDF", substring = true).assertExists()
    }

    @Test
    fun `splitting says which half comes first`() {
        show(manual.copy(fixes = Fixes.forScans.copy(split = true), rightToLeft = true))

        compose.onNodeWithText("Right page first", substring = true).assertExists()
        compose.onNodeWithText("Left page first", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a PDF with text is told the fixes that make its pages pictures`() {
        show(manual.copy(hasText = true))

        compose.onNodeWithText(PICTURES, substring = true).assertExists()
    }

    @Test
    fun `the pages chosen are turned, moved or removed`() {
        show(manual.copy(step = CleanUpStep.Pages, chosen = persistentSetOf(3)))

        compose.onNodeWithText("64 of 64 pages kept").assertExists()
        compose.onNodeWithContentDescription("Page 2").performClick()
        compose.onNodeWithContentDescription("Page 1, turned right").assertDoesNotExist()
        compose.onNodeWithText("Turn right").performClick()
        compose.onNodeWithText("Earlier").performClick()
        compose.onNodeWithText("Remove").performClick()

        assertEquals(listOf("toggle 1", "turn 1", "move -1", "remove"), asked)
    }

    @Test
    fun `TalkBack is told a page is turned`() {
        val turned = List(64) { PageChoice(it, turns = if (it == 0) 1 else 0) }
        show(manual.copy(step = CleanUpStep.Pages, pages = turned.toImmutableList()))

        compose.onNodeWithContentDescription("Page 1, turned right").assertExists()
    }

    @Test
    fun `blank pages are shown left out, and can be put back`() {
        val looked = (0 until 64).associateWith { PageLook(0, 1, if (it == 1) 1 else 0) }
        show(
            manual.copy(
                step = CleanUpStep.Pages,
                chosen = persistentSetOf(1),
                looked = looked.toImmutableMap(),
            )
        )

        compose.onNodeWithText("63 of 64 pages kept").assertExists()
        compose.onNodeWithContentDescription("Page 2, blank, so it's left out").assertExists()
        compose.onNodeWithText("Blank").assertExists()
        compose.onNodeWithText("Put back").performClick()

        assertEquals(listOf("put back"), asked)
    }

    @Test
    fun `the job's button counts the pages it will make`() {
        val looked = (0 until 64).associateWith { PageLook(0, 1, if (it == 1) 1 else 0) }
        show(
            manual.copy(
                step = CleanUpStep.Preview,
                preview = PreviewPage(at = 0, page = 0),
                looked = looked.toImmutableMap(),
            )
        )

        compose.onNodeWithText("Clean up 63 pages").assertExists()
    }

    @Test
    fun `the preview goes through the pages kept, and starts the job`() {
        show(manual.copy(step = CleanUpStep.Preview, preview = PreviewPage(at = 0, page = 0)))

        compose.onNodeWithText("Router manual · 6 fixes").assertExists()
        compose.onNodeWithText("Page 1 of 64").assertExists()
        compose.onNodeWithContentDescription("Next page").performClick()
        compose.onNodeWithText("Clean up 64 pages").performClick()

        assertEquals(listOf("preview 1", "start"), asked)
    }

    /** English, as tessdata_fast's is: 4.1 MB. */
    private val english = Language("eng", "English", "English", 4_100_000, sha256 = "")

    @Test
    fun `Recognise text is above Shrink for a scan, saying the languages it reads`() {
        val installed = Recognition(installed = persistentListOf(english))
        show(manual.copy(fixes = Fixes.forScans.copy(recognise = true), recognition = installed))

        val recognise = compose.onNodeWithText("Recognise text").performScrollTo()
        compose.onNodeWithText("English · makes the text searchable").assertExists()
        val shrink = compose.onNodeWithText("Shrink").performScrollTo()
        assertTrue(recognise.getUnclippedBoundsInRoot().top < shrink.getUnclippedBoundsInRoot().top)
        recognise.performClick()

        assertEquals(listOf("recognise false"), asked)
    }

    @Test
    fun `with two languages, Recognise text reads in those chosen, but always one`() {
        val japanese = english.copy(code = "jpn", name = "Japanese")
        val both = Recognition(installed = persistentListOf(japanese, english))
        val on = Fixes.forScans.copy(recognise = true)
        show(manual.copy(fixes = on, recognition = both.copy(leftOut = persistentSetOf("jpn"))))
        compose.onNodeWithText("English · makes the text searchable").assertExists()

        compose.onNodeWithText("Languages").performScrollTo().performClick()
        compose.onNodeWithText("Read text in").assertExists()
        compose.onNode(hasText("English") and isToggleable()).performClick()
        compose.onNodeWithText("Done").assertIsNotEnabled()
        compose.onNode(hasText("Japanese") and isToggleable()).performClick()
        compose.onNodeWithText("Done").performClick()
        assertEquals(listOf("leave out [eng]"), asked)

        // With one, there's none to choose from, as on the board.
        show(manual.copy(fixes = on, recognition = Recognition(persistentListOf(english))))
        compose.onNodeWithText("Languages").assertDoesNotExist()
    }

    @Test
    fun `with no language, Recognise text offers one with its size, and says how it's coming`() {
        val none = Recognition(offers = english)
        show(manual.copy(recognition = none.copy(asking = true)))

        compose.onNodeWithText("Makes the text searchable").assertExists()
        compose.onNodeWithText("Download English?").assertExists()
        compose.onNodeWithText("English is 4.1 MB", substring = true).assertExists()
        compose.onNodeWithText("Download").performClick()
        assertEquals(listOf("download"), asked)

        val downloading = none.copy(stands = LanguageState.Downloading(bytesDone = 1_845_000))
        show(manual.copy(fixes = Fixes.forScans.copy(recognise = true), recognition = downloading))
        compose.onNodeWithText("Downloading English · 45%").assertExists()
        compose.onNodeWithText("Download English?").assertDoesNotExist()
    }

    @Test
    fun `the job waits for the language Recognise text needs to download`() {
        val downloading =
            Recognition(offers = english, stands = LanguageState.Downloading(bytesDone = 0))
        show(
            manual.copy(
                fixes = Fixes.forScans.copy(recognise = true),
                recognition = downloading,
                step = CleanUpStep.Preview,
                preview = PreviewPage(at = 0, page = 0),
            )
        )

        compose.onNodeWithText("Downloading English to recognise the text…").assertExists()
        compose.onNodeWithText("Clean up 64 pages").assertIsNotEnabled()
    }

    @Test
    fun `a language that didn't download says so, and a PDF with text has no Recognise text`() {
        show(
            manual.copy(recognition = Recognition(offers = english, stands = LanguageState.Failed))
        )
        compose.onNodeWithText("English didn't download. Try again.").assertExists()

        show(manual.copy(hasText = true))
        compose.onNodeWithText("Recognise text").assertDoesNotExist()
    }

    @Test
    fun `a language lost on its way says so, on the switch and as the job starts without it`() {
        val lost = Recognition(offers = english, lost = true)
        show(manual.copy(recognition = lost))
        compose.onNodeWithText("English didn't download. Try again.").assertExists()

        show(
            manual.copy(
                recognition = lost,
                step = CleanUpStep.Preview,
                preview = PreviewPage(at = 0, page = 0),
            )
        )
        compose
            .onNodeWithText("English didn't download, so the text won't be recognised.")
            .assertExists()
        compose.onNodeWithText("Clean up 64 pages").assertIsEnabled()
    }

    @Test
    fun `the details come after Text and size, and a blank title holds back the preview`() {
        val form = DetailsFormState(holmes, checkNotNull(DetailsOffer.of(BookFormat.Pdf)))
        show(manual.copy(details = form))

        compose.onNodeWithText("DETAILS").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Preview").assertIsEnabled()
        show(manual.copy(details = form.copy(typed = holmes.copy(title = ""))))

        compose.onNodeWithText("A book needs a title.").assertExists()
        compose.onNodeWithText("Preview").assertIsNotEnabled()
    }

    @Test
    fun `an EPUB has only its details, and writes them once one's changed`() {
        val form = DetailsFormState(holmes, checkNotNull(DetailsOffer.of(BookFormat.Epub)))
        val novel = CleanUpUiState("The Valley of Fear", BookFormat.Epub, 412_000, "Books")
        show(novel.copy(details = form))

        compose.onNodeWithText("EPUB · 412 KB · Books").assertExists()
        compose.onNodeWithText("PAGES").assertDoesNotExist()
        compose.onNodeWithText("Shrink").assertDoesNotExist()
        compose.onNodeWithText("Write the details").assertIsNotEnabled()
        show(novel.copy(details = form.copy(typed = holmes.copy(author = "A. C. Doyle"))))
        compose.onNodeWithText("Write the details").performClick()

        assertEquals(listOf("start"), asked)
    }

    @Test
    fun `a PDF opened to fix its details has only them, written without a preview`() {
        val form = DetailsFormState(holmes, checkNotNull(DetailsOffer.of(BookFormat.Pdf)))
        val fixing = manual.copy(fixes = Fixes.none, details = form, fixingDetails = true)
        show(fixing)

        compose.onNodeWithText("Fix the details").assertExists()
        // Headed by itself, not as a step of Clean up.
        compose.onNodeWithText("Clean up").assertDoesNotExist()
        compose.onNodeWithText("PAGES").assertDoesNotExist()
        compose.onNodeWithText("Write the details").assertIsNotEnabled()
        show(fixing.copy(details = form.copy(typed = holmes.copy(title = "Fear"))))
        compose.onNodeWithText("Write the details").performClick()

        assertEquals(listOf("start"), asked)
    }

    @Test
    fun `with every fix off and the pages as they were, the details are written unpreviewed`() {
        val form = DetailsFormState(holmes, checkNotNull(DetailsOffer.of(BookFormat.Pdf)))
        val typed = form.copy(typed = holmes.copy(title = "Fear"))
        show(manual.copy(fixes = Fixes.none, details = typed))

        compose.onNodeWithText("Preview").assertDoesNotExist()
        compose.onNodeWithText("Write the details").performClick()

        assertEquals(listOf("start"), asked)
    }

    @Test
    fun `a comic's cover is chosen from the pages it keeps`() {
        val form = DetailsFormState(holmes, checkNotNull(DetailsOffer.of(BookFormat.Cbz)))
        val pages = List(4) { PageChoice(it, removed = it == 1) }.toImmutableList()
        show(
            manual.copy(
                format = BookFormat.Cbz,
                pages = pages,
                details = form,
                step = CleanUpStep.Cover,
            )
        )

        compose.onNodeWithText("Choose the cover").assertExists()
        compose.onNodeWithContentDescription("Page 2").assertDoesNotExist()
        compose.onNodeWithContentDescription("Page 3").performClick()

        assertEquals(listOf("cover 2"), asked)
    }

    private val holmes =
        DetailsFields("The Valley of Fear", "Arthur Conan Doyle", "Sherlock Holmes", "4")

    private companion object {
        const val PICTURES = "make each page a picture"
    }
}
