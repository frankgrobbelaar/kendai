package io.github.frankgrobbelaar.kendai.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat.Epub
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.CopyEntity
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.Edits
import io.github.frankgrobbelaar.kendai.library.FolderEntity
import io.github.frankgrobbelaar.kendai.library.Groups
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.ReadingData
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.KSerializer
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RuntimeEnvironment

/** The folder devices sync through. */
internal const val FOLDER = "/Books"

internal const val MOBY = "0000000000000000000000000000000a"
internal const val TYPEE = "0000000000000000000000000000000b"
internal const val OMOO = "0000000000000000000000000000000c"

/** A day, in milliseconds. */
internal const val DAY = 24L * 60 * 60 * 1000

/** A megabyte. */
internal const val MB = 1024 * 1024

/**
 * Devices, each with its own database and clock, syncing through [FOLDER] on one pretend [server],
 * unless a device is given its own way there. Closed after each test.
 */
internal class SyncDevices : Closeable {
    val server = FakeServer().apply { folder(FOLDER) }
    private val devices = mutableListOf<SyncDevice>()
    private val covers = Files.createTempDirectory("covers").toFile()

    /**
     * A device with the sync id [id], syncing in [scope] through [files], its settings in [store].
     */
    fun device(
        scope: TestScope,
        id: String,
        files: FileSystem = server,
        store: DataStore<Preferences> = MemoryStore(),
    ): SyncDevice = SyncDevice(id, scope, files, File(covers, id), store).also { devices += it }

    /** The files in the kendai folder, by name, but the devices' file, which every sync keeps. */
    fun filesThere(): Set<String> = allThere().filterNot { it.startsWith("$DEVICES.") }.toSet()

    /** What the one devices' file in the kendai folder holds. */
    fun devicesThere(): DevicesFile {
        val name = allThere().single { it.startsWith("$DEVICES.") }
        val bytes = server.bytesOf("$FOLDER/kendai/$name")!!
        return (readOf(DevicesFile.serializer(), CountingSource(bytes)) as Read.Fine).file
    }

    private fun allThere() =
        server.paths
            .filter { it.startsWith("$FOLDER/kendai/") }
            .map { it.removePrefix("$FOLDER/kendai/") }

    /** Puts [file] in the kendai folder as the file of [key], as another device would. */
    fun <T> put(key: String, serializer: KSerializer<T>, file: T): String {
        val name = syncNameOf(key, measureOf(serializer, file).hash)
        return "$FOLDER/kendai/$name".also { server.put(it, bytesOf(serializer, file)) }
    }

    /** What the one file of [key] in the kendai folder holds. */
    fun bookThere(key: String = MOBY): BookFile {
        val name = filesThere().single { it.startsWith(key) }
        val bytes = server.bytesOf("$FOLDER/kendai/$name")!!
        return (readOf(BookFile.serializer(), CountingSource(bytes)) as Read.Fine).file
    }

    override fun close() {
        devices.forEach { it.database.close() }
        covers.deleteRecursively()
    }
}

/**
 * A device with the sync id [id], its own database and clock, keeping covers in [covers], syncing
 * in [scope] through the folder on [files], its settings in [store].
 */
internal class SyncDevice(
    val id: String,
    scope: TestScope,
    files: FileSystem,
    covers: File,
    store: DataStore<Preferences>,
) {
    var now = 1_000L

    /** The books open on this device, which its syncs take first. */
    var open = emptySet<String>()

    /** Whether kendai's in front on this device, where a sync that stopped is tried again. */
    val inFront = MutableStateFlow(true)

    /** What this device is called and what kind it is, as it says of itself. */
    var named = UserDevice("The $id", DeviceKind.Phone)
    private var ids = 0
    private val clock = { now }
    val database =
        Room.inMemoryDatabaseBuilder(
                RuntimeEnvironment.getApplication(),
                LibraryDatabase::class.java,
            )
            .allowMainThreadQueries()
            .build()
    val places = Places(database.places(), clock = clock)
    val marks = Marks(database.marks(), clock = clock, newId = { "$id-${++ids}" })
    val states = BookStates(database.states(), clock = clock)
    val edits = Edits(database.edits(), Covers(covers), clock = clock)
    val groups = Groups(database.groups(), newId = { "$id-${++ids}" }, clock = clock)
    val readingData = ReadingData(database.readingData(), OpenBooks(), clock = clock)
    val sync =
        Sync(
            SyncSettings(store, newId = { id }),
            database,
            files,
            thisDevice = { named },
            scope.backgroundScope,
            io = StandardTestDispatcher(scope.testScheduler),
            clock = clock,
            openBooks = { open },
            inFront = inFront,
        )

    suspend fun syncs() {
        if (sync.state.first().folder == null) sync.syncThrough(FOLDER)
        sync.syncSoon().await()
    }

    suspend fun bookmarks(book: String = MOBY) =
        database.marks().bookmarkList(book).map { it.excerpt }.sorted()

    suspend fun highlights(book: String = MOBY) =
        database.marks().highlightList(book).filterNot { it.removed }.map { it.note }

    suspend fun status(book: String) =
        database.syncedBooks().statuses(listOf(book)).singleOrNull()?.status

    suspend fun favourite(book: String) =
        database.syncedBooks().favourites(listOf(book)).isNotEmpty()

    suspend fun hidden(book: String) = database.syncedBooks().hidden(listOf(book)).isNotEmpty()

    suspend fun edit(book: String) = database.edits().editsOf(listOf(book)).singleOrNull()

    suspend fun groupNames() = database.groups().groups().first().map { it.name }.sorted()

    suspend fun groupOf(name: String) =
        database.groups().groups().first().single { it.name == name }

    /** Which books are in which groups, by the groups' names. */
    suspend fun members(): List<Pair<String, String>> {
        val names = database.groups().groups().first().associate { it.id to it.name }
        return database.groups().members().first().map {
            names.getValue(it.groupId) to it.fingerprint
        }
    }

    /** Where the other devices left [book], by their ids. */
    suspend fun othersPlaces(book: String = MOBY) =
        database.syncedBooks().devicePlaces(listOf(book)).associate { it.device to it.progression }

    /** Puts the book [fingerprint] called [title] in the library, with a file in its folder. */
    suspend fun shelve(fingerprint: String, title: String = "Moby-Dick") {
        val library = database.library()
        library.changeFolders(gone = emptyList(), added = listOf(FolderEntity(FOLDER, 1)))
        library.putBook(
            BookEntity(
                fingerprint,
                title,
                "",
                "",
                null,
                Epub,
                BookKind.Book,
                1,
                1,
                false,
                "",
            ),
            authors = emptyList(),
        )
        library.putCopy(CopyEntity("$FOLDER/$title.epub", fingerprint, FOLDER, 1, 1))
    }

    /** How far through the library says [book] is, and when it was read so far. */
    suspend fun shown(book: String = MOBY): Pair<Double?, Long?> {
        val shown = database.library().books().first().single { it.book.fingerprint == book }
        return shown.progression to shown.readAt
    }
}

/** A place [through] a book, in its first chapter. */
internal fun at(through: Double) =
    Locator(
        href = Url("OEBPS/ch1.xhtml")!!,
        mediaType = MediaType.XHTML,
        locations = Locator.Locations(progression = through, totalProgression = through),
    )

/** [file] as sync writes it. */
internal fun <T> bytesOf(serializer: KSerializer<T>, file: T): ByteArray =
    ByteArrayOutputStream().also { writeTo(it, serializer, file) }.toByteArray()

/** The file of [MOBY] holding [bookmarks] alone. */
internal fun bookFile(vararg bookmarks: SyncedBookmark) =
    BookFile(SYNC_VERSION, MOBY, bookmarks = bookmarks.sortedBy { it.id })
