package io.github.frankgrobbelaar.kendai.ui.cleanup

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
import io.github.frankgrobbelaar.kendai.recognition.Language
import io.github.frankgrobbelaar.kendai.recognition.LanguageState
import io.github.frankgrobbelaar.kendai.recognition.Languages
import io.github.frankgrobbelaar.kendai.ui.details.PickedCover
import io.github.frankgrobbelaar.kendai.ui.details.PictureProblem
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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

    /** Where languages are found and downloaded: on the test's scheduler too. */
    private val downloading = CoroutineScope(SupervisorJob() + background)

    @After
    fun stop() {
        screens.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        downloading.cancel()
    }

    /** English, its model a few made-up bytes. */
    private val model = "An English model".toByteArray()
    private val english =
        Language(
            code = "eng",
            name = "English",
            ownName = "English",
            size = model.size.toLong(),
            sha256 = MessageDigest.getInstance("SHA-256").digest(model).toHexString(),
        )

    /** Japanese, its model the same made-up bytes as English's. */
    private val japanese = english.copy(code = "jpn", name = "Japanese", ownName = "日本語")

    /**
     * Kendai's languages, offering English alone unless it's [offered] others, each [installed] or
     * not, which GitHub sends [as].
     */
    private fun languages(
        installed: Boolean = false,
        `as`: ByteArray? = model,
        offered: List<Language> = listOf(english),
    ): Languages {
        val folder = temporary.newFolder()
        if (installed) {
            File(folder, "tessdata").mkdirs()
            offered.forEach { File(folder, "tessdata/${it.code}.traineddata").writeBytes(model) }
        }
        return Languages(
            folder,
            downloading,
            offered = offered,
            get = { (`as` ?: throw IOException("Offline")).inputStream() },
            io = background,
        )
    }

    private fun viewModel(
        pages: PageSource = scan,
        saved: SavedStateHandle = SavedStateHandle(),
        rightToLeft: Boolean? = null,
        languages: Languages = languages(),
        suggested: Language = english,
        leftOut: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet()),
    ) =
        CleanUpViewModel(
                book,
                jobs,
                languages,
                openPages = { _, _ -> pages },
                chosenRightToLeft = { rightToLeft },
                keepPicture = { PickedCover.Refused(PictureProblem.Unreadable) },
                appScope = scope,
                saved = saved,
                leftOut = leftOut,
                keepLeftOut = { leftOut.value = it },
                suggested = suggested,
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
    fun `a scan's text is recognised in the languages installed, but a PDF with text's isn't`() =
        runTest {
            val screen = viewModel(languages = languages(installed = true))
            val opened = screen.state.first { it.open && it.recognition.ready }
            val withText =
                viewModel(
                    FakePdfPages(listOf(Pages.text()), text = true),
                    languages = languages(installed = true),
                )

            assertTrue(opened.recognisable)
            assertEquals(Fixes.forScans.copy(recognise = true), opened.fixes)
            assertEquals(listOf(english), opened.recognition.installed)
            assertFalse(withText.state.first { it.open }.recognisable)
            assertEquals(Fixes.forText, withText.state.value.fixes)
            screen.start()
            screen.state.first { it.started }
            val job = jobs.all.first { it.isNotEmpty() }.single()
            assertEquals(listOf("eng"), job.cleanup?.languages)
            assertTrue(job.cleanup?.fixes?.recognise == true)
        }

    @Test
    fun `with no language, Recognise text offers one, and the job waits until it's downloaded`() =
        runTest {
            val screen = viewModel()
            val opened = screen.state.first { it.open && it.recognition.offers != null }
            assertFalse(opened.fixes.recognise)
            assertEquals(english, opened.recognition.offers)

            screen.recognise(true)
            assertTrue(screen.state.value.recognition.asking)
            assertFalse(screen.state.value.fixes.recognise)
            screen.downloadLanguage()

            val downloading = screen.state.value
            assertFalse(downloading.recognition.asking)
            assertTrue(downloading.fixes.recognise)
            assertTrue(downloading.recognition.downloading)
            assertTrue(downloading.waitsForLanguage)
            screen.start()
            assertFalse(screen.state.value.started)
            val installed = screen.state.first { it.recognition.ready }
            assertFalse(installed.waitsForLanguage)
            assertTrue(installed.fixes.recognise)
            screen.start()
            screen.state.first { it.started }
            assertEquals(listOf("eng"), jobs.all.value.single().cleanup?.languages)
        }

    @Test
    fun `the device's language, installed, is the first a scan's text is recognised in`() =
        runTest {
            val both = languages(installed = true, offered = listOf(english, japanese))
            val screen = viewModel(languages = both, suggested = japanese)
            val opened = screen.state.first { it.open && it.recognition.ready }

            // Listed by Recognise text in the order it reads in them.
            assertEquals(listOf(japanese, english), opened.recognition.installed)
            screen.start()
            screen.state.first { it.started }

            // Tesseract's main language, which it lays the page out in, as it's the first.
            assertEquals(listOf("jpn", "eng"), jobs.all.value.single().cleanup?.languages)
        }

    @Test
    fun `a scan's own language, installed, comes before the device's`() = runTest {
        val both = languages(installed = true, offered = listOf(english, japanese))
        val inJapanese = FakePdfPages(List(3) { Pages.text(seed = it) }, lang = "ja-JP")
        val screen = viewModel(inJapanese, languages = both, suggested = english)
        val opened = screen.state.first { it.open && it.recognition.ready }

        assertEquals(listOf(japanese, english), opened.recognition.installed)
        screen.start()
        screen.state.first { it.started }

        assertEquals(listOf("jpn", "eng"), jobs.all.value.single().cleanup?.languages)
    }

    @Test
    fun `with no language, Recognise text offers the one a scan says it's in`() = runTest {
        val inJapanese = FakePdfPages(List(3) { Pages.text(seed = it) }, lang = "ja")
        val screen =
            viewModel(inJapanese, languages = languages(offered = listOf(english, japanese)))

        val opened = screen.state.first { it.open }

        assertEquals(japanese, opened.recognition.offers)
    }

    @Test
    fun `languages left out aren't read in, by this job or the next, but one always is`() =
        runTest {
            val both = languages(installed = true, offered = listOf(english, japanese))
            val leftOut = MutableStateFlow(emptySet<String>())
            val screen = viewModel(languages = both, suggested = japanese, leftOut = leftOut)
            screen.state.first { it.open && it.recognition.ready }

            screen.leaveOutLanguages(setOf("jpn"))
            assertEquals(listOf(english), screen.state.value.recognition.reads)
            // Not in none.
            screen.leaveOutLanguages(setOf("jpn", "eng"))
            assertEquals(listOf(english), screen.state.value.recognition.reads)
            screen.start()
            screen.state.first { it.started }

            assertEquals(listOf("eng"), jobs.all.value.single().cleanup?.languages)
            assertEquals(setOf("jpn"), leftOut.first { it.isNotEmpty() })
            val next = viewModel(languages = both, suggested = japanese, leftOut = leftOut)
            val opened = next.state.first { it.open && it.recognition.ready }
            assertEquals(listOf(english), opened.recognition.reads)
        }

    @Test
    fun `turning Recognise text off cancels the download it asked for, but not another's`() =
        runTest {
            val languages = languages()
            val screen = viewModel(languages = languages)
            screen.state.first { it.open && it.recognition.offers != null }
            screen.recognise(true)
            screen.downloadLanguage()
            assertTrue(languages.states.value?.get("eng") is LanguageState.Downloading)

            screen.recognise(false)

            assertEquals(LanguageState.Available, languages.states.value?.get("eng"))
            // One asked for in Settings goes on.
            languages.download("eng")
            screen.recognise(true)
            screen.recognise(false)
            assertTrue(languages.states.value?.get("eng") is LanguageState.Downloading)
        }

    @Test
    fun `a download Recognise text asked for that failed is no longer its to cancel`() = runTest {
        val languages = languages(`as` = null)
        val screen = viewModel(languages = languages)
        screen.state.first { it.open && it.recognition.offers != null }
        screen.recognise(true)
        screen.downloadLanguage()
        screen.state.first { it.recognition.stands == LanguageState.Failed }

        // Asked for again in Settings, and on its way till the test's scheduler runs.
        languages.download("eng")
        screen.recognise(true)
        screen.recognise(false)

        assertTrue(languages.states.value?.get("eng") is LanguageState.Downloading)
    }

    @Test
    fun `a language that doesn't download turns Recognise text off again, saying so`() = runTest {
        val screen = viewModel(languages = languages(`as` = null))
        screen.state.first { it.open && it.recognition.offers != null }

        screen.recognise(true)
        screen.downloadLanguage()
        val failed = screen.state.first { it.recognition.stands == LanguageState.Failed }

        assertFalse(failed.fixes.recognise)
        assertFalse(failed.waitsForLanguage)
        assertTrue(failed.recognition.lost)
        // Off, it's off, with no language asked for.
        screen.recognise(false)
        assertFalse(screen.state.value.recognition.asking)
        assertFalse(screen.state.value.recognition.lost)
    }

    @Test
    fun `Recognise text, its download lost as Android closed kendai, is turned off, saying so`() =
        runTest {
            val saved = SavedStateHandle()
            val before = viewModel(saved = saved, languages = languages(installed = true))
            before.state.first { it.open && it.recognition.ready }
            before.recognise(true)

            val after = viewModel(saved = parcelled(saved)).state.first { it.open }

            assertFalse(after.fixes.recognise)
            assertFalse(after.waitsForLanguage)
            assertTrue(after.recognition.lost)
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
                override suspend fun draw(
                    index: Int,
                    longest: Int?,
                    shrunk: Boolean,
                    annotations: Boolean,
                ): DrawnPage = if (index == 1) error("PDFium broke") else fake.draw(index, longest)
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
                    languages(),
                    openPages = { _, _ ->
                        opening.await()
                        pages
                    },
                    chosenRightToLeft = { null },
                    keepPicture = { PickedCover.Refused(PictureProblem.Unreadable) },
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

    @Test
    fun `a book that can't be opened says why`() = runTest {
        val locked =
            CleanUpViewModel(
                    book,
                    jobs,
                    languages(),
                    openPages = { _, _ -> throw ConvertException(ConvertFailure.Password) },
                    chosenRightToLeft = { null },
                    keepPicture = { PickedCover.Refused(PictureProblem.Unreadable) },
                    appScope = scope,
                    saved = SavedStateHandle(),
                    io = background,
                    compute = background,
                )
                .also(screens::add)

        assertEquals(ConvertFailure.Password, locked.state.first { it.failure != null }.failure)
    }
}
