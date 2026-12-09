package io.github.frankgrobbelaar.kendai.ui.reader

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class HighlightsTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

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
        compose.setContent { KendaiTheme { Highlights(persistentListOf(november, cannibal)) } }

        compose.onNodeWithText("2 highlights · 1 note · in reading order").assertExists()
        compose.onNodeWithText("Chapter 1 · Loomings · page 3").assertExists()
        compose.onNodeWithText(cannibal.note).assertExists()
        compose.onNodeWithText("Page 24").assertExists()
        compose.onNodeWithText(cannibal.words).performClick()
        assertEquals(listOf("go cannibal"), asked)
    }

    @Test
    fun `each highlight in the tab can be edited or removed, as a bookmark can`() {
        compose.setContent { KendaiTheme { Highlights(persistentListOf(november, cannibal)) } }

        compose.onAllNodesWithContentDescription("More for this highlight")[1].performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.onAllNodesWithContentDescription("More for this highlight")[0].performClick()
        compose.onNodeWithText("Remove").performClick()

        assertEquals(listOf("edit cannibal", "remove november"), asked)
    }

    @Test
    fun `a book without highlights says how to make one, once they've been read`() {
        var highlights by mutableStateOf<ImmutableList<HighlightRow>?>(null)
        compose.setContent { KendaiTheme { Highlights(highlights) } }
        compose.onNodeWithText("No highlights yet", substring = true).assertDoesNotExist()

        highlights = persistentListOf()

        compose.onNodeWithText("No highlights yet", substring = true).assertExists()
    }

    @Composable
    private fun Highlights(highlights: ImmutableList<HighlightRow>?) {
        HighlightsList(
            highlights = highlights,
            onGo = { asked += "go ${it.id}" },
            onEdit = { asked += "edit ${it.id}" },
            onRemove = { asked += "remove ${it.id}" },
        )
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
        val text = exportText(application.resources, "Moby-Dick", listOf(november))

        val shared = exported(text)

        assertEquals("Highlights from Moby-Dick", shared.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals(text, shared.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun `highlights too many to share as text are shared as a file, which the app may read`() {
        // FileProvider finds a file's folder by the slashes in its path, which Windows hasn't, so
        // this runs where Android's paths do, as on CI.
        assumeTrue(File.separatorChar == '/')
        val text = exportText(application.resources, "Moby-Dick", List(1_000) { cannibal })

        val shared = exported(text)

        val file = checkNotNull(shared.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals("${application.packageName}.files", file.authority)
        assertEquals(file, shared.clipData?.getItemAt(0)?.uri)
        assertEquals(
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
            shared.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
        assertEquals(null, shared.getStringExtra(Intent.EXTRA_TEXT))
        val read = application.contentResolver.openInputStream(file)?.use { it.reader().readText() }
        assertEquals(text, read)
    }

    /** What Export shares, its text being [text], as the app chosen gets it. */
    private fun exported(text: String): Intent {
        compose.setContent {
            KendaiTheme {
                ExportHighlights(
                    "Moby-Dick",
                    enabled = true,
                    export = { text },
                    save = { true },
                )
            }
        }

        compose.onNodeWithText("Export").performClick()
        compose.onNodeWithText("Share").performClick()

        compose.waitUntil(timeoutMillis = 5_000) {
            shadowOf(application).peekNextStartedActivity() != null
        }
        val chooser = checkNotNull(shadowOf(application).nextStartedActivity)
        return checkNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
    }

    @Test
    fun `highlights are saved as the file's app lets them be, or taken away with what's written`() =
        runTest {
            val documents = Robolectric.setupContentProvider(Documents::class.java, DOCUMENTS)
            documents.folder = folder.root
            val file = Uri.parse("content://$DOCUMENTS/highlights.txt")
            val full = Uri.parse("content://$DOCUMENTS/full.txt")
            shadowOf(application.contentResolver)
                .registerOutputStream(
                    full,
                    object : OutputStream() {
                        override fun write(b: Int) = throw IOException("No room")
                    },
                )
            val highlighting = highlighting()

            assertEquals(true, highlighting.save(file))
            assertEquals("Moby-Dick\n", File(folder.root, "highlights.txt").readText())
            assertEquals(false, highlighting.save(full))
            assertEquals(listOf(full), documents.deleted)
        }

    @Test
    fun `a file's app that can't open the file, or take it away, is a save that failed`() =
        runTest {
            val documents = Robolectric.setupContentProvider(Documents::class.java, DOCUMENTS)
            documents.folder = folder.root
            documents.broken = true
            val file = Uri.parse("content://$DOCUMENTS/highlights.txt")

            assertEquals(false, highlighting().save(file))
            documents.keeps = true
            assertEquals(false, highlighting().save(file))
            assertEquals(listOf(file), documents.deleted)
        }

    @Test
    fun `a save given up before the highlights are written takes the new file away`() = runTest {
        val documents = Robolectric.setupContentProvider(Documents::class.java, DOCUMENTS)
        documents.folder = folder.root
        val file = Uri.parse("content://$DOCUMENTS/highlights.txt")
        val highlighting = highlighting(text = { awaitCancellation() })

        val saving = launch { highlighting.save(file) }
        // The save starts, and waits for the highlights' text.
        yield()
        saving.cancelAndJoin()

        assertEquals(listOf(file), documents.deleted)
    }

    @Test
    fun `words whose letters aren't known are the highlight at their very place`() = runTest {
        Marks(database.marks()).highlight("fingerprint", ishmaelOnPage, HighlightColour.Sage)
        val highlighting = highlighting()
        val words = Selected(ishmaelOnPage, letters = null)

        assertEquals(HighlightColour.Sage, highlighting.around(words)?.colour)
        val elsewhere = ishmaelOnPage.copy(locations = Locator.Locations(progression = 0.5))
        assertEquals(null, highlighting.around(Selected(elsewhere, letters = null)))
    }

    @Test
    fun `a file shared is kept a day, as the app it went to may still be reading it`() {
        val shared = folder.newFolder("shared")
        val now = 10 * DAY
        val old = File(shared, "Moby-Dick.txt").apply { writeText("Old") }
        old.setLastModified(now - DAY - 1)
        val recent = File(shared, "Typee.txt").apply { writeText("Recent") }
        recent.setLastModified(now - DAY + 1)

        val file = sharedFile(shared, "Highlights", "Omoo", now)

        assertEquals("Highlights", file.readText())
        assertEquals(listOf("Omoo.txt", "Typee.txt"), shared.list()?.sorted())
    }

    @Test
    fun `a shared file's long name is cut short, without cutting a letter in two`() {
        val shared = folder.newFolder("shared")
        // A face with tears of joy, two of Java's characters, straddling the 80th.
        val name = "Moby/Dick " + "a".repeat(69) + "\uD83D\uDE02" + "b".repeat(20)

        val file = sharedFile(shared, "Highlights", name, now = 0L)

        assertEquals("Moby-Dick " + "a".repeat(69) + ".txt", file.name)
    }

    private fun TestScope.highlighting(text: suspend () -> String = { "Moby-Dick\n" }) =
        Highlighting(
            marks = Marks(database.marks()),
            fingerprint = "fingerprint",
            scope = this,
            documents = application.contentResolver,
            text = text,
            io = StandardTestDispatcher(testScheduler),
        )

    /** "Ishmael", as a fixed-layout page quotes it. */
    private val ishmaelOnPage =
        Locator(
            href = checkNotNull(Url("page-3.xhtml")),
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(progression = 0.25),
            text = Locator.Text(before = "Call me ", highlight = "Ishmael", after = "."),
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
        compose.onNodeWithText("Your note").performTextInput("A grey mood.")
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
    fun `the note's field is known by its label, and reads as what's typed in it`() {
        compose.setContent {
            KendaiTheme { NoteForm(highlight = november, onSave = { _, _ -> }, onCancel = {}) }
        }

        compose.onNodeWithText("Your note").performTextInput("A grey mood.")

        compose
            .onNode(hasSetTextAction())
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
            .assert(hasText("A grey mood."))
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

/**
 * A documents app as some are: it opens a file to write with "w", never "wt", and takes a file away
 * when asked to delete it, as Android asks it to, by its URI. Some fail as Android's own don't: one
 * that's [broken] can't open a file, and one that [keeps] files can't take one away.
 */
internal class Documents : ContentProvider() {
    lateinit var folder: File
    val deleted = mutableListOf<Uri>()
    var broken = false
    var keeps = false

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        check(!broken) { "The storage has gone" }
        if (mode != "w") throw FileNotFoundException("Files open to write with w, not $mode")
        val file = File(folder, checkNotNull(uri.lastPathSegment))
        return ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE,
        )
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        // DocumentsContract.deleteDocument's method, and where it puts the file's URI.
        if (method == "android:deleteDocument") {
            check(!keeps) { "Failed to delete" }
            deleted += checkNotNull(extras?.getParcelable("uri", Uri::class.java))
        }
        return null
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0
}

private const val DOCUMENTS = "io.github.frankgrobbelaar.kendai.test.documents"

private const val DAY = 24 * 60 * 60 * 1_000L
