package io.github.frankgrobbelaar.kendai.ui.details

import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.files.serverLocation
import io.github.frankgrobbelaar.kendai.library.About
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.GroupBookEntity
import io.github.frankgrobbelaar.kendai.library.GroupEntity
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Details: what's shown of one book, and how many pages it has. */
@RunWith(RobolectricTestRunner::class)
class BookDetailsViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    private val root = "/storage/emulated/0"
    private val path = "$root/Books/Holmes/Study.epub"

    private fun entity(format: BookFormat = BookFormat.Epub) =
        BookEntity(
            fingerprint = "study",
            title = "A Study in Scarlet",
            author = "Arthur Conan Doyle",
            series = "Sherlock Holmes",
            seriesIndex = 1.0,
            format = format,
            kind = format.kind,
            size = 412_000,
            addedAt = 1,
            hasCover = false,
            excerpt = "",
            seriesNumber = "1",
        )

    private fun opened(
        format: BookFormat = BookFormat.Epub,
        page: Int? = null,
        through: Double? = null,
    ): LibraryBook {
        val locations =
            listOfNotNull(
                    page?.let { "\"position\": $it" },
                    through?.let { "\"totalProgression\": $it" },
                )
                .joinToString()
        val locator = """{"href": "c.xhtml", "type": "text/html", "locations": {$locations}}"""
        return LibraryBook(entity(format), path, locator, through, readAt = 2)
    }

    private fun details(
        book: LibraryBook?,
        edit: EditEntity? = null,
        about: About = About("A first case.", "en"),
        lookup: DetailsLookup = lookupOf(book, edit),
    ): BookDetailsViewModel {
        val groups =
            listOf(
                GroupEntity("read", "To read", parent = null),
                GroupEntity("mysteries", "Mysteries", parent = null),
                GroupEntity("poems", "Poems", parent = null),
            )
        val members =
            listOf(
                GroupBookEntity("read", "study"),
                GroupBookEntity("mysteries", "study"),
                GroupBookEntity("poems", "sonnets"),
            )
        return BookDetailsViewModel(
            page = BookDetailsPage("study", path),
            lookup = lookup,
            groups = flowOf(groups to members),
            servers =
                flowOf(listOf(Server("nas", "NAS", Server.Kind.Smb, host = "nas", port = 445))),
            coverOf = { File(it) },
            about = { about },
            root = root,
        )
    }

    /** The library, with [book], whose files are at [path] and on the NAS, and its [edit]. */
    private fun lookupOf(book: LibraryBook?, edit: EditEntity?) =
        DetailsLookup(
            book = { flowOf(book) },
            copies = {
                flowOf(listOf(path, serverLocation("nas", "/Books/Holmes/Study.epub")))
            },
            edit = { flowOf(edit) },
            at = { flowOf("study") },
        )

    @Test
    fun `details show the book, where each of its files is, and its groups`() = runTest {
        val screen = details(opened(page = 3, through = 0.25))
        backgroundScope.launch { screen.state.collect {} }

        val shown = checkNotNull(screen.state.first { it.shown?.language == "en" }.shown)

        assertEquals("A Study in Scarlet", shown.book.title)
        assertEquals("Sherlock Holmes", shown.series)
        assertEquals("1", shown.seriesNumber)
        assertEquals(
            listOf(
                CopyPlace(path, server = null, folders = listOf("Books", "Holmes")),
                CopyPlace(
                    serverLocation("nas", "/Books/Holmes/Study.epub"),
                    server = "NAS",
                    folders = listOf("Books", "Holmes"),
                ),
            ),
            shown.copies,
        )
        assertEquals(listOf("Mysteries", "To read"), shown.groups)
        assertEquals("A first case.", shown.description)
        assertEquals(25, shown.book.progress?.percent)
    }

    @Test
    fun `a description or language edited in kendai wins over the file's`() = runTest {
        val edit = EditEntity("study", description = "Holmes meets Watson.")
        val screen = details(opened(), edit)
        backgroundScope.launch { screen.state.collect {} }

        val shown = checkNotNull(screen.state.first { it.shown?.language == "en" }.shown)

        assertEquals("Holmes meets Watson.", shown.description)
    }

    @Test
    fun `once its file is written again, details show the book it is now`() = runTest {
        val written = opened().run { copy(book = book.copy(fingerprint = "study-2")) }
        val library = MutableStateFlow(mapOf("study" to opened()))
        val lookup =
            DetailsLookup(
                book = { fingerprint -> library.map { it[fingerprint] } },
                copies = { fingerprint ->
                    library.map { if (fingerprint in it) listOf(path) else emptyList() }
                },
                edit = { flowOf(null) },
                at = { library.map { it.keys.single() } },
            )
        val screen = details(opened(), lookup = lookup)
        backgroundScope.launch { screen.state.collect {} }
        screen.state.first { it.shown?.book?.fingerprint == "study" }

        library.value = mapOf("study-2" to written)

        val shown = screen.state.first { it.shown?.book?.fingerprint == "study-2" }
        assertEquals(false, shown.gone)
        assertEquals("A Study in Scarlet", shown.shown?.book?.title)
    }

    @Test
    fun `a book no longer in the library says so`() = runTest {
        val screen = details(book = null)
        backgroundScope.launch { screen.state.collect {} }

        assertEquals(BookDetailsUiState(gone = true), screen.state.first { it.gone })
    }

    @Test
    fun `a PDF's or a comic's pages are counted exactly from its place`() {
        val pdf = opened(BookFormat.Pdf, page = 10, through = 10 / 240.0)
        val comic = opened(BookFormat.Cbz, page = 1, through = 1 / 24.0)

        assertEquals(PageCount(240, exact = true), pageCountOf(pdf))
        assertEquals(PageCount(24, exact = true), pageCountOf(comic))
    }

    @Test
    fun `a PDF's or a comic's pages never opened are those its file counts`() = runTest {
        val comic = LibraryBook(entity(BookFormat.Cbz), path, null, null, null)
        val screen = details(comic, about = About(pages = 24))
        backgroundScope.launch { screen.state.collect {} }

        val shown = screen.state.first { it.shown?.pages != null }.shown

        assertEquals(PageCount(24, exact = true), shown?.pages)
    }

    @Test
    fun `a reflowed book's pages are about as many, once it's far enough in`() {
        // Halfway through its 120th page of 240.
        val far = opened(page = 120, through = 119.5 / 240)
        val near = opened(page = 3, through = 2.5 / 240)

        assertEquals(PageCount(240, exact = false), pageCountOf(far))
        assertNull(pageCountOf(near))
    }

    @Test
    fun `a guide, or a book never opened, has no pages to count`() {
        assertNull(pageCountOf(opened(BookFormat.Txt, page = 120, through = 0.5)))
        assertNull(pageCountOf(LibraryBook(entity(), path, null, null, null)))
    }
}
