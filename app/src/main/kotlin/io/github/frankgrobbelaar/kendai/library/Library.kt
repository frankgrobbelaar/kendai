package io.github.frankgrobbelaar.kendai.library

import android.util.Log
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.OpenPdfs
import io.github.frankgrobbelaar.kendai.books.failureOf
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.ReadAhead
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.pathWithin
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.files.serverLocation
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What a book's file says of it beyond what the library keeps: its description and language, and,
 * for a PDF or a comic, how many [pages] it has, as its reader counts them, if they've been
 * counted.
 */
data class About(val description: String = "", val language: String = "", val pages: Int? = null)

/**
 * What the file at [path] says of its book beyond what the library keeps, read again
 * ([BookDetails.aboutOf]): on a server a part at a time. Nothing from a file that can't be read
 * now, as on a server out of reach, which is for another time.
 */
suspend fun FileSystem.aboutBookAt(path: String, io: CoroutineDispatcher = Dispatchers.IO): About =
    withContext(io) {
        val format = BookFormat.of(path) ?: return@withContext About()
        try {
            val opened = open(path)
            val source = if (serverIdOf(path) == null) opened else ReadAhead(opened)
            // Let go of once it's no longer wanted, as when Details closes.
            source.use { BookDetails.aboutOf(it, nameOf(path), format) { ensureActive() } }
                ?: About()
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't read a book's description again", e)
            About()
        } catch (e: FileSystemException) {
            Log.w(TAG, "Couldn't read a book's description again", e)
            About()
        }
    }

/**
 * A book as the library shows it: by [author], blank if it doesn't know who, with the [cover] it
 * shows, if it keeps one rather than drawing one.
 */
data class ShownBook(val author: String, val cover: File?)

/** How far a look for books has got: files found so far, and how many of them are new books. */
data class Finding(val found: Int, val new: Int)

/** How looking for books is going: the look under way, and what went wrong with those before. */
data class Looks(
    /** The look for books under way, or null when there's none. */
    val finding: Finding? = null,
    /** The look that couldn't finish, until one through the servers it was looking at does. */
    val failed: FailedLook? = null,
    /**
     * The servers the last look through each found out of reach, or stopped answering, and why,
     * until a look reaches it.
     */
    val outOfReach: Map<String, FetchFailure> = emptyMap(),
)

/**
 * The library: the folders it holds, on the device and on servers, the books found in them, and
 * looking for them. Each book is read once, by its fingerprint; a file that hasn't changed isn't
 * read again. A server's file is read a part at a time, never downloaded whole.
 */
class Library(
    private val dao: LibraryDao,
    /** The device's files and the servers', by location. */
    private val files: FileSystem,
    private val covers: Covers,
    /**
     * Where looks run, for as long as kendai does. The library catches a look's own failures, and
     * says so, so the scope needn't.
     */
    private val scope: CoroutineScope,
    /** The top of the device's storage, whose Android folder holds apps' data, not books. */
    val storageRoot: String,
    /** The PDFs open in the reader, which a server's PDFs wait for. */
    private val openPdfs: OpenPdfs = OpenPdfs(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The fingerprints of the books kept offline. */
    private val keptOffline: () -> Set<String> = ::emptySet,
    /** Frees the room a book kept offline takes, by its fingerprint. */
    private val freeOffline: suspend (String) -> Unit = {},
    /**
     * Where the books kept offline from servers' old shares are written down as they wait for a
     * look at the new ones, or nowhere.
     */
    oldShares: File? = null,
    /**
     * Where the folders taken out are written down, with their books kept offline, until each is
     * put back or let go, or nowhere.
     */
    takenOut: File? = null,
) : ServerLibrary {
    val folders: Flow<List<String>> = dao.folders()

    /** The folders left out of the library's folders, which looks don't go into. */
    val leftOut: Flow<List<String>> = dao.leftOut()

    /** Which folders the library looks through: its folders, and those left out of them. */
    val tree: Flow<FolderTree> =
        combine(folders, leftOut) { roots, left -> FolderTree(roots.toSet(), left.toSet()) }

    val recentlyAdded: Flow<List<ShelvedBook>> = dao.recentlyAdded(RECENT)

    /** Every book in the library, each once, with where it was left if it was opened. */
    val books: Flow<List<LibraryBook>> = dao.books()

    /**
     * Every book's authors, each book's in their order, with those of a book whose author the user
     * edited in kendai as the edit names them.
     */
    val authors: Flow<List<AuthorEntity>> =
        combine(dao.authors(), dao.editedAuthors().distinctUntilChanged(), ::authorsWith)

    val shelved: Flow<List<ShelvedBook>> = dao.shelved()

    /**
     * The books missing, whose last files a look found gone from where the library looks, each with
     * where its last file was, as they change; not those hidden.
     */
    val missing: Flow<List<ShelvedBook>> = dao.missing()

    private val state = MutableStateFlow(Looks())

    /**
     * How looking for books is going: the look under way and how those before it went change
     * together, so a look is never seen done with what went wrong before it.
     */
    val looks: StateFlow<Looks> = state.asStateFlow()

    /** The look for books under way, or null when there's none. */
    val finding: Flow<Finding?> = looks.map { it.finding }.distinctUntilChanged()

    private val asks = LookAsks()

    // Guards what's shared between the loop and the callers: when each server was last looked at.
    private val lock = Any()

    /** When a look at each server last finished. */
    private val looked = mutableMapOf<String, Long>()

    private val keptFromOldShares = KeptFromOldShares(oldShares, io)

    private val takenOutFolders =
        TakenOutFolders(takenOut, keptOffline, freeOffline, tree = dao::treeNow, io = io)

    /** The servers whose PDFs waited for the reader to close its own. */
    private val pdfsWaiting = MutableStateFlow(emptySet<String>())

    /** The look under way, if there's one, told of the files kendai takes away meanwhile. */
    @Volatile private var underWay: Look? = null

    init {
        scope.launch {
            while (true) {
                val (answered, servers) = asks.next()
                // Under way from here, before the database is read. A look that fails says so: it
                // still answers those waiting for it, and the next one runs. How it went is noted
                // as it's done, in the same change, so it's never done with what went wrong before
                // it.
                state.update { it.copy(finding = Finding(0, 0)) }
                // Asked before the look reads the library's folders, so it's one at the new shares.
                val kept = keptFromOldShares.waitingFor(servers)
                try {
                    val look = look(servers)
                    note(look, servers)
                    settle(kept, look)
                } finally {
                    // Done, even as kendai closes.
                    state.update { it.copy(finding = null) }
                }
                answered.forEach { it.complete(Unit) }
            }
        }
        // The servers whose PDFs waited for the reader are looked at again once it's closed them,
        // by one waiter, however many looks they waited through.
        scope.launch {
            while (true) {
                pdfsWaiting.first { it.isNotEmpty() }
                openPdfs.count.first { it == 0 }
                lookSoon(pdfsWaiting.getAndUpdate { emptySet() })
            }
        }
    }

    /** The cover called [name]: a book's own, by its fingerprint, or one kept in kendai for it. */
    fun coverOf(name: String): File = covers.fileOf(name)

    /**
     * Stops showing the book [fingerprint] as missing on this device, if it still is, as Remove
     * from library does. Nothing else of it goes: its groups, place, bookmarks and highlights stay,
     * here and on the user's other devices, where its file may still be, so it's back as it was if
     * a file of it turns up.
     */
    suspend fun removeMissing(fingerprint: String) =
        withContext(io) { dao.removeMissing(fingerprint) }

    /**
     * The book [fingerprint] as the library shows it, for where it's shown outside the library, as
     * in read-aloud's notification; null if it has no file in the library's folders.
     */
    suspend fun shownOf(fingerprint: String): ShownBook? =
        bookOf(fingerprint).first()?.let {
            ShownBook(author = it.book.author, cover = it.shelved.coverName?.let(::coverOf))
        }

    /**
     * The book [fingerprint] as the library shows it, with one of its files and where it was left,
     * as it changes; null while it has no file in the library's folders.
     */
    fun bookOf(fingerprint: String): Flow<LibraryBook?> = dao.book(fingerprint)

    /** Where each of the book [fingerprint]'s files in the library's folders is, as they change. */
    fun copiesOf(fingerprint: String): Flow<List<String>> = dao.copiesOf(fingerprint)

    /** The book's file at [path], as the library last found it, if it holds one there. */
    suspend fun fileAt(path: String): CopyEntity? = dao.copyAt(path).first()

    /**
     * Takes note at once that the book [fingerprint] has lost its file at [from], deleted or moved
     * away, and has one at [to], moved, renamed or copied there, as the next look would find: one
     * where the library doesn't look, in none of its folders or in one left out of them, isn't one
     * of its files. A book kendai took the last file of away isn't missing, and a look under way
     * that had the file at [from] open doesn't put it back, though it keeps another file found
     * there since, as the book saved in its place.
     */
    suspend fun filesChanged(fingerprint: String, from: String?, to: Entry?) {
        val change: suspend () -> Unit = {
            dao.replaceCopy(fingerprint, from) { tree ->
                to?.let { file ->
                    tree.holderOf(file.path)?.let {
                        CopyEntity(file.path, fingerprint, it, file.size, file.modified)
                    }
                }
            }
        }
        val look = underWay
        if (look != null && from != null) look.takeAway(from, fingerprint, change) else change()
    }

    /**
     * The fingerprint of the book whose file is at [path], as it changes; null while there's none.
     */
    fun fingerprintAt(path: String): Flow<String?> =
        dao.copyAt(path).map { it?.fingerprint }.distinctUntilChanged()

    /**
     * The books with files at [paths], each once, in the order of the first of its files there,
     * with that file: as their files have them, without the details edited in kendai.
     */
    suspend fun ownBooksAt(paths: List<String>): List<ShelvedBook> =
        withContext(io) {
            val found = paths.chunked(BATCH).flatMap { dao.ownBooksAt(it) }.associateBy { it.path }
            paths.mapNotNull(found::get).distinctBy { it.book.fingerprint }
        }

    /**
     * The books with files at [paths], as the library shows them, each with that file, in the order
     * of [paths]; none for a file the library doesn't have, or hides. Only those files are read,
     * not every book's.
     */
    suspend fun shelvedAt(paths: List<String>): List<ShelvedBook> =
        withContext(io) {
            val asked = paths.distinct()
            // In batches, within the most values SQLite takes in one statement.
            val found = asked.chunked(BATCH).flatMap { dao.shelvedAt(it) }.associateBy { it.path }
            asked.mapNotNull(found::get)
        }

    /** The authors of the books with [fingerprints], as their files name them, by fingerprint. */
    suspend fun ownAuthorsOf(fingerprints: List<String>): Map<String, List<String>> =
        withContext(io) {
            fingerprints
                .chunked(BATCH)
                .flatMap { dao.authorsOf(it) }
                .groupBy({ it.fingerprint }, { it.name })
        }

    /**
     * Takes note that the book [from] was written again as a new file, whose fingerprint is [to]:
     * the look that finds that file completes the book [from] was, keeping when it was found, so it
     * isn't new.
     */
    suspend fun carryOver(from: String, to: String) =
        withContext(io) { if (from != to) dao.carryOver(from, to) }

    /**
     * Completes the book [fingerprint] from [copy], a copy of it fetched whole from its server, if
     * it's known only in part, as there was too much of it to read there: its details are read from
     * the copy, cover and all, as from a copy on the device, and it keeps when it was found.
     */
    suspend fun complete(fingerprint: String, copy: File): Unit =
        withContext(io) {
            val format = BookFormat.of(copy.name)
            if (format == null || !dao.isPartial(fingerprint)) return@withContext
            try {
                val found = FileSource(copy).use { BookDetails.read(it, copy.name, format) }
                val book = bookOf(fingerprint, found, format, copy.length(), partial = false)
                dao.putBook(book, found.details.authors)
            } catch (e: IOException) {
                // Gone since, as to make room: the next copy read whole completes it.
                Log.w(TAG, "Couldn't complete a book from its copy", e)
            }
        }

    /** How many of the library's books are on the server with [serverId], as they're found. */
    fun countOn(serverId: String): Flow<Int> = dao.countUnder(serverLocation(serverId, "/") + "/")

    /**
     * Adds [paths] to the library's folders, those [leftOut] of them left out. One inside a folder
     * the library looks through already isn't added, since its books are found anyway; a folder the
     * library holds inside a new one gives way ([FolderTree.tidied]).
     */
    suspend fun addFolders(paths: List<String>, leftOut: Set<String> = emptySet()) {
        withContext(io) {
            dao.arrange(FolderChanges(added = paths.toSet(), leftOut = leftOut), clock())
        }
    }

    /**
     * Makes the [changes] a server's folder chooser asks for, then looks through the servers
     * they're on: books found only in a folder left out or taken out leave the library at once, as
     * they would with their folder ([freeKept]), and those in one put back come back as the look
     * finds them. A look under way may still find books where it doesn't look any more, so the look
     * that follows clears them out.
     */
    suspend fun arrange(changes: FolderChanges) {
        val leaving = withContext(io) { dao.arrange(changes, clock()) }
        forgetUnheld()
        val folders = changes.added + changes.leftOut + changes.putBack + changes.takenOut
        lookSoon(folders.mapNotNullTo(mutableSetOf(), ::serverIdOf))
        freeKept(leaving)
    }

    /**
     * Takes [path] out of the library: what went with it, to put back. Its files stay where they
     * are, and its books kept offline keep their room until it's let go ([letGo]), so it's put back
     * as it was; written down, so they're let go as kendai next starts, should it end first
     * ([clearLeftovers]). A look under way may still find books there, so another follows to clear
     * them out.
     */
    suspend fun removeFolder(path: String): RemovedFolder {
        val removed = takenOutFolders.takeOut { withContext(io) { dao.removeFolder(path) } }
        forgetUnheld()
        lookSoon()
        return removed
    }

    /**
     * Takes [path] out of the library, as [removeFolder] does, in the library's own scope, so it's
     * taken out however soon the screen that asked closes: what went with it, once it's gone.
     */
    fun removeFolderSoon(path: String): Deferred<RemovedFolder> = scope.async { removeFolder(path) }

    /**
     * Puts the folder [removed] took out back in the library as it was, with its books at once, and
     * looks through it, as its files may have changed meanwhile.
     */
    suspend fun putBack(removed: RemovedFolder) {
        withContext(io) { dao.putBack(removed, clock()) }
        takenOutFolders.putBack(removed)
        lookSoon(setOfNotNull(serverIdOf(removed.path)))
    }

    /**
     * Puts the folder taken out back once [removed], as [putBack] does, in the library's own scope,
     * so it's put back however soon the screen that asked closes.
     */
    fun putBackSoon(removed: Deferred<RemovedFolder>): Job = scope.launch {
        putBack(removed.await())
    }

    /**
     * Lets the folder taken out go once [removed], as it's no longer to be put back: its books kept
     * offline free their room, but those on a server the library looks through again by then, or
     * with a file where it looks again, as in a folder inside it added back, and those another
     * folder taken out keeps for Undo. In the library's own scope, as the screen that took it out
     * may be closing.
     */
    fun letGo(removed: Deferred<RemovedFolder>): Job = scope.launch {
        takenOutFolders.letGo(removed.await(), staying = booksOnServers())
    }

    /**
     * Lets go the folders taken out as kendai last ran that it ended before letting go, as when it
     * was swiped away while Undo was offered, as [letGo] would have.
     */
    suspend fun clearLeftovers() = takenOutFolders.letGoLeftovers(staying = ::booksOnServers)

    /** The books with a file on a server the library looks through, by their fingerprints. */
    private suspend fun booksOnServers(): Set<String> =
        withContext(io) { dao.copies() }
            .filter { serverIdOf(it.path) != null }
            .mapTo(mutableSetOf()) { it.fingerprint }

    /**
     * Frees the room of the books [leaving] that are kept offline, now on no server the library
     * looks through, as they'd be out of sight, as when their server is removed. Their places,
     * bookmarks, highlights and edits stay, should they be found again.
     */
    private suspend fun freeKept(leaving: Set<String>) {
        val kept = keptOffline()
        leaving.filter { it in kept }.forEach { freeOffline(it) }
    }

    /** How many of the library's folders are on the server with [serverId]. */
    suspend fun foldersOn(serverId: String): Int =
        withContext(io) { dao.folderList().count { serverIdOf(it) == serverId } }

    override suspend fun heldOn(serverId: String): ServerLibrary.Held {
        val onServer = serverLocation(serverId, "/") + "/"
        return ServerLibrary.Held(
            folders = foldersOn(serverId),
            books = dao.booksUnder(onServer),
            leaving = dao.booksOnlyUnder(onServer),
            kept = keptLeaving(serverId, waited = keptFor(serverId)).size,
        )
    }

    /** Looks through the server with [serverId] soon, as how kendai reaches it has changed. */
    override fun lookThrough(serverId: String) {
        lookSoon(setOf(serverId))
    }

    /**
     * Takes every folder on the server with [serverId] out of the library, as when the server is
     * removed. Its books' places, bookmarks and highlights stay, should they turn up again. Its
     * books kept offline that are on no other server free their room, as they'd be out of sight.
     */
    override suspend fun removeServer(serverId: String) {
        val waited = keptFromOldShares.forget(serverId)
        val leaving = withContext(io) { removeFoldersOn(serverId, waited) }
        forgetUnheld()
        lookSoon()
        leaving.forEach { freeOffline(it) }
    }

    /**
     * Takes every folder on the server with [serverId] out of the library, as they're on the share
     * it's leaving. Its books kept offline that are on no other server wait for a look at the new
     * share, which frees those it doesn't find again.
     */
    override suspend fun changeShare(serverId: String) {
        val leaving = withContext(io) { removeFoldersOn(serverId) }
        keptFromOldShares.add(mapOf(serverId to leaving))
        forgetUnheld()
        lookSoon()
    }

    /**
     * Takes the server's folders out: the fingerprints of its books kept offline that are on no
     * other server, with those [waited] for a look at a new share of it.
     */
    private suspend fun removeFoldersOn(
        serverId: String,
        waited: Set<String> = emptySet(),
    ): Set<String> {
        // Asked first, as a look walking its folders meanwhile may put some of its files back.
        val leaving = keptLeaving(serverId, waited)
        dao.folderList().filter { serverIdOf(it) == serverId }.forEach { dao.removeFolder(it) }
        return leaving
    }

    /**
     * The books kept offline that leave the device with the server [serverId]'s folders: those on
     * it, or [waited] for a look at a new share of it, that are on no other server.
     */
    private suspend fun keptLeaving(serverId: String, waited: Set<String>): Set<String> {
        val kept = keptOffline()
        val (there, elsewhere) =
            dao.copies()
                .filter { serverIdOf(it.path) != null }
                .partition { serverIdOf(it.path) == serverId }
        val onOthers = elsewhere.mapTo(mutableSetOf()) { it.fingerprint }
        return (there.map { it.fingerprint } + waited).filterTo(mutableSetOf()) {
            it in kept && it !in onOthers
        }
    }

    /** The books kept offline from the old share of the server [serverId], waiting for a look. */
    private suspend fun keptFor(serverId: String): Set<String> = keptFromOldShares.of(serverId)

    /**
     * Frees the room of the books [kept] offline from servers' old shares that the [look] at their
     * new ones didn't find again, on any server, and they wait no more. Those from a server it
     * couldn't reach, or whose share changed again as it looked, or all of them if it couldn't
     * finish, wait for the next look; as do those it couldn't free, which is logged.
     */
    private suspend fun settle(kept: KeptFromOldShares.Waiting, look: Look?) {
        if (look == null) return
        val again = keptFromOldShares.changedSince(kept)
        val reached = kept.books.filterKeys { it !in look.outOfReach && it !in again }
        if (reached.isEmpty()) return
        try {
            val found =
                withContext(io) { dao.copies() }
                    .filter { serverIdOf(it.path) != null }
                    .mapTo(mutableSetOf()) { it.fingerprint }
            (reached.values.flatten().toSet() - found).forEach { freeOffline(it) }
            keptFromOldShares.done(reached, kept)
        } catch (expected: Exception) {
            // Kendai itself is closing: let it.
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "Couldn't free the books kept offline from an old share", expected)
        }
    }

    /**
     * Forgets what went wrong on servers the library holds none of the folders of any more, as
     * there's nothing on them to look through.
     */
    private suspend fun forgetUnheld() {
        val held = withContext(io) { serversOf(dao.folderList()) }
        state.update {
            it.copy(
                failed = it.failed?.within(held),
                outOfReach = it.outOfReach.filterKeys { server -> server in held },
            )
        }
    }

    /**
     * Looks through the device's folders, and those on the [servers] with these ids, for books
     * without waiting: new files are read, changed ones read again, and ones that have gone are
     * dropped. Folders on other servers keep what was found in them. Completes when a look that
     * started after this call has finished.
     */
    fun lookSoon(servers: Set<String> = emptySet()): Deferred<Unit> = asks.ask(servers)

    /**
     * Looks through the server with [serverId] soon, as when one of its folders is opened, unless a
     * look at it finished in the last five minutes.
     */
    fun freshen(serverId: String) {
        val last = synchronized(lock) { looked[serverId] }
        if (last == null || clock() - last >= FRESH_MILLIS) lookSoon(setOf(serverId))
    }

    /**
     * Looks through the device's folders and the [servers]': how it went, or null if it couldn't
     * finish. A look that fails any way but kendai closing, as a bug would make it, is logged.
     */
    private suspend fun look(servers: Set<String>): Look? =
        try {
            withContext(io) { lookThrough(servers) }
                .also { look -> pdfsWaiting.update { it + look.waitingForPdfs } }
        } catch (expected: CancellationException) {
            // Kendai itself is closing: let it. Otherwise something within cut the look short.
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "Something cut a look for books short", expected)
            null
        } catch (expected: Exception) {
            Log.e(TAG, "Couldn't finish looking for books", expected)
            null
        }

    /**
     * Notes how the [look] through [servers] went, null if it couldn't finish, and that it's done.
     * One that finished clears a failure it covered every server of, and says which servers it
     * couldn't reach, until a look does; one that didn't is a failure, with whatever failed before
     * it. Neither is said of a server the library holds none of the folders of, as there's nothing
     * on it to look through.
     */
    private fun note(look: Look?, servers: Set<String>) {
        if (look == null) {
            state.update {
                it.copy(finding = null, failed = FailedLook(servers + it.failed?.servers.orEmpty()))
            }
            return
        }
        // One found out of reach is looked through again as soon as one of its folders is opened.
        synchronized(lock) {
            servers.forEach { if (it in look.outOfReach) looked -= it else looked[it] = clock() }
        }
        state.update { looks ->
            Looks(
                finding = null,
                failed =
                    looks.failed?.within(look.held)?.takeUnless { servers.containsAll(it.servers) },
                outOfReach =
                    (looks.outOfReach - servers + look.outOfReach).filterKeys { it in look.held },
            )
        }
    }

    private suspend fun lookThrough(servers: Set<String>): Look {
        // Read together: had a folder of the library's given way between two reads, as one does
        // when a folder it's in is put back or added, its files would name a folder that's gone,
        // and be dropped below, even on a server out of reach.
        val (copies, tree) = dao.copiesAndTree()
        val known = copies.associateBy { it.path }
        val folders = tree.folders.toList()
        val look =
            Look(
                known,
                dao.wholeFingerprints().toMutableSet(),
                serversOf(folders),
                dao.rereads().toMutableSet(),
                tree.leftOut,
                there = { path -> files.find(path) != null },
            )
        underWay = look
        try {
            for (folder in folders) {
                val server = serverIdOf(folder)
                if (server == null || server in servers) {
                    walkFrom(folder, look)
                } else {
                    // Not looked at this time, so it keeps what it held.
                    look.unread += "$folder/"
                }
            }
            tellHowFar(look, done = true)
            // A folder that couldn't be read keeps what was found in it before.
            val gone =
                known.values.filter { copy ->
                    copy.path !in look.seen &&
                        (copy.folder !in folders || look.unread.none { copy.path.startsWith(it) })
                }
            // As the library is when it's done, not when it started: kendai may have changed it.
            dao.dropGone(gone, looked = tree.folders)
        } finally {
            underWay = null
        }
        return look
    }

    /**
     * Walks the library's folder [folder]. A folder the walk is inside, reached again through a
     * link, isn't walked again ([Trail]).
     */
    private suspend fun walkFrom(folder: String, look: Look) {
        val server = serverIdOf(folder)
        val id =
            try {
                // A server that can't be reached isn't asked again this time.
                if (server in look.outOfReach) null else files.idOf(folder)
            } catch (e: FileSystemException) {
                if (server != null && e.meansOutOfReach) look.outOfReach[server] = failureOf(e)
                null
            }
        // One its server can't identify is known by its path there, as the folders in it are.
        val walking = Walking(folder, look, Trail(files.takeIf { server != null }))
        walk(folder, id ?: pathWithin(folder), walking, depth = 0)
    }

    private suspend fun walk(path: String, id: String, walking: Walking, depth: Int) {
        val look = walking.look
        // A link can lead back up to a folder the walk is inside, which isn't walked again, and no
        // walk goes deeper than this. Either keeps what was found there before, should it be a
        // folder of its own after all.
        if (depth > DEEPEST || id in walking.trail) {
            look.unread += "$path/"
            return
        }
        val server = serverIdOf(path)
        if (server in look.outOfReach) {
            look.unread += "$path/"
            return
        }
        val entries =
            try {
                files.list(path)
            } catch (e: FileSystemException) {
                // Out of reach for now, such as an SD card taken out or a server switched off:
                // keep what it held. A server that can't be reached isn't asked again this time.
                look.unread += "$path/"
                if (server != null && e.meansOutOfReach) look.outOfReach[server] = failureOf(e)
                return
            }
        // Said as each folder is listed too, not only as files are found, or those found just
        // after it last said would wait for the next file: a while, on a slow server listing
        // folders with none in them.
        tellHowFar(look)
        // A loop the server doesn't show as a link holds what the folder it leads back to does.
        if (!walking.trail.enter(path, id, entries)) {
            look.unread += "$path/"
            return
        }
        try {
            walkThrough(entries, id, walking, depth)
        } finally {
            walking.trail.leave()
        }
    }

    /** Walks what the folder known by [id], [depth] folders down, holds: [entries]. */
    private suspend fun walkThrough(
        entries: List<Entry>,
        id: String,
        walking: Walking,
        depth: Int,
    ) {
        for (entry in entries) {
            when {
                entry.name.startsWith(".") -> Unit
                entry.isFolder ->
                    if (goesInto(entry, walking.look)) {
                        walk(entry.path, entry.id ?: join(id, entry.name), walking, depth + 1)
                    }
                else ->
                    BookFormat.of(entry.name)?.let { take(entry, it, walking.folder, walking.look) }
            }
        }
    }

    /**
     * Whether a walk goes into the folder [entry]: not the storage's Android folder, which holds
     * apps' data, nor a folder left out of the library's.
     */
    private fun goesInto(entry: Entry, look: Look): Boolean =
        entry.path != "$storageRoot/Android" && entry.path !in look.leftOut

    private suspend fun take(entry: Entry, format: BookFormat, folder: String, look: Look) {
        look.seen += entry.path
        val copy = look.known[entry.path]
        if (copy == null || copy.size != entry.size || copy.modified != entry.modified) {
            read(entry, format, look) { addCopy(it, entry, format, folder, look) }
        } else {
            // Found through a folder that took the place of the one it was found in before.
            if (copy.folder != folder) look.keep(copy.copy(folder = folder), dao::putCopy)
            // Unchanged, so its fingerprint is known: only its book's details are read, if they're
            // to be read again, which on a server spares the five reads that fingerprint it.
            if (look.rereads.remove(copy.fingerprint)) {
                read(entry, format, look) { readAgain(it, entry.name, format, copy.fingerprint) }
            }
        }
        tellHowFar(look)
    }

    /**
     * Says how far [look] has got: at most a few times a second while it's going, as it can find
     * files far quicker than a count can be read, and each time it says, the library's screens work
     * out what they show again; and once it's [done].
     */
    private fun tellHowFar(look: Look, done: Boolean = false) {
        val finding = Finding(look.seen.size, look.new)
        // Nothing new to say, as when a folder is listed before a file in it is found.
        if (finding == state.value.finding) return
        val now = clock()
        val last = look.toldAt
        // Said again a moment later, or at once should the clock have gone back.
        if (!done && last != null && now - last in 0 until TELL_EVERY_MILLIS) return
        look.toldAt = now
        state.update { it.copy(finding = finding) }
    }

    /**
     * Opens [entry] for [reading], on a server through memory, so the many small reads it takes are
     * a few requests ([ReadAhead]). A file that can't be opened or read keeps what was known of it,
     * and is read again next time.
     */
    private suspend fun read(
        entry: Entry,
        format: BookFormat,
        look: Look,
        reading: suspend (Source) -> Unit,
    ) {
        val server = serverIdOf(entry.path)
        // A server that stopped answering isn't asked for its other books: each would wait it out.
        if (server in look.outOfReach) return
        if (server != null && format == BookFormat.Pdf && openPdfs.count.value > 0) {
            // PDFium's lock is the reader's while a PDF is open, so this one waits for it to close.
            look.waitingForPdfs += server
            return
        }
        // A connection lost as it's read is made again, to read it from the start, once: a read
        // that fails keeps nothing of it. Lost again, the server's other books wait for next time.
        val lost = readOnce(entry, server, look, reading) && readOnce(entry, server, look, reading)
        if (server != null && lost) look.outOfReach[server] = FetchFailure.OutOfReach
    }

    /**
     * Reads [entry] on its [server], if it's on one, as [read] does: whether the connection's lost.
     */
    private suspend fun readOnce(
        entry: Entry,
        server: String?,
        look: Look,
        reading: suspend (Source) -> Unit,
    ): Boolean {
        var ahead: ReadAhead? = null
        try {
            val opened = files.open(entry.path)
            val source = if (server == null) opened else ReadAhead(opened).also { ahead = it }
            source.use { reading(it) }
        } catch (_: IOException) {
            // Gone or locked since it was listed, a read that failed, or the connection lost. It's
            // read again next time, and until then it keeps what was known of it.
            return ahead?.dropped != null
        } catch (e: FileSystemException) {
            // Couldn't be opened: the same.
            if (server != null && e.meansOutOfReach) look.outOfReach[server] = failureOf(e)
        }
        return false
    }

    /**
     * Adds the copy [source] reads, with its book's details if it's a new book, or one known only
     * in part, or its details read again if they're to be.
     */
    private suspend fun addCopy(
        source: Source,
        entry: Entry,
        format: BookFormat,
        folder: String,
        look: Look,
    ) {
        val fingerprint = Fingerprint.of(source)
        if (fingerprint !in look.fingerprints) {
            val found = BookDetails.read(source, entry.name, format)
            val partial = cutShort(source)
            val book = bookOf(fingerprint, found, format, entry.size, partial)
            if (dao.putBook(book, found.details.authors)) look.new++
            if (!partial) look.fingerprints += fingerprint
            look.rereads -= fingerprint
        } else if (look.rereads.remove(fingerprint)) {
            readAgain(source, entry.name, format, fingerprint)
        }
        look.keep(
            CopyEntity(entry.path, fingerprint, folder, entry.size, entry.modified),
            dao::putCopy,
        )
    }

    /**
     * Reads the details of the book [fingerprint] again, without its cover, for what kendai didn't
     * keep of them before ([LibraryDatabase.ReadDetailsAgain]). A read that fails, as when the
     * connection's lost, fails here, so they're read again next time. Details that can't be read,
     * or are cut short, leave what's known of the book as it is, for good.
     */
    private suspend fun readAgain(
        source: Source,
        name: String,
        format: BookFormat,
        fingerprint: String,
    ) {
        val details = BookDetails.readAgain(source, name, format)
        // Settled before anything's forgotten: a read that failed fails here.
        val short = cutShort(source)
        if (details == null || short) {
            dao.forgetReread(fingerprint)
        } else {
            dao.readAgain(fingerprint, details.author, details.seriesNumber, details.authors)
        }
    }

    /**
     * Whether the details [source] gave were cut short, as there was too much to read on a server
     * without downloading the book: they're kept, for a copy read whole to complete. Fails if a
     * read failed instead, as the details read without it aren't to be trusted at all, so the book
     * is read again next time.
     */
    private fun cutShort(source: Source): Boolean {
        val failure = (source as? ReadAhead)?.failure ?: return false
        if (failure !is ReadAhead.TooMuch) throw failure
        return true
    }

    /** The book [found], with its cover kept. */
    private fun bookOf(
        fingerprint: String,
        found: Found,
        format: BookFormat,
        size: Long,
        partial: Boolean,
    ): BookEntity {
        val details = found.details
        return BookEntity(
            fingerprint = fingerprint,
            title = details.title,
            author = details.author,
            series = details.series,
            seriesIndex = details.seriesIndex,
            format = format,
            kind = format.kind,
            size = size,
            addedAt = clock(),
            hasCover = found.cover?.let { covers.keep(fingerprint, it) } == true,
            excerpt = details.excerpt,
            partial = partial,
            seriesNumber = details.seriesNumber,
        )
    }

    /** A walk through the library's folder [folder] in [look], and the folders it's inside. */
    private class Walking(val folder: String, val look: Look, val trail: Trail)

    /** One look's working notes, with the servers the library [held] folders on as it started. */
    private class Look(
        val known: Map<String, CopyEntity>,
        val fingerprints: MutableSet<String>,
        val held: Set<String>,
        /** The books whose details are to be read again, once. */
        val rereads: MutableSet<String>,
        /** The folders left out of the library's folders, which aren't walked. */
        val leftOut: Set<String>,
        /** Whether there's a file at a path now. */
        val there: suspend (String) -> Boolean,
    ) {
        val seen = mutableSetOf<String>()
        val unread = mutableSetOf<String>()
        var new = 0

        /** When it last said how far it had got ([tellHowFar]), or null if it hasn't yet. */
        var toldAt: Long? = null

        /**
         * Servers out of reach or stopped answering, and why, whose other folders and books wait.
         */
        val outOfReach = mutableMapOf<String, FetchFailure>()

        /** Servers with PDFs left to read once the reader has closed every PDF. */
        val waitingForPdfs = mutableSetOf<String>()

        /**
         * The files kendai took away while the look ran, which it doesn't keep, each by its path
         * and its book's fingerprint: another file put there since, as a book saved in its own
         * place, is another book, and kept.
         */
        private val takenAway = mutableSetOf<Pair<String, String>>()

        /**
         * Held as a file's taken away, and as one found is kept, so neither comes between the
         * other's two steps.
         */
        private val keeping = Mutex()

        /**
         * Makes the [change] in which kendai takes the book [fingerprint]'s file at [path] away,
         * not to be kept.
         */
        suspend fun takeAway(path: String, fingerprint: String, change: suspend () -> Unit) =
            keeping.withLock {
                takenAway += path to fingerprint
                change()
            }

        /**
         * Keeps the [copy] found, by [putting] it, unless kendai took its file away since, deleted,
         * moved or written over, as the look may have read it through what still had it open: kept,
         * it'd be back, and the next look would find it gone, and its book missing. A file taken
         * away as another book's, as kendai knows one replaced in its own place till a look reads
         * it, is kept only if it's still there.
         */
        suspend fun keep(copy: CopyEntity, putting: suspend (CopyEntity) -> Unit) =
            keeping.withLock {
                val taken = takenAway.filter { it.first == copy.path }
                val keeps =
                    when {
                        taken.isEmpty() -> true
                        taken.any { it.second == copy.fingerprint } -> false
                        else -> there(copy.path)
                    }
                if (keeps) putting(copy)
            }
    }

    private companion object {
        const val RECENT = 20
        const val BATCH = 500
        const val FRESH_MILLIS = 5 * 60_000L

        /** How often at most a look says how far it's got: four times a second. */
        const val TELL_EVERY_MILLIS = 250L
    }
}

/**
 * The most folders deep the library looks below one of its folders, as a link can lead back up to a
 * folder it's in.
 */
internal const val DEEPEST = 32

/** Whether this means the server is out of reach, rather than being about the file asked for. */
internal val FileSystemException.meansOutOfReach: Boolean
    get() =
        this !is FileSystemException.NotFound &&
            this !is FileSystemException.AccessDenied &&
            this !is FileSystemException.Unreadable &&
            this !is FileSystemException.Unwritable

/** A look that couldn't finish, through the device and the [servers] with these ids. */
data class FailedLook(val servers: Set<String>)

/** The look that couldn't finish, as far as it was looking through the [held] servers. */
private fun FailedLook.within(held: Set<String>) = FailedLook(servers intersect held)

/** The servers [folders] are on. */
private fun serversOf(folders: List<String>): Set<String> =
    folders.mapNotNullTo(HashSet(), ::serverIdOf)

private const val TAG = "Kendai"
