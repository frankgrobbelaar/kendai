package io.github.frankgrobbelaar.kendai

import androidx.core.content.FileProvider
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.OfflineWebViews
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.books.OpenPdfs
import io.github.frankgrobbelaar.kendai.convert.BookConverter
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.Edits
import io.github.frankgrobbelaar.kendai.library.FolderSuggestions
import io.github.frankgrobbelaar.kendai.library.Groups
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.ReadingData
import io.github.frankgrobbelaar.kendai.recognition.Languages
import io.github.frankgrobbelaar.kendai.servers.ReversingCipher
import io.github.frankgrobbelaar.kendai.servers.ServerCheck
import io.github.frankgrobbelaar.kendai.servers.ServerShares
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.sync.DeviceKind
import io.github.frankgrobbelaar.kendai.sync.Sync
import io.github.frankgrobbelaar.kendai.sync.SyncSettings
import io.github.frankgrobbelaar.kendai.sync.UserDevice
import io.github.frankgrobbelaar.kendai.updates.Updates
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/**
 * Kendai for Robolectric: settings, the library and servers in memory, a device that's an empty
 * temporary folder at [root], All files access as [granted] says, and a screen that isn't e-ink.
 */
class TestKendaiApplication : KendaiApplication() {
    /** The top of the device's storage: a new temporary folder for each test. */
    val root: String by lazy {
        Files.createTempDirectory("kendai-device").invariantSeparatorsPathString
    }

    /** The files on every server added, in memory: none is ever really reached in tests. */
    val serverFiles = FakeServer()

    override val container: AppContainer by lazy {
        val database =
            Room.inMemoryDatabaseBuilder(this, LibraryDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        val scope = CoroutineScope(SupervisorJob())
        val settings = KendaiSettings(MemoryStore())
        val servers =
            Servers(ServerStore(MemoryStore()), StoredSecrets(MemoryStore(), ReversingCipher()))
        val locations =
            Locations(
                device = DeviceFileSystem(),
                serverOf = servers::find,
                connect = { serverFiles },
            )
        val offline = FetchedBooks(File(filesDir, "offline"), locations, allocate = { _, _ -> })
        val covers = Covers(File(root, ".covers"))
        val openBooks = OpenBooks()
        AppContainer(
            scope = scope,
            settings = settings,
            einkScreen = false,
            storageAccess = { granted },
            library =
                Library(
                    dao = database.library(),
                    files = locations,
                    covers = covers,
                    scope = scope,
                    storageRoot = root,
                    keptOffline = { offline.fingerprints.value },
                    freeOffline = offline::remove,
                ),
            groups = Groups(database.groups()),
            states = BookStates(database.states()),
            edits = Edits(database.edits(), covers),
            suggestions = FolderSuggestions(DeviceFileSystem(), root),
            opener = BookOpener(this),
            guides = Guides(File(cacheDir, "guides")),
            places = Places(database.places()),
            marks = Marks(database.marks()),
            readingData = ReadingData(database.readingData(), openBooks),
            version = VERSION,
            // GitHub is never asked in tests.
            updates =
                Updates(VERSION, cacheDir, settings, scope, get = { throw IOException("offline") }),
            languages =
                Languages(
                    File(filesDir, "tesseract"),
                    scope,
                    get = { throw IOException("offline") },
                ),
            webViews = OfflineWebViews {},
            jobs =
                Jobs(
                    scope = scope,
                    folder = File(filesDir, "jobs"),
                    converter = BookConverter(),
                    shelf = { _, _, _, _ -> },
                    offline = offline,
                ),
            readAloud = ReadAloud(this, settings, scope),
            openPdfs = OpenPdfs(),
            openBooks = openBooks,
            locations = locations,
            fetched = FetchedBooks(File(cacheDir, "fetched"), locations, allocate = { _, _ -> }),
            offline = offline,
            servers = servers,
            // No server is ever reached in tests: every one works, and has no other shares.
            serverCheck = ServerCheck { _, _ -> },
            serverShares = ServerShares { _, _ -> emptyList() },
            sync =
                Sync(
                    SyncSettings(MemoryStore()),
                    database,
                    locations,
                    thisDevice = { UserDevice("Galaxy S24", DeviceKind.Phone) },
                    scope,
                ),
        )
    }

    override fun onCreate() {
        forgetFileProviderPaths()
        super.onCreate()
    }

    companion object {
        @Volatile var granted = true
        const val VERSION = "0.1.0"
    }
}

/**
 * Forgets the folders FileProvider links to files in, as a new process starts without them. It
 * reads them into a static map, `sCache`, from the context of the first to ask, and Robolectric
 * gives each test new folders but keeps statics for all the tests in a sandbox: after one test
 * makes a link, a later one's files lie outside the folders kept, and its links fail with "Failed
 * to find configured root".
 */
private fun forgetFileProviderPaths() {
    val paths =
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null)
            as MutableMap<*, *>
    // FileProvider reads and fills the map holding its lock.
    synchronized(paths) { paths.clear() }
}
