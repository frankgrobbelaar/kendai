package io.github.frankgrobbelaar.kendai.ui.cleanup

import android.os.Bundle
import android.os.Parcel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.cleanup.DrawnPage
import io.github.frankgrobbelaar.kendai.cleanup.FakePdfPages
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.PageSource
import io.github.frankgrobbelaar.kendai.cleanup.Pages
import io.github.frankgrobbelaar.kendai.cleanup.PdfPages
import io.github.frankgrobbelaar.kendai.cleanup.PlannedPage
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.jobs.FakeConverter
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CleanUpViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val temporary = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs by lazy {
        Jobs(
            scope,
            temporary.newFolder("jobs"),
            FakeConverter(),
            shelf = { _, _, _ -> },
            offline =
                FetchedBooks(
                    temporary.newFolder("offline"),
                    DeviceFileSystem(),
                    allocate = { _, _ -> },
                ),
            // The job waits, as only what it's given is checked.
            cleaner = Cleaner { _, _, _, _, _ -> awaitCancellation() },
        )
    }
    private val book by lazy {
        val file = File(temporary.root, "Manual.pdf").apply { writeText("A scan") }
        CleanUpBook("fingerprint", file.path, "Manual")
    }

    /** A scan's three pages: words, a blank page, and words again. */
    private val scan = FakePdfPages(listOf(Pages.text(), Pages.blank(), Pages.text(seed = 2)))

    /** The screens made, whose looking through their pages stops with each test. */
    private val screens = mutableListOf<CleanUpViewModel>()

    /**
     * Where the screens read files and fix pages: on the test's own scheduler, so none of it
     * carries on after a test on another thread, to come back to the main thread while the next
     * test swaps it.
     */
    private val background = StandardTestDispatcher(main.dispatcher.scheduler)

    @After
    fun stop() {
        screens.forEach { it.viewModelScope.cancel() }
        scope.cancel()
    }

    private fun viewModel(
        pages: PageSource = scan,
        saved: SavedStateHandle = SavedStateHandle(),
        rightToLeft: Boolean? = null,
    ) =
        CleanUpViewModel(
                book,
                jobs,
                openPages = { _, _ -> pages },
                chosenRightToLeft = { rightToLeft },
                appScope = scope,
                saved = saved,
                io = background,
                compute = background,
            )
            .also(screens::add)

    @Test
    fun `a scan starts with a scan's fixes and all its pages, and a PDF with text without`() =
        runTest {
            val opened = viewModel().state.first { it.open }
            val withText = viewModel(FakePdfPages(listOf(Pages.text()), text = true))

            assertEquals(3, opened.count)
            assertEquals(Fixes.forScans, opened.fixes)
            assertEquals(List(3) { PageChoice(it) }, opened.pages)
            assertEquals(Fixes.forText, withText.state.first { it.open }.fixes)
        }

    @Test
    fun `a PDF a password protects from changes says so`() = runTest {
        val protected = FakePdfPages(listOf(Pages.text()), protected = true)

        assertTrue(viewModel(protected).state.first { it.open }.protectedFromChanges)
        assertFalse(viewModel().state.first { it.open }.protectedFromChanges)
    }

    @Test
    fun `pages chosen are turned, moved together and removed, and put back`() = runTest {
        val screen = viewModel(FakePdfPages(List(4) { Pages.text(seed = it) }))
        screen.state.first { it.open }

        screen.toggle(1)
        screen.toggle(2)
        screen.turnChosen(-1)
        screen.moveChosen(-1)
        screen.moveChosen(-1)
        screen.removeChosen()

        val moved =
            listOf(PageChoice(1, 3, true), PageChoice(2, 3, true), PageChoice(0), PageChoice(3))
        assertEquals(moved, screen.state.value.pages)
        assertEquals(2, screen.state.value.kept)
        screen.putBackChosen()
        assertEquals(4, screen.state.value.kept)
    }

    @Test
    fun `the preview shows a page before and after, and the job starts as chosen`() = runTest {
        val screen = viewModel()
        screen.state.first { it.open }

        screen.showPreview()
        val first = screen.state.first { it.preview?.after != null }.preview
        screen.preview(1)
        val blank = screen.state.first { it.preview?.at == 1 && it.preview.after != null }.preview
        screen.start()

        assertEquals(0, first?.page)
        assertFalse(first?.blank == true)
        assertTrue(blank?.blank == true)
        screen.state.first { it.started }
        val job = jobs.all.first { it.isNotEmpty() }.single()
        assertEquals(List(3) { PlannedPage(it) }, job.cleanup?.pages)
        assertEquals(Fixes.forScans, job.cleanup?.fixes)
        assertEquals(BookFormat.Pdf, job.into)
    }

    @Test
    fun `blank pages are found and left out before the job, and one put back is kept`() = runTest {
        val screen = viewModel()

        val looked = screen.state.first { !it.looking && it.looked.size == 3 }

        assertTrue(looked.blank(looked.pages[1]))
        assertFalse(looked.blank(looked.pages[0]))
        assertEquals(2, looked.kept)
        assertEquals(2, looked.made)
        screen.toggle(1)
        assertTrue(screen.state.value.chosenLeftOut)
        screen.putBackChosen()
        assertEquals(3, screen.state.value.kept)
        assertEquals(3, screen.state.value.made)
        screen.start()
        screen.state.first { it.started }
        val job = jobs.all.first { it.isNotEmpty() }.single()
        assertEquals(
            listOf(PlannedPage(0), PlannedPage(1, keepBlank = true), PlannedPage(2)),
            job.cleanup?.pages,
        )
    }

    @Test
    fun `a two-page scan split counts as two pages, and its blank half as none`() = runTest {
        val spread = Pages.sideBySide(Pages.text(), Pages.blank())
        val screen = viewModel(FakePdfPages(listOf(spread, Pages.text(seed = 3))))
        screen.state.first { it.open }

        screen.setFixes(Fixes.forScans.copy(split = true))
        val looked = screen.state.first { !it.looking && it.looked.size == 2 }

        assertTrue(looked.halfBlank(looked.pages[0]))
        assertFalse(looked.blank(looked.pages[0]))
        assertEquals(2, looked.made)
        screen.toggle(0)
        screen.putBackChosen()
        assertEquals(3, screen.state.value.made)
        // Turned, a page is looked at again as it's turned now.
        screen.turnChosen(1)
        assertNull(screen.state.value.lookOf(screen.state.value.pages[0]))
        val turned = screen.state.first { !it.looking && it.lookOf(it.pages[0]) != null }
        assertEquals(1, turned.lookOf(turned.pages[0])?.pieces)
    }

    @Test
    fun `a book is split in the order the reader turns its pages, or as it says`() = runTest {
        val spread = Pages.sideBySide(Pages.text(), Pages.text(seed = 2))
        val pdf = FakePdfPages(listOf(spread))
        val asItSays = viewModel(pdf).state.first { it.open }
        val manga = viewModel(pdf, rightToLeft = true)
        val opened = manga.state.first { it.open }

        manga.setFixes(opened.fixes.copy(split = true))
        manga.start()

        assertFalse(asItSays.rightToLeft)
        assertTrue(opened.rightToLeft)
        manga.state.first { it.started }
        assertEquals(true, jobs.all.first { it.isNotEmpty() }.single().cleanup?.rightToLeft)
    }

    @Test
    fun `what was chosen comes back after Android closes kendai behind it`() = runTest {
        val saved = SavedStateHandle()
        val before = viewModel(saved = saved)
        before.state.first { it.open }
        before.setFixes(Fixes(blackAndWhite = true))
        before.toggle(2)
        before.turnChosen(1)
        before.removeChosen()

        val after = viewModel(saved = parcelled(saved)).state.first { it.open }

        assertEquals(Fixes(blackAndWhite = true), after.fixes)
        assertEquals(PageChoice(2, turns = 1, removed = true), after.pages[2])
    }

    @Test
    fun `a page the preview trips over in a way nobody foresaw says it can't be shown`() = runTest {
        val fake = FakePdfPages(listOf(Pages.text(), Pages.text(seed = 2)))
        val broken =
            object : PdfPages by fake {
                override suspend fun draw(index: Int, longest: Int?, shrunk: Boolean): DrawnPage =
                    if (index == 1) error("PDFium broke") else fake.draw(index, longest)
            }
        val screen = viewModel(broken)
        screen.state.first { it.open }

        screen.showPreview()
        screen.preview(1)

        assertTrue(screen.state.first { it.preview?.at == 1 && it.preview.failed }.open)
    }

    @Test
    fun `a book still opening when the screen goes is closed once it's open`() = runTest {
        val opening = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        val fake = FakePdfPages(listOf(Pages.text()))
        val pages =
            object : PdfPages by fake {
                override suspend fun close() {
                    closed.complete(Unit)
                }
            }
        val store = ViewModelStore()
        val factory = viewModelFactory {
            initializer {
                CleanUpViewModel(
                    book,
                    jobs,
                    openPages = { _, _ ->
                        opening.await()
                        pages
                    },
                    chosenRightToLeft = { null },
                    appScope = scope,
                    saved = SavedStateHandle(),
                    io = background,
                    compute = background,
                )
            }
        }
        ViewModelProvider(store, factory)[CleanUpViewModel::class.java]

        store.clear()
        opening.complete(Unit)

        closed.await()
    }

    /**
     * What [saved] holds, through a Parcel, as Android keeps it while kendai is closed: only what a
     * Bundle can keep.
     */
    private fun parcelled(saved: SavedStateHandle): SavedStateHandle {
        val bundle = Bundle()
        for (key in saved.keys()) {
            when (val value = saved.get<Any>(key)) {
                is String -> bundle.putString(key, value)
                is IntArray -> bundle.putIntArray(key, value)
                is Int -> bundle.putInt(key, value)
                else -> error("$key holds $value, which isn't kept")
            }
        }
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(bundle)
            parcel.setDataPosition(0)
            val restored = checkNotNull(parcel.readBundle(javaClass.classLoader))
            return SavedStateHandle(
                saved.keys().associateWith { key ->
                    when (saved.get<Any>(key)) {
                        is String -> restored.getString(key)
                        is IntArray -> restored.getIntArray(key)
                        else -> restored.getInt(key)
                    }
                }
            )
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun `a book that can't be opened says why`() = runTest {
        val locked =
            CleanUpViewModel(
                    book,
                    jobs,
                    openPages = { _, _ -> throw ConvertException(ConvertFailure.Password) },
                    chosenRightToLeft = { null },
                    appScope = scope,
                    saved = SavedStateHandle(),
                    io = background,
                    compute = background,
                )
                .also(screens::add)

        assertEquals(ConvertFailure.Password, locked.state.first { it.failure != null }.failure)
    }
}
