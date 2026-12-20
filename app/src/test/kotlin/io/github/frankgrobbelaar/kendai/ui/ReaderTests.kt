package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.OfflineWebViews
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.sync.Elsewhere
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderUiState
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderViewModel
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.readium.r2.shared.publication.Locator
import org.robolectric.RuntimeEnvironment

/**
 * What a test of the reader of reflowed books opens them with: a library in memory, settings, and
 * readers that save in the test's own scope and are all left at its end ([readingTest]).
 */
open class ReaderTests {
    // The reader's coroutines take turns on the test's thread, as they do on a device's main
    // thread. Unconfined, they'd carry on in whichever thread woke them, the database's or the
    // book's, and what they keep could be kept after the test had looked.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    protected lateinit var database: LibraryDatabase
    protected lateinit var places: Places
    protected lateinit var marks: Marks
    protected val settings = KendaiSettings(MemoryStore())
    protected val readers = Readers()
    private var opened = 0

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        places = Places(database.places())
        marks = Marks(database.marks())
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    /**
     * Runs a test whose readers are all left at its end, as the screen leaves them, so they save
     * their place and close their book before the test is over.
     */
    protected fun readingTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            readers.leave()
        }
    }

    /**
     * A reader of [file], saving in the test's own scope, which the test waits for, and keeping
     * what it keeps while Android stops kendai in [savedState].
     */
    protected fun TestScope.reader(
        file: File,
        savedState: SavedStateHandle = SavedStateHandle(),
        title: String = "",
        elsewhere: Flow<Elsewhere?> = flowOf(null),
        now: () -> Long = { 0L },
        asBook: Boolean = false,
    ): ReaderViewModel {
        val factory = viewModelFactory {
            initializer {
                ReaderViewModel(
                    application = RuntimeEnvironment.getApplication(),
                    book =
                        ReadBook(
                            fingerprint = "fingerprint",
                            path = file.invariantSeparatorsPath,
                            title = title,
                            asBook = asBook,
                        ),
                    opener = BookOpener(RuntimeEnvironment.getApplication()),
                    places = places,
                    marks = marks,
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
                    // Robolectric has no WebView to take offline.
                    webViews = OfflineWebViews {},
                    readAloud =
                        ReadAloud(RuntimeEnvironment.getApplication(), settings, this@reader),
                    savedState = savedState,
                    elsewhere = { elsewhere },
                    now = now,
                )
            }
        }
        return readers.open("reader ${++opened}", factory, ReaderViewModel::class)
    }

    protected suspend fun ReaderViewModel.reading() =
        state.first { it !is ReaderUiState.Opening } as ReaderUiState.Reading

    /** This place, on page [page] of the book. */
    protected fun Locator.onPage(page: Int) = copy(locations = locations.copy(position = page))

    protected fun reading(reader: ReaderViewModel) = reader.state.value as ReaderUiState.Reading

    /** This place, moved to [progression] of the way through the book. */
    protected fun Locator.at(progression: Double) =
        copy(locations = locations.copy(totalProgression = progression))
}
