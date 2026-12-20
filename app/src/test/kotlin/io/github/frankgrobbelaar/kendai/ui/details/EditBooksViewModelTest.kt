package io.github.frankgrobbelaar.kendai.ui.details

import android.database.sqlite.SQLiteFullException
import android.graphics.Color
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.cleanup.FakePdfPages
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.cleanup.Pages
import io.github.frankgrobbelaar.kendai.convert.EpubSamples
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.serverLocation
import io.github.frankgrobbelaar.kendai.jobs.FakeConverter
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.About
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.Edits
import io.github.frankgrobbelaar.kendai.library.EditsDao
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.RemovalEntity
import io.github.frankgrobbelaar.kendai.library.Removed
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * Edit details: what it keeps in kendai, what it writes into files once that's asked, and the
 * covers it's given.
 */
// Android's real picture drawing, for a page made a cover.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class EditBooksViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private val covers by lazy { Covers(temporary.newFolder("covers")) }
    private val books by lazy { temporary.newFolder("Books") }

    /** The books saved in the jobs' places, by their old files' names. */
    private val saved = mutableListOf<String>()

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .setQueryCoroutineContext(StandardTestDispatcher(main.dispatcher.scheduler))
                .build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun TestScope.edits() =
        Edits(database.edits(), covers, io = StandardTestDispatcher(testScheduler), clock = { 5 })

    /**
     * A book with a file called [name] on the device, or, if it's at a [path] on a server, known by
     * its name.
     */
    private fun shelved(name: String, format: BookFormat, path: String? = null): ShelvedBook {
        val file = File(books, name).apply { writeText(name) }
        val book =
            BookEntity(
                // As the file's own, so a job saving a book written again finds it unchanged.
                fingerprint = if (path == null) Fingerprint.of(file) else name,
                title = name.substringBefore('.'),
                author = "Jane Austen",
                series = "",
                seriesIndex = null,
                format = format,
                kind = format.kind,
                size = 1_000,
                addedAt = 1,
                hasCover = false,
                excerpt = "",
            )
        return ShelvedBook(book, path ?: file.path)
    }

    private val emma by lazy { shelved("Emma.epub", BookFormat.Epub) }
    private val susan by lazy {
        shelved("Susan.epub", BookFormat.Epub, serverLocation("nas", "/Books/Susan.epub"))
    }
    private val manual by lazy { shelved("Manual.pdf", BookFormat.Pdf) }

    /** Kendai's jobs, writing a line in place of a book's details. */
    private fun TestScope.jobs() =
        Jobs(
            scope = backgroundScope,
            folder = temporary.newFolder(),
            converter = FakeConverter(),
            shelf = { book, _, _, _ -> saved += File(book.path).name },
            offline = FetchedBooks(temporary.newFolder(), DeviceFileSystem(), { _, _ -> }),
            cleaner =
                Cleaner { source, _, cleanup, to, _ ->
                    to.writeText("${cleanup.details} for ${source.name}")
                    emptyList()
                },
            io = StandardTestDispatcher(testScheduler),
        )

    /** Edit details for [shelf], whose one book's file says what [about] does. */
    private fun TestScope.screen(
        vararg shelf: ShelvedBook,
        jobs: Jobs = jobs(),
        handle: SavedStateHandle = SavedStateHandle(),
        picked: PickedCover = PickedCover.Refused(PictureProblem.Unreadable),
        about: About = About("Her matchmaking.", "en"),
        edits: Edits = edits(),
        scratch: File = temporary.newFolder(),
        opened: MutableList<File> = mutableListOf(),
        appScope: CoroutineScope = backgroundScope,
    ) =
        EditBooksViewModel(
            key = EditBooks(shelf.map { it.path }),
            booksAt = { paths -> shelf.filter { it.path in paths } },
            authorsOf = { fingerprints -> fingerprints.associateWith { listOf("Jane Austen") } },
            edits = edits,
            about = { about },
            jobs = jobs,
            coverOf = covers::fileOf,
            openPages = { _, _, folder ->
                opened += folder
                FakePdfPages(listOf(Pages.text(), Pages.text(seed = 2)))
            },
            scratch = scratch,
            keepPicture = { picked },
            appScope = appScope,
            saved = handle,
            root = books.path,
            io = StandardTestDispatcher(testScheduler),
            languages = { listOf("en", "fr") },
        )

    /** The form, once it's ready: for one book, once its file's description is read. */
    private suspend fun EditBooksViewModel.form(): EditForm =
        checkNotNull(state.first { it.form?.run { !one || about != null } == true }.form)

    @Test
    fun `details typed are kept in kendai, and the screen closes once they're saved`() = runTest {
        val jobs = jobs()
        val screen = screen(emma, jobs = jobs)
        val form = screen.form()
        assertEquals("Her matchmaking.", form.typed.description)

        screen.type(form.typed.copy(title = "Emma Woodhouse", language = "fr"))
        screen.save()
        screen.state.first { it.saved }

        val edit = checkNotNull(edits().of(emma.book.fingerprint).first())
        assertEquals("Emma Woodhouse", edit.title)
        assertEquals("fr", edit.language)
        assertEquals(null, edit.description)
        assertTrue(jobs.all.value.isEmpty())
    }

    @Test
    fun `writing into the files asks first, then writes each file that can take it`() = runTest {
        val jobs = jobs()
        val screen = screen(emma, susan, jobs = jobs)
        val form = screen.form()
        assertEquals(listOf(emma.book.fingerprint), form.writable.map { it.fingerprint })

        screen.type(form.typed.copy(author = "J. Austen", write = true))
        screen.save()
        val asking = screen.state.first { it.asking != null }
        assertEquals(listOf("Emma" to 1_000L), asking.asking?.map { it.title to it.size })
        assertFalse(asking.saving)

        screen.write()
        screen.state.first { it.saved }
        jobs.all.first { all -> all.singleOrNull()?.status == Job.Status.Saved }

        assertEquals(
            "NewDetails(title=null, author=J. Austen, series=null, cover=null, others=[]) " +
                "for Emma.epub",
            File(emma.path).readText(),
        )
        assertEquals(listOf("Emma.epub"), saved)
        assertEquals(
            listOf("J. Austen", "J. Austen"),
            listOf(emma, susan).map { edits().of(it.book.fingerprint).first()?.author },
        )
    }

    @Test
    fun `writing asked twice, as by a double tap, writes once`() = runTest {
        val jobs = jobs()
        val screen = screen(emma, jobs = jobs)
        val form = screen.form()
        screen.type(form.typed.copy(title = "Emma Woodhouse", write = true))
        screen.save()
        screen.state.first { it.asking != null }

        screen.write()
        screen.write()
        screen.state.first { it.saved }

        assertEquals(1, jobs.all.value.size)
    }

    @Test
    fun `saving that fails says so, and saving again saves`() = runTest {
        val dao = FullEditsDao()
        val edits = Edits(dao, covers, io = StandardTestDispatcher(testScheduler))
        val screen = screen(emma, edits = edits)
        val form = screen.form()
        screen.type(form.typed.copy(title = "Emma Woodhouse"))

        dao.full = true
        screen.save()
        val failed = screen.state.first { it.failed }
        assertFalse(failed.saving)
        assertFalse(failed.saved)

        dao.full = false
        screen.save()
        val saved = screen.state.first { it.saved }

        assertFalse(saved.failed)
        assertEquals("Emma Woodhouse", dao.kept[emma.book.fingerprint]?.title)
    }

    @Test
    fun `not writing after all goes back to the form, saving nothing`() = runTest {
        val screen = screen(emma)
        val form = screen.form()

        screen.type(form.typed.copy(title = "Emma Woodhouse", write = true))
        screen.save()
        screen.state.first { it.asking != null }
        screen.dontWrite()

        val now = screen.state.first { it.asking == null }
        assertFalse(now.saved)
        assertEquals(null, edits().of(emma.book.fingerprint).first())
    }

    @Test
    fun `what's typed outlives kendai being closed behind its back`() = runTest {
        val handle = SavedStateHandle()
        val first = screen(emma, handle = handle)
        val form = first.form()
        first.type(form.typed.copy(title = "Emma Woodhouse"))

        val again = screen(emma, handle = handle)

        assertEquals("Emma Woodhouse", again.form().typed.title)
    }

    @Test
    fun `a page chosen is kept in kendai as a PDF's cover`() = runTest {
        val screen = screen(manual)
        screen.form()

        screen.choosePage()
        assertEquals(2, screen.state.first { it.pages?.count != null }.pages?.count)
        assertNotNull(screen.thumbnail(1))
        screen.pickPage(1)
        assertEquals(CoverPick.Page(1), screen.form().typed.cover)
        screen.save()
        screen.state.first { it.saved }

        val fingerprint = manual.book.fingerprint
        val cover = checkNotNull(edits().of(fingerprint).first()?.cover)
        assertEquals("$fingerprint-5", cover)
        assertTrue(covers.fileOf(cover).exists())
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `a book's pages are opened in the screen's own folder, which goes as it closes`() =
        runTest {
            val scratch = File(temporary.root, "pages/one")
            val opened = mutableListOf<File>()
            val store = ViewModelStore()
            // Kendai's scope, whose work the test waits for.
            val app = CoroutineScope(StandardTestDispatcher(testScheduler))
            val factory = viewModelFactory {
                initializer { screen(manual, scratch = scratch, opened = opened, appScope = app) }
            }
            val screen = ViewModelProvider(store, factory)[EditBooksViewModel::class.java]
            screen.form()
            screen.choosePage()
            screen.state.first { it.pages?.count != null }
            assertEquals(listOf(scratch), opened)
            assertTrue(scratch.isDirectory)

            store.clear()
            advanceUntilIdle()

            assertFalse(scratch.exists())
        }

    @Test
    fun `a picture picked without writing is kept as picked, and written so later`() = runTest {
        val png = EpubSamples.png(Color.RED, size = 64)
        val file = temporary.newFile("cover.png").apply { writeBytes(png) }
        val screen = screen(emma, picked = PickedCover.Kept(file))
        screen.form()
        screen.pickPicture("content://media/picker/0/1")
        screen.state.first { it.form?.typed?.cover is CoverPick.Picture }
        screen.save()
        screen.state.first { it.saved }

        val cover = checkNotNull(edits().of(emma.book.fingerprint).first()?.cover)
        assertArrayEquals(png, covers.pickedOf(cover).readBytes())
        val again = screen(emma)
        again.type(again.form().typed.copy(write = true))
        assertEquals(
            NewCover.Picture(covers.pickedOf(cover).path),
            again.form().written()[emma.book.fingerprint]?.cover,
        )
    }

    @Test
    fun `a cover kept for edits that can't be saved goes with them`() = runTest {
        val dao = FullEditsDao()
        val edits = Edits(dao, covers, io = StandardTestDispatcher(testScheduler))
        val png = EpubSamples.png(Color.RED, size = 64)
        val file = temporary.newFile("cover.png").apply { writeBytes(png) }
        val screen = screen(emma, edits = edits, picked = PickedCover.Kept(file))
        screen.form()
        screen.pickPicture("content://media/picker/0/1")
        screen.state.first { it.form?.typed?.cover is CoverPick.Picture }

        dao.full = true
        screen.save()
        screen.state.first { it.failed }

        // Neither the cover nor the picture it was picked as stays, as nothing names them.
        assertEquals(emptyList<String>(), File(temporary.root, "covers").list().orEmpty().toList())
    }

    @Test
    fun `a picture that can't be a cover says why`() = runTest {
        val screen = screen(emma, picked = PickedCover.Refused(PictureProblem.TooBig))
        screen.form()

        screen.pickPicture("content://media/picker/0/1")

        assertEquals(PictureProblem.TooBig, screen.state.first { it.refused != null }.refused)
        assertEquals(CoverPick.Keep, screen.form().typed.cover)
    }

    @Test
    fun `books no longer in the library say so`() = runTest {
        val screen = screen()

        assertEquals(
            EditUiState(gone = true),
            screen.state.first { it.gone }.copy(languages = emptyList()),
        )
    }

    @Test
    fun `a description typed before the file's is read stays as typed`() = runTest {
        val handle = SavedStateHandle()
        val first = screen(emma, handle = handle, about = About())
        val form = first.form()
        first.type(form.typed.copy(description = "Typed first."))

        val again = screen(emma, handle = handle)

        val read = again.form()
        assertEquals("Typed first.", read.typed.description)
        assertEquals("en", read.typed.language)
    }
}

/** Edits kept in memory, which can't be kept while the device is [full]. */
private class FullEditsDao : EditsDao() {
    var full = false
    val kept = mutableMapOf<String, EditEntity>()

    override fun edit(fingerprint: String) = flowOf(kept[fingerprint])

    override suspend fun editsOf(fingerprints: List<String>): List<EditEntity> {
        if (full) throw SQLiteFullException("database or disk is full")
        return fingerprints.mapNotNull(kept::get)
    }

    override suspend fun names(name: String) = kept.values.any { it.cover == name }

    override suspend fun hasFileBesides(fingerprint: String, path: String) = false

    override suspend fun removedAt(kind: Removed, key: String): Long? = null

    override suspend fun put(edits: List<EditEntity>) = edits.forEach { kept[it.fingerprint] = it }

    override suspend fun delete(fingerprints: List<String>) = fingerprints.forEach { kept -= it }

    override suspend fun putRemovals(removals: List<RemovalEntity>) = Unit
}
