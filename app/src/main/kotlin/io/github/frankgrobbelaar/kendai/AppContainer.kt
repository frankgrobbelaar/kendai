package io.github.frankgrobbelaar.kendai

import android.app.ActivityManager
import android.app.Application
import android.os.storage.StorageManager
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.OfflineWebViews
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.books.OpenPdfs
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.WordMoves
import io.github.frankgrobbelaar.kendai.cleanup.BookCleaner
import io.github.frankgrobbelaar.kendai.cleanup.mostPixelsFor
import io.github.frankgrobbelaar.kendai.convert.BookConverter
import io.github.frankgrobbelaar.kendai.convert.PdfiumLocks
import io.github.frankgrobbelaar.kendai.convert.samePages
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.DeviceStorageAccess
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.SftpFileSystem
import io.github.frankgrobbelaar.kendai.files.SmbFileSystem
import io.github.frankgrobbelaar.kendai.files.StorageAccess
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.jobs.FileShelf
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.JobService
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.jobs.SavedBook
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.Edits
import io.github.frankgrobbelaar.kendai.library.FolderSuggestions
import io.github.frankgrobbelaar.kendai.library.Groups
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PlaceMove
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.ReadingData
import io.github.frankgrobbelaar.kendai.places.asBookKeyOf
import io.github.frankgrobbelaar.kendai.recognition.Languages
import io.github.frankgrobbelaar.kendai.recognition.TesseractRecogniser
import io.github.frankgrobbelaar.kendai.servers.LiveServerCheck
import io.github.frankgrobbelaar.kendai.servers.LiveServerShares
import io.github.frankgrobbelaar.kendai.servers.Secrets
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.ServerCheck
import io.github.frankgrobbelaar.kendai.servers.ServerShares
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.sync.Sync
import io.github.frankgrobbelaar.kendai.sync.SyncMoments
import io.github.frankgrobbelaar.kendai.sync.SyncSettings
import io.github.frankgrobbelaar.kendai.sync.thisDevice
import io.github.frankgrobbelaar.kendai.ui.library.Converting
import io.github.frankgrobbelaar.kendai.updates.Updates
import java.io.File
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** Kendai's long-lived parts, made once for the process and handed to what needs them. */
class AppContainer(
    /** Work that outlives any one screen, such as looking for books or saving a place. */
    val scope: CoroutineScope,
    val settings: KendaiSettings,
    /** Whether the screen is e-ink, which turns e-ink mode on unless Settings says otherwise. */
    val einkScreen: Boolean,
    val storageAccess: StorageAccess,
    val library: Library,
    /** The user's own groups of books. */
    val groups: Groups,
    /** The books' statuses marked by hand, the favourites, and the books and folders hidden. */
    val states: BookStates,
    /** The details the user edited in kendai, and the covers kept for them. */
    val edits: Edits,
    val suggestions: FolderSuggestions,
    val opener: BookOpener,
    /** Opens plain-text guides, for the guide reader, and for the opener to read one as a book. */
    val guides: Guides,
    val places: Places,
    /** The reader's bookmarks in each book. */
    val marks: Marks,
    /** What reading has left of each book, for the library's actions to export or forget. */
    val readingData: ReadingData,
    /** The version installed, such as 0.1.0. */
    val version: String,
    val updates: Updates,
    /** The languages Clean up reads text in, downloaded when asked. */
    val languages: Languages,
    val webViews: OfflineWebViews,
    /** Converting books, one job at a time. */
    val jobs: Jobs,
    /** Reading a book aloud, one at a time. */
    val readAloud: ReadAloud,
    /** The PDFs open in the page reader, which the library's look at a server's PDFs waits for. */
    val openPdfs: OpenPdfs,
    /** The books open in the reader, whose places a job made to take one's waits for. */
    val openBooks: OpenBooks,
    /** The device's files and every server's, by location. */
    val locations: FileSystem,
    /** The books on servers fetched to be read, kept for a while. */
    val fetched: FetchedBooks,
    /** The books on servers kept offline, until their room is freed again. */
    val offline: FetchedBooks,
    /** The SMB and SFTP servers added, with their passwords and keys. */
    val servers: Servers,
    /** Checks a server's details work before it's saved. */
    val serverCheck: ServerCheck,
    /** The shares an SMB server has, for when the one asked for isn't there. */
    val serverShares: ServerShares,
    /** Keeping this device in step with the user's others, through a folder on a server. */
    val sync: Sync,
    /** Whether kendai's in front, as its screen starts and stops. */
    val front: Front = Front(),
) {
    /**
     * When kendai syncs of its own accord: as books open and close, as places settle, and as kendai
     * comes back with a book open.
     */
    val syncMoments =
        SyncMoments(
            syncSoon = { sync.syncSoon() },
            syncsStarted = { sync.started },
            open = openBooks.open.map { it.keys },
            placesKept = places.kept,
            inFront = front::shown,
            scope = scope,
            readingAloud = readAloud.playing,
            cameBack = front.cameBack,
        )

    /**
     * Starts conversions, asking first for the passwords of PDFs locked with one: kendai's, so a
     * conversion asking for one outlives the library's screen. On the main thread, as the library
     * uses it.
     */
    val converting = Converting(scope + Dispatchers.Main, PdfiumLocks, jobs::convert)

    /** Jobs asked for from a job's notification, until Jobs has opened and let it go. */
    val jobRequests = MutableStateFlow<JobRequest?>(null)

    fun showJob(id: Long?) {
        jobRequests.value = JobRequest(id)
    }
}

/** Jobs, asked for from outside it: on the job with [id], if there's one. */
data class JobRequest(val id: Long?)

/** Kendai's parts on a real device, [front] saying whether kendai's in front. */
fun deviceContainer(application: Application, front: Front = Front()): AppContainer {
    val files = DeviceFileSystem()
    val database = Room.databaseBuilder(application, LibraryDatabase::class.java, "library").build()
    val scope = reportingScope()
    // What keeps going for as long as kendai does, out of the handler's reach: should it fail,
    // kendai does too, rather than it stopping without a word.
    val lasting = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val opener = BookOpener(application).also { scope.launch { it.clearLeftovers() } }
    val store = { name: String ->
        PreferenceDataStoreFactory.create { application.preferencesDataStoreFile(name) }
    }
    val settings = KendaiSettings(store("settings"))
    val version = BuildConfig.VERSION_NAME
    val covers = Covers(File(application.filesDir, "covers"))
    val kept = keptIn(database, covers)
    val secrets = StoredSecrets(store("secrets"))
    val servers = Servers(ServerStore(store("servers")), secrets)
    val locations = locationsFor(files, servers, secrets, lasting)
    val openPdfs = OpenPdfs()
    val openBooks = OpenBooks()
    val einkScreen = EinkScreen.detect()
    val onPhone = booksOnPhone(application, locations, scope)
    val library = libraryFor(application, database, locations, covers, lasting, openPdfs, onPhone)
    scope.launch { library.clearLeftovers() }
    // Kept in kendai's own files.
    val languages = Languages(File(application.filesDir, "tesseract"), scope)
    return AppContainer(
        scope = scope,
        settings = settings,
        einkScreen = einkScreen,
        storageAccess = DeviceStorageAccess,
        library = library,
        groups = kept.groups,
        states = kept.states,
        edits = kept.edits,
        suggestions = FolderSuggestions(files, deviceStorageRoot()),
        opener = opener,
        // The opener's, which reads guides as books, so a guide's files are kept by one at a time.
        guides = opener.guides,
        places = kept.places,
        marks = kept.marks,
        readingData = ReadingData(database.readingData(), openBooks),
        version = version,
        updates = Updates(version, application.cacheDir, settings, scope),
        languages = languages,
        webViews = OfflineWebViews(),
        jobs =
            jobsFor(application, lasting, kept, library, onPhone, languages, openBooks, locations),
        readAloud = ReadAloud(application, settings, scope),
        openPdfs = openPdfs,
        openBooks = openBooks,
        locations = locations,
        fetched = onPhone.fetched,
        offline = onPhone.offline,
        servers = servers,
        serverCheck = LiveServerCheck(::fileSystemFor),
        serverShares = LiveServerShares(::fileSystemFor),
        sync =
            syncFor(application, store("sync"), database, locations, einkScreen, scope, front) {
                openBooks.open.value.keys
            },
        front = front,
    )
}

/**
 * Sync, for this device, whose screen is e-ink if [einkScreen], keeping its settings in [store],
 * reaching the folder through [files] and syncing in [scope], the books [open] first, and trying a
 * sync that stopped again while kendai's in [front].
 */
private fun syncFor(
    application: Application,
    store: DataStore<Preferences>,
    database: LibraryDatabase,
    files: FileSystem,
    einkScreen: Boolean,
    scope: CoroutineScope,
    front: Front,
    open: () -> Set<String> = { emptySet() },
) =
    Sync(
        SyncSettings(store),
        database,
        files,
        thisDevice = { thisDevice(application, einkScreen) },
        scope = scope,
        openBooks = open,
        inFront = front.inFront,
    )

/**
 * The library of the books in kendai's folders, read through [files], looking through them in
 * [scope]. It frees the room of the books kept offline [onPhone] whose servers leave it, those from
 * a server's old share waiting, written down in kendai's own files, for a look at its new one.
 */
private fun libraryFor(
    application: Application,
    database: LibraryDatabase,
    files: FileSystem,
    covers: Covers,
    scope: CoroutineScope,
    openPdfs: OpenPdfs,
    onPhone: BooksOnPhone,
) =
    Library(
        dao = database.library(),
        files = files,
        covers = covers,
        scope = scope,
        storageRoot = deviceStorageRoot(),
        openPdfs = openPdfs,
        keptOffline = { onPhone.offline.fingerprints.value },
        freeOffline = onPhone.offline::remove,
        oldShares = File(application.filesDir, "old-shares.json"),
        takenOut = File(application.filesDir, "folders-taken-out.json"),
    )

/**
 * The [device]'s files and every one of the [servers]', by location, signing in with what [secrets]
 * keeps. A server changed or removed is let go of in [scope], rather than kept connected with what
 * it was.
 */
private fun locationsFor(
    device: DeviceFileSystem,
    servers: Servers,
    secrets: Secrets,
    scope: CoroutineScope,
): Locations {
    val locations =
        Locations(
            device = device,
            serverOf = servers::find,
            connect = { fileSystemFor(it, secrets) },
        )
    scope.launch { servers.all.collect { locations.keepOnly(it) } }
    return locations
}

/**
 * The books on servers fetched to be read, in the cache, with what a run that was stopped part-way
 * through fetching left cleared away in [scope].
 */
private fun fetchedBooks(
    application: Application,
    files: FileSystem,
    scope: CoroutineScope,
): FetchedBooks {
    val storage = application.getSystemService(StorageManager::class.java)
    return FetchedBooks(
            File(application.cacheDir, "fetched"),
            files,
            storage::allocateBytes,
            // Kendai keeps going while a book comes, as the user may switch away meanwhile.
            onBusy = { JobService.start(application) },
        )
        .also { scope.launch { it.clearLeftovers() } }
}

/**
 * The books on servers kept offline, for good, in kendai's own files, which Android leaves alone,
 * found again in [scope]; one [fetched] to be read already is copied from there.
 */
private fun offlineBooks(
    application: Application,
    files: FileSystem,
    fetched: FetchedBooks,
    scope: CoroutineScope,
): FetchedBooks {
    val storage = application.getSystemService(StorageManager::class.java)
    val folder = File(application.filesDir, "offline")
    return FetchedBooks(
            folder,
            files,
            storage::allocateBytes,
            cap = Long.MAX_VALUE,
            cached = { fetched.kept(it) },
        )
        .also { scope.launch { it.clearLeftovers() } }
}

/**
 * Where work in the background runs: one that fails is reported, as a last resort, rather than
 * taking kendai down with it; a debug build is taken down, so the bug shows where it happened.
 */
private fun reportingScope(): CoroutineScope {
    val reporting = CoroutineExceptionHandler { _, e ->
        if (BuildConfig.DEBUG) throw e
        Log.e(TAG, "Background work failed", e)
    }
    return CoroutineScope(SupervisorJob() + Dispatchers.Default + reporting)
}

/** What kendai keeps of each book, by its fingerprint, that a book saved from it takes on. */
private class Kept(
    val places: Places,
    val marks: Marks,
    val groups: Groups,
    val states: BookStates,
    val edits: Edits,
)

/** What kendai keeps of each book in [database], with the [covers] kept for edited ones. */
private fun keptIn(database: LibraryDatabase, covers: Covers) =
    Kept(
        Places(database.places()),
        Marks(database.marks()),
        Groups(database.groups()),
        BookStates(database.states()),
        Edits(database.edits(), covers),
    )

/** The books on servers on the phone: those kept [offline], and those [fetched] to be read. */
private class BooksOnPhone(val offline: FetchedBooks, val fetched: FetchedBooks)

/** The books on servers on the phone, reached through [files], found again in [scope]. */
private fun booksOnPhone(application: Application, files: FileSystem, scope: CoroutineScope) =
    fetchedBooks(application, files, scope).let { fetched ->
        BooksOnPhone(offlineBooks(application, files, fetched, scope), fetched)
    }

/**
 * Where [book]'s highlights go in the book it was converted into, [saved]: a PDF's to their words
 * in its EPUB ([WordMoves]), opened for this, from its copy kept [onPhone] if it was saved on a
 * server; any other book's, or one without highlights, stay as they are.
 */
private suspend fun wordMoves(
    book: JobBook,
    saved: SavedBook,
    marks: Marks,
    application: Application,
    onPhone: BooksOnPhone,
): PlaceMove? {
    val pdfIntoEpub =
        BookFormat.of(book.path) == BookFormat.Pdf && BookFormat.of(saved.path) == BookFormat.Epub
    if (!pdfIntoEpub || marks.highlights(book.fingerprint).first().isEmpty()) return null
    if (serverIdOf(saved.path) == null) return wordMovesIn(File(saved.path), application)
    val name = nameOf(saved.path)
    val copy =
        onPhone.offline.kept(saved.fingerprint, name)
            ?: onPhone.fetched.kept(saved.fingerprint, name)
    return copy?.use { wordMovesIn(it.file, application) }
}

/** Where a PDF's highlights go in [epub], converted from it: opened for this, then closed. */
private suspend fun wordMovesIn(epub: File, application: Application): PlaceMove? {
    val opening = BookOpener(application).open(epub.path)
    val publication = (opening as? Opening.Ready)?.book ?: return null
    return try {
        WordMoves.of(publication)
    } finally {
        publication.close()
    }
}

/**
 * Converting books and keeping books offline, one job at a time, in the foreground service while
 * there's one to do, reading a scan's text in the [languages] downloaded. A server's book is
 * converted or cleaned up from its copy [onPhone], and saved through [locations].
 */
private fun jobsFor(
    application: Application,
    scope: CoroutineScope,
    kept: Kept,
    library: Library,
    onPhone: BooksOnPhone,
    languages: Languages,
    openBooks: OpenBooks,
    locations: FileSystem,
) =
    Jobs(
        scope = scope,
        folder = File(application.filesDir, "jobs"),
        converter = BookConverter(),
        // A saved book takes its original's place, bookmarks, highlights, groups, status, star and
        // edited details with it, less those written into it, and the library finds it, as the
        // book it was, found when that was, looking through its server for one saved on one. A
        // PDF's highlights go to their words in its EPUB. A guide's reading as a book goes too,
        // under its key as a book, as its words, so the book converted from them, are the same.
        shelf = { book, saved, move, written ->
            val fingerprint = saved.fingerprint
            library.carryOver(from = book.fingerprint, to = fingerprint)
            kept.places.carryOver(
                book.fingerprint,
                to = fingerprint,
                move = move,
                samePages = samePages(BookFormat.of(book.path), BookFormat.of(saved.path)),
            )
            kept.marks.carryOver(
                from = book.fingerprint,
                to = fingerprint,
                move = move ?: wordMoves(book, saved, kept.marks, application, onPhone),
            )
            if (BookFormat.of(book.path) == BookFormat.Txt) {
                val asBook = asBookKeyOf(fingerprint)
                kept.places.carryOver(asBookKeyOf(book.fingerprint), to = asBook)
                kept.marks.carryOver(from = asBookKeyOf(book.fingerprint), to = asBook)
            }
            kept.groups.carryOver(from = book.fingerprint, to = fingerprint)
            kept.states.carryOver(from = book.fingerprint, to = fingerprint, path = saved.path)
            val format = BookFormat.of(saved.path)
            kept.edits.carryOver(
                from = book.fingerprint,
                to = fingerprint,
                replaced = saved.replaced,
            ) { edit ->
                if (written == null || format == null) edit else written.leftOf(edit, format)
            }
            library.lookSoon(setOfNotNull(serverIdOf(saved.path)))
        },
        offline = onPhone.offline,
        fetched = onPhone.fetched,
        files = locations,
        // Pages as big as the memory Android gives kendai allows, as an e-ink reader's is small,
        // their text read with the languages downloaded.
        cleaner =
            BookCleaner(
                mostPixelsFor(
                    application.getSystemService(ActivityManager::class.java).memoryClass
                ),
                recogniser = { TesseractRecogniser.open(languages, it) },
            ),
        onBusy = { JobService.start(application) },
        onGone = { JobService.clearEnding(application, it) },
        onChanged = { library.lookSoon(setOf(it)) },
        openBooks = openBooks,
        filed = FiledChanges(library, onPhone.offline),
    )

/**
 * Tells the [library] of each book's file changed at once, as the next look would find, and frees a
 * book's room [offline] once it has no file left on a server for it to stand in for.
 */
private class FiledChanges(private val library: Library, private val offline: FetchedBooks) :
    FileShelf {
    override suspend fun deleted(book: JobBook) {
        library.filesChanged(book.fingerprint, from = book.path, to = null)
        freeOffline(book)
    }

    override suspend fun placed(book: JobBook, to: Entry, copied: Boolean) {
        library.filesChanged(book.fingerprint, from = book.path.takeIf { !copied }, to = to)
        if (!copied) freeOffline(book)
    }

    // The device's folders are looked through every time, and a server's with them if asked.
    override fun done(paths: Collection<String>) {
        library.lookSoon(paths.mapNotNullTo(mutableSetOf(), ::serverIdOf))
    }

    private suspend fun freeOffline(book: JobBook) {
        if (book.fingerprint !in offline.fingerprints.value) return
        val onServers = library.copiesOf(book.fingerprint).first().any { serverIdOf(it) != null }
        if (!onServers) offline.remove(book.fingerprint)
    }
}

/** [server]'s files, signing in with what [secrets] keeps for it. */
private fun fileSystemFor(server: Server, secrets: Secrets): FileSystem =
    when (server.kind) {
        Server.Kind.Smb -> SmbFileSystem(server, secrets)
        Server.Kind.Sftp -> SftpFileSystem(server, secrets)
    }

/** The container, from anywhere in the UI. */
@Composable
fun appContainer(): AppContainer =
    (LocalContext.current.applicationContext as KendaiApplication).container

private const val TAG = "Kendai"
