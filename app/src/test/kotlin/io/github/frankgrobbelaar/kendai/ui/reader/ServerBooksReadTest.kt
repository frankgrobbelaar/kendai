package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.activity.ComponentActivity
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.TestKendaiApplication
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import io.github.frankgrobbelaar.kendai.convert.PdfLine
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.reader.guide.GuideUiState
import io.github.frankgrobbelaar.kendai.ui.reader.guide.GuideViewModel
import io.github.frankgrobbelaar.kendai.ui.reader.pages.PagesUiState
import io.github.frankgrobbelaar.kendai.ui.reader.pages.PagesViewModel
import java.io.File
import kotlin.reflect.KClass
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A book on a server, of every kind, opens in its own reader from its copy, known by the library's
 * fingerprint, as the reader's route opens it.
 */
@RunWith(RobolectricTestRunner::class)
class ServerBooksReadTest {
    // The readers' coroutines take turns on the test's thread, as on a device's main thread.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val work = mutableListOf<Job>()
    private var opened = 0

    @Before
    fun addServer() = runBlocking {
        app.container.servers.save(
            Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas.lan", port = 445),
            Secret(),
        )
    }

    /** Runs a test whose readers are left at its end, as the screen leaves them. */
    private fun readTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            activity.viewModelStore.clear()
            work.joinAll()
        }
    }

    /** The view model [factory] makes, held as the reader's screen holds it. */
    private fun <T : ViewModel> open(factory: ViewModelProvider.Factory, kind: KClass<T>): T =
        ViewModelProvider.create(
                activity.viewModelStore,
                factory,
                activity.defaultViewModelCreationExtras,
            )["reader ${++opened}", kind]
            .also { work += it.viewModelScope.coroutineContext.job }

    /** Puts [file] on the NAS at [path], and fetches it as opening it there does: its copy. */
    private suspend fun fetched(file: File, path: String): ReadBook {
        app.serverFiles.put(path, file.readBytes())
        val book = ReadBook(Fingerprint.of(file), "server:nas$path", "From NAS")
        val opening = open(ServerBookViewModel.factory(book), ServerBookViewModel::class)
        val ready = opening.state.first { it !is ServerBookUiState.Fetching }
        val copy = (ready as ServerBookUiState.Ready).book
        assertEquals(book.fingerprint, copy.fingerprint)
        assertEquals(book.title, copy.title)
        assertEquals(book.name, copy.name)
        assertArrayEquals(file.readBytes(), File(copy.path).readBytes())
        return copy
    }

    @Test
    fun `an EPUB on a server opens in the EPUB reader`() = readTest {
        val copy = fetched(Samples.epub(folder.newFile("Moby-Dick.epub")), "/Books/Moby-Dick.epub")

        val reader = open(ReaderViewModel.factory(copy), ReaderViewModel::class)

        val reading = reader.state.first { it !is ReaderUiState.Opening }
        assertEquals("From NAS", (reading as ReaderUiState.Reading).title)
    }

    @Test
    fun `a comic on a server opens in the page reader`() = readTest {
        val copy =
            fetched(Samples.cbz(folder.newFile("Little Nemo.cbz")), "/Comics/Little Nemo.cbz")

        val reader = open(PagesViewModel.factory(copy), PagesViewModel::class)

        val reading = reader.state.first { it !is PagesUiState.Opening } as PagesUiState.Reading
        assertEquals("From NAS", reading.title)
    }

    @Test
    fun `a PDF on a server opens in the page reader, from its copy`() = readTest {
        val pdf = Samples.text(folder.newFile("Router manual.pdf"), "%PDF-1.7\n")
        val copy = fetched(pdf, "/Manuals/Router manual.pdf")
        val asked = mutableListOf<String>()
        // PDFium doesn't run on the JVM: the PDF it would open is pretend.
        val scope = this
        val factory = viewModelFactory {
            initializer {
                PagesViewModel(
                    book = copy,
                    application = app,
                    openPages = { path, _, _, _ ->
                        asked += path
                        Opening.Ready(FakePdf(listOf(emptyList<PdfLine>())))
                    },
                    places = app.container.places,
                    marks = app.container.marks,
                    settings = app.container.settings,
                    einkScreen = false,
                    appScope = scope,
                    readAloud = app.container.readAloud,
                    savedState = SavedStateHandle(),
                    compute = StandardTestDispatcher(testScheduler),
                )
            }
        }

        val reader = open(factory, PagesViewModel::class)

        reader.state.first { it is PagesUiState.Reading }
        assertEquals(listOf(copy.path), asked)
    }

    @Test
    fun `a guide on a server opens in the guide reader`() = readTest {
        val guide =
            SampleGuides.write(folder.newFile("Starfall walkthrough.txt"), SampleGuides.starfall())
        val copy = fetched(guide, "/Guides/Starfall walkthrough.txt")

        val reader = open(GuideViewModel.factory(copy), GuideViewModel::class)

        val reading = reader.state.first { it !is GuideUiState.Opening }
        assertEquals("Starfall walkthrough", (reading as GuideUiState.Reading).title)
    }
}
