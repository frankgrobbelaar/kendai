package io.github.frankgrobbelaar.kendai.ui.cleanup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.FakePdfPages
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.cleanup.NewDetails
import io.github.frankgrobbelaar.kendai.cleanup.Pages
import io.github.frankgrobbelaar.kendai.cleanup.PlannedPage
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.jobs.FakeConverter
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.recognition.Language
import io.github.frankgrobbelaar.kendai.recognition.Languages
import io.github.frankgrobbelaar.kendai.ui.details.DetailsFields
import io.github.frankgrobbelaar.kendai.ui.details.DetailsFormState
import io.github.frankgrobbelaar.kendai.ui.details.PickedCover
import io.github.frankgrobbelaar.kendai.ui.details.PictureProblem
import java.io.File
import java.io.IOException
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Clean up's details: read from the book, typed, a cover chosen, and written by the job. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CleanUpDetailsTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val temporary = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs by lazy {
        Jobs(
            scope,
            temporary.newFolder("jobs"),
            FakeConverter(),
            shelf = { _, _, _, _ -> },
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
    private val screens = mutableListOf<CleanUpViewModel>()

    /** Where the screens read files: on the test's own scheduler, as Clean up's own tests do. */
    private val background = StandardTestDispatcher(main.dispatcher.scheduler)
    private val downloading = CoroutineScope(SupervisorJob() + background)

    @After
    fun stop() {
        screens.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        downloading.cancel()
    }

    private val english = Language("eng", "English", "English", size = 1, sha256 = "")

    private fun viewModel(
        file: File,
        saved: SavedStateHandle = SavedStateHandle(),
        keepPicture: (String) -> PickedCover = { PickedCover.Refused(PictureProblem.Unreadable) },
        detailsOnly: Boolean = false,
    ) =
        CleanUpViewModel(
                CleanUpBook("fingerprint", file.path, file.nameWithoutExtension, detailsOnly),
                jobs,
                Languages(
                    temporary.newFolder(),
                    downloading,
                    offered = listOf(english),
                    get = { throw IOException("Offline") },
                    io = background,
                ),
                openPages = { _, _ -> FakePdfPages(List(3) { Pages.text(seed = it) }) },
                chosenRightToLeft = { null },
                keepPicture = keepPicture,
                appScope = scope,
                saved = saved,
                io = background,
                compute = background,
            )
            .also(screens::add)

    private suspend fun CleanUpViewModel.started(): Job {
        state.first { it.started }
        return jobs.all.first { it.isNotEmpty() }.single()
    }

    @Test
    fun `an EPUB's details fill in the form, and its job writes only those changed`() = runTest {
        val file = Samples.epub(File(temporary.root, "Emma.epub"), "Emma", "Jane Austen")
        val screen = viewModel(file)
        val read = screen.state.first { it.details != null }
        assertTrue(read.detailsOnly)
        val typed = DetailsFields("Emma", "Jane Austen", "Sea stories", "2")
        assertEquals(typed, read.details?.typed)
        assertNotNull(screen.coverOf(null))

        // Nothing's changed yet, so there's nothing to write.
        screen.start()
        assertFalse(screen.state.value.started)
        screen.typeDetails(typed.copy(title = "Persuasion"))
        screen.start()

        val job = screen.started()
        assertEquals(BookFormat.Epub, job.into)
        val details = NewDetails(title = "Persuasion")
        assertEquals(Cleanup(Fixes.none, emptyList(), details = details), job.cleanup)
    }

    @Test
    fun `an EPUB's authors are all in the form, and each is written once they're changed`() =
        runTest {
            val creators =
                "<dc:creator>Terry Pratchett</dc:creator><dc:creator>Neil Gaiman</dc:creator>"
            val file =
                Samples.epub(
                    File(temporary.root, "Good Omens.epub"),
                    "Good Omens",
                    creators = creators,
                )
            val screen = viewModel(file)
            val read = checkNotNull(screen.state.first { it.details != null }.details)
            assertEquals("Terry Pratchett, Neil Gaiman", read.typed.author)

            screen.typeDetails(read.typed.copy(author = "Neil Gaiman, Terry Pratchett"))
            screen.start()

            val details = NewDetails(author = "Neil Gaiman", others = listOf("Terry Pratchett"))
            assertEquals(details, screen.started().cleanup?.details)
        }

    @Test
    fun `a PDF's details go with its fixes, once its title isn't blank`() = runTest {
        val file = File(temporary.root, "Manual.pdf").apply { writeText("A scan") }
        val screen = viewModel(file)
        val opened = screen.state.first { it.open && it.details != null }
        assertFalse(opened.detailsOnly)
        // A file that says nothing about itself is named after its file.
        val typed = checkNotNull(opened.details).typed
        assertEquals("Manual", typed.title)

        screen.typeDetails(typed.copy(title = " "))
        assertFalse(screen.state.value.detailsValid)
        screen.start()
        assertFalse(screen.state.value.started)
        screen.typeDetails(typed.copy(title = "Router manual", author = "Netgear"))
        screen.start()

        val cleanup = checkNotNull(screen.started().cleanup)
        assertEquals(NewDetails(title = "Router manual", author = "Netgear"), cleanup.details)
        assertEquals(Fixes.forScans, cleanup.fixes)
    }

    @Test
    fun `Fix the details opens a PDF for its details alone, its job keeping every page`() =
        runTest {
            val file = File(temporary.root, "Manual.pdf").apply { writeText("A scan") }
            val screen = viewModel(file, detailsOnly = true)
            val opened = screen.state.first { it.open && it.details != null }
            assertTrue(opened.detailsOnly)
            assertEquals(Fixes.none, opened.fixes)
            val typed = checkNotNull(opened.details).typed

            screen.typeDetails(typed.copy(title = "Router manual"))
            screen.start()

            val job = screen.started()
            assertEquals(BookFormat.Pdf, job.into)
            val details = NewDetails(title = "Router manual")
            assertEquals(
                Cleanup(Fixes.none, List(3) { PlannedPage(it) }, details = details, count = 3),
                job.cleanup,
            )
        }

    @Test
    fun `with every fix off and the pages as they were, the details are written unpreviewed`() =
        runTest {
            val file = File(temporary.root, "Nemo.cbz").apply { writeText("A comic") }
            val screen = viewModel(file)
            val opened = screen.state.first { it.open && it.details != null }
            val typed = checkNotNull(opened.details).typed
            screen.setFixes(Fixes.none)
            screen.typeDetails(typed.copy(title = "Dreams"))
            assertTrue(screen.state.value.writesDetailsOnly)
            // A page turned is a change to preview.
            screen.toggle(0)
            screen.turnChosen(1)
            assertFalse(screen.state.value.writesDetailsOnly)
            screen.turnChosen(-1)

            screen.start()

            val job = screen.started()
            assertEquals(BookFormat.Cbz, job.into)
            assertEquals(List(3) { PlannedPage(it) }, job.cleanup?.pages)
            assertEquals(NewDetails(title = "Dreams"), job.cleanup?.details)
        }

    @Test
    fun `a comic's cover is one of its pages, chosen on a step of its own`() = runTest {
        val file = File(temporary.root, "Nemo.cbz").apply { writeText("A comic") }
        val screen = viewModel(file)
        screen.state.first { it.open && it.details != null }

        screen.showCover()
        assertEquals(CleanUpStep.Cover, screen.state.value.step)
        screen.chooseCover(2)
        val chosen = screen.state.value
        assertEquals(CleanUpStep.Fixes, chosen.step)
        assertEquals(NewCover.Page(2), chosen.details?.cover)
        screen.start()

        val job = screen.started()
        assertEquals(BookFormat.Cbz, job.into)
        assertEquals(NewDetails(cover = NewCover.Page(2)), job.cleanup?.details)
    }

    @Test
    fun `what's typed and the picture picked come back after Android closes kendai`() = runTest {
        val file = Samples.fb2(File(temporary.root, "Valley.fb2"))
        val picture = temporary.newFile("cover.png").apply { writeBytes(Samples.PNG) }
        val saved = SavedStateHandle()
        val before = viewModel(file, saved, keepPicture = { PickedCover.Kept(picture) })
        val typed = checkNotNull(before.state.first { it.details != null }.details).typed
        before.typeDetails(typed.copy(author = "A. C. Doyle"))
        before.pickCover("content://media/picked")
        val picked = before.state.first { it.details?.cover != null }
        assertNotNull(before.coverOf(picked.details?.cover))

        val after = viewModel(file, parcelled(saved)).state.first { it.details != null }

        assertEquals(typed.copy(author = "A. C. Doyle"), after.details?.typed)
        assertEquals(NewCover.Picture(picture.path), after.details?.cover)
    }

    @Test
    fun `a picture that can't be read says so, and the cover stays as it was`() = runTest {
        val file = Samples.epub(File(temporary.root, "Emma.epub"), "Emma", "Jane Austen")
        val screen = viewModel(file, keepPicture = { throw IOException("Gone") })
        screen.state.first { it.details != null }

        screen.pickCover("content://media/gone")

        val refused = { form: DetailsFormState? -> form?.refused == PictureProblem.Unreadable }
        val form = checkNotNull(screen.state.first { refused(it.details) }.details)
        assertEquals(null, form.cover)
        screen.keepCover()
        assertNull(checkNotNull(screen.state.value.details).refused)
    }
}
