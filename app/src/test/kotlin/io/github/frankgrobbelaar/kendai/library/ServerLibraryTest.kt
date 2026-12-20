package io.github.frankgrobbelaar.kendai.library

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.OpenPdfs
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.io.IOException
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLog

/** The library's folders on a server, looked through over the network. */
@RunWith(RobolectricTestRunner::class)
class ServerLibraryTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private val nas = FakeServer()
    private val openPdfs = OpenPdfs()

    /** The time, in milliseconds, as the library has it. */
    private var now = 1L

    /** The books kept offline, by fingerprint, and those the library freed the room of. */
    private val kept = mutableSetOf<String>()
    private val freed = mutableListOf<String>()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun TestScope.library(
        scope: CoroutineScope = backgroundScope,
        oldShares: File? = null,
        files: FileSystem = nas,
        serverOf: suspend (String) -> Server? = { id -> server.takeIf { it.id == id } },
    ) =
        Library(
            dao = database.library(),
            files =
                Locations(device = DeviceFileSystem(), serverOf = serverOf, connect = { files }),
            covers = Covers(File(folder.root, ".covers")),
            scope = scope,
            storageRoot = folder.root.toPath().invariantSeparatorsPathString,
            openPdfs = openPdfs,
            clock = { now },
            keptOffline = { kept.toSet() },
            freeOffline = {
                kept -= it
                freed += it
            },
            oldShares = oldShares,
        )

    private fun book(path: String, title: String = "Moby-Dick", modified: Long = 1L) {
        val file = Samples.epub(File(folder.newFolder(), "book.epub"), title = title)
        nas.put(path, file.readBytes(), modified)
    }

    private suspend fun Library.shelvedPaths() = shelved.first().map { it.path }.toSet()

    private suspend fun Library.titles() = shelved.first().map { it.book.title }.toSet()

    @Test
    fun `a server's folders are looked through when asked, and keep their books otherwise`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))

            library.lookSoon().await()
            assertEquals(emptySet<String>(), library.shelvedPaths())

            library.lookSoon(setOf("nas")).await()
            assertEquals(setOf("server:nas/Books/Moby-Dick.epub"), library.shelvedPaths())
            assertEquals(setOf("Moby-Dick"), library.titles())
            assertEquals(1, library.countOn("nas").first())

            nas.remove("/Books/Moby-Dick.epub")
            library.lookSoon().await()
            assertEquals(setOf("server:nas/Books/Moby-Dick.epub"), library.shelvedPaths())

            library.lookSoon(setOf("nas")).await()
            assertEquals(emptySet<String>(), library.shelvedPaths())
        }

    @Test
    fun `a book that hasn't changed on a server isn't read again, and one that has is`() = runTest {
        book("/Books/Moby-Dick.epub")
        val library = library()
        library.addFolders(listOf("server:nas"))
        library.lookSoon(setOf("nas")).await()
        val read = nas.read

        library.lookSoon(setOf("nas")).await()
        assertEquals(read, nas.read)

        book("/Books/Moby-Dick.epub", title = "The Whale", modified = 2L)
        library.lookSoon(setOf("nas")).await()
        assertEquals(setOf("The Whale"), library.titles())
        assertTrue(nas.opened.all { it.second.closes > 0 })
    }

    @Test
    fun `a server out of reach keeps its books, and isn't tried again in the same look`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            book("/Comics/Nemo.epub", title = "Little Nemo")
            val library = library()
            library.addFolders(listOf("server:nas/Books", "server:nas/Comics"))
            library.lookSoon(setOf("nas")).await()

            nas.reachable = false
            nas.listed.clear()
            nas.identified.clear()
            library.lookSoon(setOf("nas")).await()

            assertEquals(setOf("Moby-Dick", "Little Nemo"), library.titles())
            assertEquals(1, nas.listed.size + nas.identified.size)
        }

    @Test
    fun `a server out of reach is said to be, keeping its books, until a look reaches it`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            nas.reachable = false

            library.lookSoon(setOf("nas")).await()
            assertEquals(mapOf("nas" to FetchFailure.OutOfReach), library.looks.value.outOfReach)
            assertEquals(setOf("server:nas/Books/Moby-Dick.epub"), library.shelvedPaths())
            // A look at the device alone doesn't say it's back.
            library.lookSoon().await()
            assertEquals(mapOf("nas" to FetchFailure.OutOfReach), library.looks.value.outOfReach)

            nas.reachable = true
            library.lookSoon(setOf("nas")).await()
            assertEquals(emptyMap<String, FetchFailure>(), library.looks.value.outOfReach)
        }

    @Test
    fun `a server that turns kendai away is said to be out of reach, and why`() = runTest {
        book("/Books/Moby-Dick.epub")
        val library = library()
        library.addFolders(listOf("server:nas/Books"))
        library.lookSoon(setOf("nas")).await()
        nas.bug = FileSystemException.AuthFailed("nas")

        library.lookSoon(setOf("nas")).await()

        assertEquals(mapOf("nas" to FetchFailure.LoginRefused), library.looks.value.outOfReach)
        assertEquals(setOf("server:nas/Books/Moby-Dick.epub"), library.shelvedPaths())
    }

    @Test
    fun `a server out of reach isn't said to be once the library holds none of its folders`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            nas.reachable = false
            library.lookSoon(setOf("nas")).await()
            assertEquals(mapOf("nas" to FetchFailure.OutOfReach), library.looks.value.outOfReach)

            library.removeFolder("server:nas/Books")
            assertEquals(emptyMap<String, FetchFailure>(), library.looks.value.outOfReach)

            // Nor once the look that follows is done.
            library.lookSoon().await()
            assertEquals(emptyMap<String, FetchFailure>(), library.looks.value.outOfReach)
        }

    @Test
    fun `a server found out of reach is looked through again as soon as a folder of it opens`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            now += 60_000
            nas.reachable = false
            library.lookSoon(setOf("nas")).await()

            nas.reachable = true
            nas.listed.clear()
            library.freshen("nas")
            library.lookSoon().await()

            assertEquals(listOf("/Books"), nas.listed)
            assertEquals(emptyMap<String, FetchFailure>(), library.looks.value.outOfReach)
        }

    @Test
    fun `a server that stops answering while its books are read isn't asked for the rest`() =
        runTest {
            val books = listOf("One", "Two", "Three", "More/Four")
            books.forEach { book("/Books/$it.epub", title = it.substringAfter('/')) }
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            books.forEach {
                book("/Books/$it.epub", title = it.substringAfter('/') + ", again", modified = 2L)
            }
            val before = setOf("One", "Two", "Three", "Four")

            // Gone between listing a folder and opening its first book, then while reading it, and
            // again on a new connection.
            for ((drop, asked) in
                listOf({ nas.opens = false } to 1, { nas.answers = false } to 2)) {
                drop()
                nas.asked.clear()
                library.lookSoon(setOf("nas")).await()
                assertEquals(asked, nas.asked.size)
                assertEquals(1, nas.asked.distinct().size)
                assertEquals(before, library.titles())
                nas.opens = true
                nas.answers = true
            }

            library.lookSoon(setOf("nas")).await()
            assertEquals(before.map { "$it, again" }.toSet(), library.titles())
        }

    @Test
    fun `a connection lost once while a book's read is made again, to read it and the rest`() =
        runTest {
            val books = listOf("One", "Two", "Three")
            books.forEach { book("/Books/$it.epub", title = it) }
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            // Part-way through the first book read.
            nas.drops += 100L

            library.lookSoon(setOf("nas")).await()

            assertEquals(books.toSet(), library.titles())
            assertEquals(emptyMap<String, FetchFailure>(), library.looks.value.outOfReach)
            assertEquals(4, nas.asked.size)
        }

    @Test
    fun `a book's details are read again alone, and a connection lost meanwhile leaves that for next time`() =
        runTest {
            val creators =
                "<dc:creator>Arthur Conan Doyle</dc:creator><dc:creator>Joseph Bell</dc:creator>"
            // Big enough that the samples that fingerprint it are more than its details take.
            val cover = Random(2).nextBytes(2 * 1024 * 1024)
            val file = File(folder.newFolder(), "book.epub")
            Samples.epub(file, title = "A Study in Scarlet", creators = creators, cover = cover)
            nas.put("/Books/Study.epub", file.readBytes())
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            val study = library.shelved.first().single().book.fingerprint
            database.asBefore(study, "Arthur Conan Doyle")

            nas.answers = false
            library.lookSoon(setOf("nas")).await()

            assertEquals(listOf(study), database.library().rereads())
            assertEquals(listOf("Arthur Conan Doyle"), authorsOf(study))

            nas.answers = true
            nas.opened.clear()
            library.lookSoon(setOf("nas")).await()

            assertEquals(listOf("Arthur Conan Doyle", "Joseph Bell"), authorsOf(study))
            assertEquals(emptyList<String>(), database.library().rereads())
            // Its details alone: not its cover, nor the five samples of it that fingerprint it.
            assertTrue(nas.read < 5 * 64 * 1024)
        }

    private suspend fun authorsOf(fingerprint: String) =
        database
            .library()
            .authors()
            .first()
            .filter { it.fingerprint == fingerprint }
            .map {
                it.name
            }

    /** A book whose cover is more than a server's book is read for in place. */
    private fun bigBook(): ByteArray {
        val cover = Random(1).nextBytes(17 * 1024 * 1024)
        val file = File(folder.newFolder(), "book.epub")
        return Samples.epub(file, title = "The Big One", cover = cover).readBytes()
    }

    @Test
    fun `a book too big to read in place leaves its server to be asked for the next`() = runTest {
        nas.put("/Books/A big one.epub", bigBook())
        book("/Books/B small one.epub", title = "Small")
        val library = library()
        library.addFolders(listOf("server:nas/Books"))

        library.lookSoon(setOf("nas")).await()

        assertEquals(2, nas.asked.size)
        assertEquals(2, library.shelvedPaths().size)
        assertTrue("Small" in library.titles())
    }

    @Test
    fun `folders are looked through 32 deep, so a walk round and round still ends`() = runTest {
        book("/Books/1/2/3/Near.epub", title = "Near")
        book("/Books" + (1..40).joinToString("") { "/$it" } + "/Far.epub", title = "Far")
        val library = library()
        library.addFolders(listOf("server:nas/Books"))

        library.lookSoon(setOf("nas")).await()

        assertEquals(setOf("Near"), library.titles())
        assertEquals(33, nas.listed.size)
    }

    @Test
    fun `a server's PDF waits until the reader has no PDF open, then joins the library`() =
        runTest {
            nas.put("/Books/Atlas.pdf", "Not really a PDF".toByteArray())
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            openPdfs.opened()

            library.lookSoon(setOf("nas")).await()
            assertEquals(emptySet<String>(), library.shelvedPaths())
            assertEquals(emptyList<Any>(), nas.opened)

            openPdfs.closed()
            library.shelved.first { it.isNotEmpty() }
            assertEquals(setOf("Atlas"), library.titles())
        }

    @Test
    fun `a link back up to a folder it's in is walked through once`() = runTest {
        book("/Books/Moby-Dick.epub")
        nas.link("/Books/Sub/Up", "/Books")
        val library = library()
        library.addFolders(listOf("server:nas/Books"))

        library.lookSoon(setOf("nas")).await()

        assertEquals(setOf("server:nas/Books/Moby-Dick.epub"), library.shelvedPaths())
    }

    @Test
    fun `a link back up to the server's top folder is walked through once`() = runTest {
        book("/Books/Moby-Dick.epub")
        nas.link("/Books/Again", "/Books")
        val library = library()
        library.addFolders(listOf("server:nas"))

        library.lookSoon(setOf("nas")).await()

        assertEquals(setOf("server:nas/Books/Moby-Dick.epub"), library.shelvedPaths())
        // Known by what identifies it: the link isn't even listed.
        assertEquals(listOf("/", "/Books"), nas.listed)
    }

    @Test
    fun `a loop the server doesn't show as a link is walked through once`() = runTest {
        book("/Books/Moby-Dick.epub")
        book("/Books/Novels/Typee.epub", title = "Typee")
        nas.junction("/Books/Novels/Back to Books", "/Books")
        val library = library()
        library.addFolders(listOf("server:nas/Books"))

        library.lookSoon(setOf("nas")).await()

        assertEquals(
            setOf("server:nas/Books/Moby-Dick.epub", "server:nas/Books/Novels/Typee.epub"),
            library.shelvedPaths(),
        )
    }

    @Test
    fun `nested folders that only look alike are walked through`() = runTest {
        nas.put("/Comics/Batman/Thumbs.db", byteArrayOf(1), modified = 5L)
        nas.put("/Comics/Batman/Batman/Thumbs.db", byteArrayOf(1), modified = 5L)
        book("/Comics/Batman/Batman/Batman/Year One.epub", title = "Year One")
        val library = library()
        library.addFolders(listOf("server:nas/Comics"))

        library.lookSoon(setOf("nas")).await()

        assertEquals(setOf("Year One"), library.titles())
    }

    @Test
    fun `a folder taken for a loop keeps the books found in it before`() = runTest {
        book("/Comics/B/B/B/B/Year One.epub", title = "Year One")
        val library = library()
        library.addFolders(listOf("server:nas/Comics"))
        library.lookSoon(setOf("nas")).await()
        assertEquals(setOf("Year One"), library.titles())

        // Three nested folders alike, each holding the next and a file alike, look like a loop.
        listOf("/Comics/B", "/Comics/B/B", "/Comics/B/B/B").forEach {
            nas.put("$it/Thumbs.db", byteArrayOf(1), modified = 5L)
        }
        library.lookSoon(setOf("nas")).await()

        assertEquals(setOf("Year One"), library.titles())
    }

    @Test
    fun `a link beside the folder it leads to shelves its books both ways, and keeps them`() =
        runTest {
            book("/Books/A/Dune.epub", title = "Dune")
            nas.link("/Books/0-Dune", "/Books/A")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            val both = setOf("server:nas/Books/A/Dune.epub", "server:nas/Books/0-Dune/Dune.epub")

            library.lookSoon(setOf("nas")).await()
            assertEquals(both, library.shelvedPaths())

            library.lookSoon(setOf("nas")).await()
            assertEquals(both, library.shelvedPaths())
            assertEquals(1, library.countOn("nas").first())
        }

    @Test
    fun `a link to a folder elsewhere is followed`() = runTest {
        book("/Elsewhere/Typee.epub", title = "Typee")
        nas.link("/Books/Typee", "/Elsewhere")
        val library = library()
        library.addFolders(listOf("server:nas/Books"))

        library.lookSoon(setOf("nas")).await()

        assertEquals(setOf("server:nas/Books/Typee/Typee.epub"), library.shelvedPaths())
    }

    @Test
    fun `a file that won't read is tried again each look, and the books after it are still read`() =
        runTest {
            nas.put("/Books/A.epub", ByteArray(1000))
            nas.unreadable["/Books/A.epub"] = IOException("Input/output error")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))

            for (title in listOf("B", "C", "D")) {
                book("/Books/$title.epub", title = title)
                library.lookSoon(setOf("nas")).await()
            }

            assertEquals(setOf("B", "C", "D"), library.titles())
            assertEquals(3, nas.asked.count { it == "/Books/A.epub" })
        }

    @Test
    fun `a read that fails with a library's own error is that file's failure alone`() = runTest {
        nas.put("/Books/A.epub", ByteArray(1000))
        nas.unreadable["/Books/A.epub"] =
            IllegalStateException("Could not retrieve data for pending read request")
        book("/Books/B.epub", title = "B")
        val library = library()
        library.addFolders(listOf("server:nas/Books"))

        library.lookSoon(setOf("nas")).await()

        assertEquals(setOf("B"), library.titles())
    }

    @Test
    fun `a look that fails says so, still answers those waiting, and the next one runs`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            val reported = mutableListOf<Throwable>()
            val scope =
                CoroutineScope(
                    backgroundScope.coroutineContext +
                        SupervisorJob(backgroundScope.coroutineContext.job) +
                        CoroutineExceptionHandler { _, e -> reported += e }
                )
            var broken = true
            val library =
                library(scope) { id ->
                    check(!broken) { "A bug" }
                    server.takeIf { it.id == id }
                }
            library.addFolders(listOf("server:nas/Books"))

            library.lookSoon(setOf("nas")).await()
            assertEquals(FailedLook(setOf("nas")), library.looks.value.failed)
            // A look at the device alone doesn't clear the server's failure.
            library.lookSoon().await()
            assertEquals(FailedLook(setOf("nas")), library.looks.value.failed)

            broken = false
            library.lookSoon(setOf("nas")).await()
            assertEquals(setOf("Moby-Dick"), library.titles())
            assertNull(library.looks.value.failed)
            // The library dealt with it: nothing was left for the scope to report.
            assertEquals(emptyList<Throwable>(), reported)
        }

    @Test
    fun `a look that couldn't finish on a server is forgotten once the server's removed`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            nas.bug = IllegalStateException("A bug")
            library.lookSoon(setOf("nas")).await()
            assertEquals(FailedLook(setOf("nas")), library.looks.value.failed)

            library.removeServer("nas")
            library.lookSoon().await()

            assertNull(library.looks.value.failed)
        }

    @Test
    fun `a look cut short from within is a failure, and logged`() = runTest {
        book("/Books/Moby-Dick.epub")
        val library = library()
        library.addFolders(listOf("server:nas/Books"))
        nas.bug = CancellationException("Cut short")

        library.lookSoon(setOf("nas")).await()

        assertEquals(FailedLook(setOf("nas")), library.looks.value.failed)
        assertTrue(ShadowLog.getLogsForTag("Kendai").any { it.throwable is CancellationException })
    }

    @Test
    fun `how a look went is noted before it's done, so it's never done with an old failure`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            nas.bug = IllegalStateException("A bug")
            library.lookSoon(setOf("nas")).await()
            assertEquals(FailedLook(setOf("nas")), library.looks.value.failed)
            nas.bug = null
            val failedWhenDone = mutableListOf<FailedLook?>()
            backgroundScope.launch(Dispatchers.Unconfined) {
                library.looks.drop(1).collect {
                    if (it.finding == null) failedWhenDone += it.failed
                }
            }

            library.lookSoon(setOf("nas")).await()

            assertEquals(listOf<FailedLook?>(null), failedWhenDone)
        }

    @Test
    fun `a server's PDFs wait for the reader in one place, however many looks they wait through`() =
        runTest {
            nas.put("/Books/Atlas.pdf", "Not really a PDF".toByteArray())
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            openPdfs.opened()
            library.lookSoon(setOf("nas")).await()
            val waiting = backgroundScope.coroutineContext.job.children.count()

            repeat(3) { library.lookSoon(setOf("nas")).await() }

            assertEquals(waiting, backgroundScope.coroutineContext.job.children.count())
            openPdfs.closed()
            library.shelved.first { it.isNotEmpty() }
        }

    @Test
    fun `removing a server takes its folders and books out of the library`() = runTest {
        book("/Books/Moby-Dick.epub")
        val library = library()
        library.addFolders(listOf("server:nas/Books", "${folder.root.path}/Books"))
        library.lookSoon(setOf("nas")).await()
        assertEquals(1, library.foldersOn("nas"))

        library.removeServer("nas")

        assertEquals(0, library.foldersOn("nas"))
        assertEquals(emptySet<String>(), library.shelvedPaths())
        assertEquals(1, library.folders.first().size)
    }

    @Test
    fun `removing a server frees the room of its books kept offline that are on no other server`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            book("/Books/Emma.epub", title = "Emma")
            book("/Comics/Nemo.epub", title = "Little Nemo")
            val library = library(serverOf = { id -> server.copy(id = id) })
            // The attic, which the fake reaches as it does the NAS, has Little Nemo too.
            library.addFolders(
                listOf("server:nas/Books", "server:nas/Comics", "server:attic/Comics")
            )
            library.lookSoon(setOf("nas", "attic")).await()
            val books = library.shelved.first().associate { it.book.title to it.book.fingerprint }
            // Emma isn't kept offline.
            kept += setOf(books.getValue("Moby-Dick"), books.getValue("Little Nemo"))
            assertEquals(1, library.heldOn("nas").kept)

            library.removeServer("nas")

            assertEquals(listOf(books.getValue("Moby-Dick")), freed)
            assertEquals(setOf("server:attic/Comics/Nemo.epub"), library.shelvedPaths())
        }

    @Test
    fun `a server removed frees its books kept offline, whatever a look puts back on it`() =
        runTest {
            book("/Books/Moby-Dick.epub")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            val moby = library.shelved.first().single().book.fingerprint
            kept += moby
            // A look that read the library's folders before the server went puts a file back.
            val old = "server:nas/Old"
            database.library().putCopy(CopyEntity("$old/Moby-Dick.epub", moby, old, 1, 1))

            library.removeServer("nas")

            assertEquals(listOf(moby), freed)
        }

    @Test
    fun `a new share frees the books kept offline that a look at it doesn't find again`() =
        runTest {
            val moby = Samples.epub(File(folder.newFolder(), "book.epub")).readBytes()
            nas.put("/Books/Moby-Dick.epub", moby, 1L)
            book("/Books/Emma.epub", title = "Emma")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            val books = library.shelved.first().associate { it.book.title to it.book.fingerprint }
            kept += books.values
            assertEquals(2, library.heldOn("nas").kept)

            library.changeShare("nas")
            library.lookSoon().await()
            assertEquals(emptySet<String>(), library.shelvedPaths())
            // They wait for a look at the new share, which has Moby-Dick in another folder.
            assertEquals(emptyList<String>(), freed)
            assertEquals(2, library.heldOn("nas").kept)
            nas.put("/Shelf/Moby-Dick.epub", moby, 1L)
            library.addFolders(listOf("server:nas/Shelf"))
            nas.reachable = false
            library.lookSoon(setOf("nas")).await()
            assertEquals(emptyList<String>(), freed)

            nas.reachable = true
            library.lookSoon(setOf("nas")).await()

            assertEquals(listOf(books.getValue("Emma")), freed)
            assertEquals(setOf(books.getValue("Moby-Dick")), kept)
        }

    @Test
    fun `books kept offline from an old share wait for the new one, after a restart too`() =
        runTest {
            val moby = Samples.epub(File(folder.newFolder(), "book.epub")).readBytes()
            nas.put("/Books/Moby-Dick.epub", moby, 1L)
            book("/Books/Emma.epub", title = "Emma")
            val written = File(folder.root, "old-shares.json")
            val library = library(oldShares = written)
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            val books = library.shelved.first().associate { it.book.title to it.book.fingerprint }
            kept += books.values
            library.changeShare("nas")

            // Android ends kendai before a look at the new share, which has Moby-Dick elsewhere.
            nas.put("/Shelf/Moby-Dick.epub", moby, 1L)
            val after = library(oldShares = written)
            assertEquals(2, after.heldOn("nas").kept)
            after.addFolders(listOf("server:nas/Shelf"))
            after.lookSoon(setOf("nas")).await()

            assertEquals(listOf(books.getValue("Emma")), freed)
            assertEquals(setOf(books.getValue("Moby-Dick")), kept)
            assertEquals(emptySet<String>(), KeptFromOldShares(written, Dispatchers.IO).of("nas"))
        }

    @Test
    fun `books kept offline wait for the newest share, should it change again during a look`() =
        runTest {
            book("/Books/Emma.epub", title = "Emma")
            val arrived = CompletableDeferred<Unit>()
            val answer = CompletableDeferred<Unit>()
            // A look at the new share, held up as it lists a folder there.
            val slow =
                object : FileSystem by nas {
                    override suspend fun list(path: String): List<Entry> {
                        if (path == "/Shelf") {
                            arrived.complete(Unit)
                            answer.await()
                        }
                        return nas.list(path)
                    }
                }
            val library = library(files = slow)
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            kept += library.shelved.first().single().book.fingerprint
            library.changeShare("nas")
            nas.folder("/Shelf")
            library.addFolders(listOf("server:nas/Shelf"))
            val look = library.lookSoon(setOf("nas"))
            arrived.await()

            // Changed again before the look's done: what it found may be of either share.
            library.changeShare("nas")
            answer.complete(Unit)
            look.await()

            assertEquals(emptyList<String>(), freed)
            assertEquals(1, library.heldOn("nas").kept)
        }

    @Test
    fun `a server's books are counted once, and those also on the device don't leave with it`() =
        runTest {
            val moby = Samples.epub(File(folder.newFolder(), "book.epub")).readBytes()
            val emma =
                Samples.epub(File(folder.newFolder(), "book.epub"), title = "Emma").readBytes()
            nas.put("/Books/Moby-Dick.epub", moby, 1L)
            nas.put("/Books/Old/Moby-Dick.epub", moby, 1L)
            nas.put("/Books/Emma.epub", emma, 1L)
            File(folder.newFolder("Books"), "Emma.epub").writeBytes(emma)
            val library = library()
            library.addFolders(listOf("server:nas/Books", "${folder.root.path}/Books"))
            library.lookSoon(setOf("nas")).await()

            assertEquals(
                ServerLibrary.Held(folders = 1, books = 2, leaving = 1),
                library.heldOn("nas"),
            )
            assertEquals(2, library.countOn("nas").first())
        }
}
