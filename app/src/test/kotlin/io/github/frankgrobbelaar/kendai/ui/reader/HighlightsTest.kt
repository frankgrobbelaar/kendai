package io.github.frankgrobbelaar.kendai.ui.reader

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class HighlightsTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()
    private val application = RuntimeEnvironment.getApplication()
    private val database =
        Room.inMemoryDatabaseBuilder(application, LibraryDatabase::class.java).build()

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun row(
        id: String,
        words: String,
        colour: HighlightColour,
        note: String,
        page: Int,
        chapter: String?,
    ) =
        HighlightRow(
            id = id,
            locator =
                Locator(
                    href = checkNotNull(Url("OEBPS/ch$page.xhtml")),
                    mediaType = MediaType.XHTML,
                    text = Locator.Text(highlight = words),
                ),
            colour = colour,
            note = note,
            page = page,
            chapter = chapter,
        )

    private val november =
        row(
            "november",
            "…whenever it is a damp, drizzly November in my soul…",
            HighlightColour.Seal,
            note = "",
            page = 3,
            chapter = "Chapter 1 · Loomings",
        )
    private val cannibal =
        row(
            "cannibal",
            "Better sleep with a sober cannibal than a drunken Christian.",
            HighlightColour.Slate,
            note = "The moment Ishmael changes his mind about Queequeg.",
            page = 24,
            chapter = null,
        )

    @Test
    fun `the Highlights tab counts highlights and notes, and each goes to its words`() {
        compose.setContent {
            KendaiTheme {
                HighlightsList(persistentListOf(november, cannibal), onGo = { asked += it.id })
            }
        }

        compose.onNodeWithText("2 highlights · 1 note · in reading order").assertExists()
        compose.onNodeWithText("Chapter 1 · Loomings · page 3").assertExists()
        compose.onNodeWithText(cannibal.note).assertExists()
        compose.onNodeWithText("Page 24").assertExists()
        compose.onNodeWithText(cannibal.words).performClick()
        assertEquals(listOf("cannibal"), asked)
    }

    @Test
    fun `a book without highlights says how to make one`() {
        compose.setContent { KendaiTheme { HighlightsList(persistentListOf(), onGo = {}) } }

        compose.onNodeWithText("No highlights yet", substring = true).assertExists()
    }

    @Test
    fun `highlights export as text, each with where it is, its words and its note`() {
        val text = exportText(application.resources, "Moby-Dick", listOf(november, cannibal))

        assertEquals(
            listOf(
                "Moby-Dick",
                "",
                "Chapter 1 · Loomings · page 3",
                "“…whenever it is a damp, drizzly November in my soul…”",
                "",
                "Page 24",
                "“Better sleep with a sober cannibal than a drunken Christian.”",
                "Note: The moment Ishmael changes his mind about Queequeg.",
                "",
            ),
            text.split("\n"),
        )
    }

    @Test
    fun `Export shares the highlights as text, with the book's title`() {
        compose.setContent {
            KendaiTheme {
                ExportHighlights("Moby-Dick", persistentListOf(november), save = { _, _ -> true })
            }
        }

        compose.onNodeWithText("Export").performClick()
        compose.onNodeWithText("Share").performClick()

        val chooser = checkNotNull(shadowOf(application).nextStartedActivity)
        val shared = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        assertEquals("Highlights from Moby-Dick", shared?.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals(
            exportText(application.resources, "Moby-Dick", listOf(november)),
            shared?.getStringExtra(Intent.EXTRA_TEXT),
        )
    }

    @Test
    fun `highlights are saved to the file chosen, or say they couldn't be`() = runTest {
        val file = Uri.parse("content://documents/highlights.txt")
        val full = Uri.parse("content://documents/full.txt")
        val written = ByteArrayOutputStream()
        val resolver = shadowOf(application.contentResolver)
        resolver.registerOutputStream(file, written)
        resolver.registerOutputStream(
            full,
            object : OutputStream() {
                override fun write(b: Int) = throw IOException("No room")
            },
        )
        val highlighting = highlighting()

        assertEquals(true, highlighting.save("Moby-Dick\n", file))
        assertEquals("Moby-Dick\n", written.toString(Charsets.UTF_8.name()))
        assertEquals(false, highlighting.save("Moby-Dick\n", full))
    }

    private fun TestScope.highlighting() =
        Highlighting(
            marks = Marks(database.marks()),
            fingerprint = "fingerprint",
            scope = this,
            documents = application.contentResolver,
            io = StandardTestDispatcher(testScheduler),
        )

    @Test
    fun `a note is saved with the colour chosen`() {
        var saved: Pair<HighlightColour, String>? = null
        compose.setContent {
            KendaiTheme {
                NoteForm(
                    highlight = november,
                    onSave = { colour, note -> saved = colour to note },
                    onCancel = { asked += "cancel" },
                )
            }
        }

        compose.onNodeWithText(november.words).assertExists()
        compose.onNodeWithText("Chapter 1 · Loomings · page 3").assertExists()
        compose.onNodeWithContentDescription("Sage").performClick()
        compose.onNodeWithContentDescription("Your note").performTextInput("A grey mood.")
        compose.onNodeWithText("Save").performClick()

        assertEquals(HighlightColour.Sage to "A grey mood.", saved)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `a highlight's note can be left as it was, or the highlight removed`() {
        compose.setContent {
            KendaiTheme {
                NoteForm(
                    highlight = cannibal,
                    onSave = { _, _ -> asked += "save" },
                    onCancel = { asked += "cancel" },
                    onRemove = { asked += "remove" },
                )
            }
        }

        compose.onNodeWithText(cannibal.note).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Remove highlight").performClick()

        assertEquals(listOf("cancel", "remove"), asked)
    }

    @Test
    fun `e-ink has no colours to choose for a note`() {
        compose.setContent {
            KendaiTheme(eink = true) {
                NoteForm(highlight = november, onSave = { _, _ -> }, onCancel = {})
            }
        }

        compose.onNodeWithText("Colour").assertDoesNotExist()
        compose.onNodeWithContentDescription("Sage").assertDoesNotExist()
    }
}
