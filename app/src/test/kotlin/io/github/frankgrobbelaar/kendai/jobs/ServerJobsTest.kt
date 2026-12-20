package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.CleanProgress
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.Piece
import io.github.frankgrobbelaar.kendai.cleanup.PlannedPage
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.Sink
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Converting and cleaning up a server's books, and saving them on the server. */
// Under Robolectric, as a job that stops in a way nobody foresaw is noted down in Android's log.
@RunWith(RobolectricTestRunner::class)
// The test scheduler's advanceUntilIdle, to run jobs to where they wait.
@OptIn(ExperimentalCoroutinesApi::class)
class ServerJobsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val kept by lazy { temporary.newFolder("jobs") }

    /** Cleans a book up by writing a line, keeping its pages in order. */
    private val cleaner = Cleaner { source, _, cleanup, to, progress ->
        progress(CleanProgress(0.5f))
        to.writeText("Cleaned up ${source.name}")
        cleanup.pages.map { Piece(it.page) }
    }
    private val shelved = mutableListOf<Pair<JobBook, SavedBook>>()
    private val changed = mutableListOf<String>()

    /** The books whose files the jobs said were deleted. */
    private val deleted = mutableListOf<JobBook>()
    private val filed =
        object : FileShelf {
            override suspend fun deleted(book: JobBook) {
                deleted += book
            }

            override suspend fun placed(book: JobBook, to: Entry, copied: Boolean) = Unit

            override fun done(paths: Collection<String>) = Unit
        }

    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    /** What connecting to the NAS gets: its files, unless a test has it otherwise. */
    private var nasFiles: FileSystem = nas
    private val locations by lazy {
        Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { nasFiles })
    }

    private val offlineFolder by lazy { temporary.newFolder("offline") }
    private val cacheFolder by lazy { temporary.newFolder("fetched") }

    /** The books kept offline, and those fetched to be read, as the latest [jobs] keep them. */
    private lateinit var offline: FetchedBooks
    private lateinit var fetched: FetchedBooks

    /** A book on the NAS in its Books folder, holding [bytes]. */
    private fun onNas(name: String, bytes: ByteArray = name.toByteArray()): JobBook {
        nas.put("/Books/$name", bytes)
        val fingerprint = Fingerprint.of(CountingSource(bytes))
        return JobBook(
            "server:nas/Books/$name",
            name.substringBeforeLast('.'),
            fingerprint,
            bytes.size.toLong(),
            modified = 1,
        )
    }

    /** The NAS, whose files do [what] once, as a read first reaches byte [byte] of one. */
    private fun doingAt(byte: Long, what: () -> Unit): FileSystem =
        object : FileSystem by nas {
            private var done = false

            override suspend fun open(path: String): Source {
                val source = nas.open(path)
                // Not by delegation, which would pass its stream on to the source's.
                return object : Source {
                    override val size = source.size

                    override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
                        if (position >= byte && !done) {
                            done = true
                            what()
                        }
                        return source.read(position, into, at, length)
                    }

                    override fun close() = source.close()
                }
            }
        }

    /**
     * Jobs on the test's scheduler, in a scope of their own: the test scheduler runs a background
     * scope's work only alongside the test's own.
     */
    private fun TestScope.jobs(scope: CoroutineScope = scopeOnTest()): Jobs {
        val io = StandardTestDispatcher(testScheduler)
        offline = FetchedBooks(offlineFolder, locations, allocate = { _, _ -> }, io = io)
        fetched = FetchedBooks(cacheFolder, locations, allocate = { _, _ -> }, io = io)
        return Jobs(
            scope = scope,
            folder = kept,
            converter = FakeConverter(),
            shelf = { book, saved, _, _ -> shelved += book to saved },
            offline = offline,
            cleaner = cleaner,
            onChanged = { changed += it },
            io = io,
            files = locations,
            filed = filed,
            fetched = fetched,
        )
    }

    /**
     * A Clean up of Scan.pdf on the NAS, which [jobs] saved in its place as far as "Scan (1).pdf",
     * the server's answer lost as it took that name, and the server back in reach: its id.
     */
    private suspend fun TestScope.leftBesideScan(jobs: Jobs): Long {
        val scan = onNas("Scan.pdf")
        val id =
            jobs.cleanUp(scan, Cleanup(Fixes(), pages = listOf(PlannedPage(0))), BookFormat.Pdf)
        advanceUntilIdle()
        nas.answersLost += "/Books/Scan (1).pdf"
        nas.outOfReachOnceLost = true
        assertEquals(SaveOutcome.Failed(SaveFailure.OutOfReach), jobs.save(id, Saving.Replace))
        nas.reachable = true
        return id
    }

    private fun TestScope.scopeOnTest() =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    private fun Jobs.job(id: Long): Job = all.value.single { it.id == id }

    private fun text(path: String) = nas.bytesOf(path)?.decodeToString()

    @Test
    fun `a server's book is converted and saved next to it on its server`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")

        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(id).status)
        val outcome = jobs.save(id, Saving.NewFiles())

        assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
        assertEquals("EPUB of Kokoro.fb2", text("/Books/Kokoro.epub"))
        assertEquals(setOf("/Books/Kokoro.fb2", "/Books/Kokoro.epub"), nas.paths)
        val saved = shelved.single().second
        assertEquals("server:nas/Books/Kokoro.epub", saved.path)
        val epub = "EPUB of Kokoro.fb2".toByteArray()
        assertEquals(Fingerprint.of(CountingSource(epub)), saved.fingerprint)
        // Fetched into the cache, where the reader finds it too, as it does the book saved.
        assertEquals(setOf(kokoro.fingerprint, saved.fingerprint), fetched.fingerprints.value)
        assertEquals(listOf(saved), (outcome as SaveOutcome.Saved).books)
    }

    @Test
    fun `a book kept offline is converted from its copy, without fetching it again`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        jobs.keepOffline(listOf(kokoro), from = "NAS")
        advanceUntilIdle()
        val read = nas.read

        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()

        assertEquals(Job.Status.Ready, jobs.job(id).status)
        assertEquals(read, nas.read)
        assertTrue(fetched.fingerprints.value.isEmpty())
    }

    @Test
    fun `a cleaned-up server book replaces its original under its name`() = runTest {
        val jobs = jobs()
        val scan = onNas("Scan.pdf")
        val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))

        val id = jobs.cleanUp(scan, cleanup, BookFormat.Pdf)
        advanceUntilIdle()
        val outcome = jobs.save(id, Saving.Replace)

        assertEquals(listOf("server:nas/Books/Scan.pdf"), outcome.savedAs)
        assertEquals(setOf("/Books/Scan.pdf"), nas.paths)
        assertEquals("Cleaned up Scan.pdf", text("/Books/Scan.pdf"))
        assertEquals(Job.Status.Saved, jobs.job(id).status)
    }

    @Test
    fun `replacing a server's book with one in another format removes the original`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")

        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        val outcome = jobs.save(id, Saving.Replace)

        assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
        assertEquals(setOf("/Books/Kokoro.epub"), nas.paths)
    }

    @Test
    fun `a book kept offline that's replaced is kept offline as the new book`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        jobs.keepOffline(listOf(kokoro), from = "NAS")
        advanceUntilIdle()
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.Replace)

        val saved = (outcome as SaveOutcome.Saved).books.single()
        assertTrue(saved.fingerprint in offline.fingerprints.value)
        // Its original is gone from its server, as if deleted, which frees its room offline.
        assertEquals(listOf(kokoro), deleted)
        assertTrue(fetched.fingerprints.value.isEmpty())
    }

    @Test
    fun `a book kept offline that changed on its server is converted as kept, and stays kept`() =
        runTest {
            val jobs = jobs()
            val kokoro = onNas("Kokoro.fb2")
            jobs.keepOffline(listOf(kokoro), from = "NAS")
            advanceUntilIdle()
            nas.put("/Books/Kokoro.fb2", "Kokoro, revised".toByteArray())
            val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
            advanceUntilIdle()

            val outcome = jobs.save(id, Saving.NewFiles())

            // Converted from its copy kept offline, the book the library knew, so not taken for
            // the book as it is now.
            assertTrue(changed.isEmpty())
            val saved = (outcome as SaveOutcome.Saved).books.single()
            assertTrue(saved.fingerprint in offline.fingerprints.value)
            assertTrue(fetched.fingerprints.value.isEmpty())
        }

    @Test
    fun `a server's book that changed after it was converted isn't replaced`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        nas.put("/Books/Kokoro.fb2", "Kokoro, revised".toByteArray())

        val outcome = jobs.save(id, Saving.Replace)

        assertEquals(SaveOutcome.Failed(SaveFailure.Changed), outcome)
        assertEquals(setOf("/Books/Kokoro.fb2"), nas.paths)
        assertEquals(Job.Status.Ready, jobs.job(id).status)
    }

    @Test
    fun `a server out of reach as a book is saved fails, and saving again saves it`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        nas.reachable = false

        assertEquals(SaveOutcome.Failed(SaveFailure.OutOfReach), jobs.save(id, Saving.NewFiles()))
        assertEquals(Job.Status.Ready, jobs.job(id).status)

        nas.reachable = true
        val outcome = jobs.save(id, Saving.NewFiles())
        assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
    }

    @Test
    fun `a connection that drops as a book is written leaves nothing half-written`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        nas.writeDrops += 4

        assertEquals(SaveOutcome.Failed(SaveFailure.OutOfReach), jobs.save(id, Saving.Replace))
        assertEquals(setOf("/Books/Kokoro.fb2"), nas.paths)

        val outcome = jobs.save(id, Saving.Replace)
        assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
        assertEquals(setOf("/Books/Kokoro.epub"), nas.paths)
    }

    @Test
    fun `a cleaned-up server book whose original has gone is saved in its place all the same`() =
        runTest {
            val jobs = jobs()
            val scan = onNas("Scan.pdf")
            val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))
            val id = jobs.cleanUp(scan, cleanup, BookFormat.Pdf)
            advanceUntilIdle()
            nas.remove("/Books/Scan.pdf")

            val outcome = jobs.save(id, Saving.Replace)

            assertEquals(listOf("server:nas/Books/Scan.pdf"), outcome.savedAs)
            assertEquals(setOf("/Books/Scan.pdf"), nas.paths)
            assertEquals("Cleaned up Scan.pdf", text("/Books/Scan.pdf"))
        }

    @Test
    fun `a server's book that changes as its new file is copied there isn't replaced`() = runTest {
        val kokoro = onNas("Kokoro.fb2")
        nasFiles =
            object : FileSystem by nas {
                override suspend fun create(path: String): Sink {
                    nas.put("/Books/Kokoro.fb2", "Kokoro, revised".toByteArray())
                    return nas.create(path)
                }
            }
        val jobs = jobs()
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.Replace)

        assertEquals(SaveOutcome.Failed(SaveFailure.Changed), outcome)
        assertEquals(setOf("/Books/Kokoro.fb2"), nas.paths)
        assertEquals("Kokoro, revised", text("/Books/Kokoro.fb2"))
    }

    @Test
    fun `an original deleted with its answer lost on the way leaves the new book saved`() =
        runTest {
            val jobs = jobs()
            val kokoro = onNas("Kokoro.fb2")
            val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
            advanceUntilIdle()
            nas.answersLost += "/Books/Kokoro.fb2"

            val outcome = jobs.save(id, Saving.Replace)

            assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
            assertEquals(setOf("/Books/Kokoro.epub"), nas.paths)
        }

    @Test
    fun `a book given its name with the answer lost on the way is saved under that name`() =
        runTest {
            val jobs = jobs()
            val scan = onNas("Scan.pdf")
            val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))
            val id = jobs.cleanUp(scan, cleanup, BookFormat.Pdf)
            advanceUntilIdle()
            // The copy given a numbered name, the original deleted, and the copy given its name.
            nas.answersLost += listOf("/Books/Scan (1).pdf", "/Books/Scan.pdf", "/Books/Scan.pdf")

            val outcome = jobs.save(id, Saving.Replace)

            assertEquals(listOf("server:nas/Books/Scan.pdf"), outcome.savedAs)
            assertEquals(setOf("/Books/Scan.pdf"), nas.paths)
            assertEquals("Cleaned up Scan.pdf", text("/Books/Scan.pdf"))
            assertTrue(nas.answersLost.isEmpty())
        }

    @Test
    fun `saving again after a server stops answering as the original goes saves the book once`() =
        runTest {
            val scan = onNas("Scan.pdf")
            val jobs = jobs()
            val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))
            val id = jobs.cleanUp(scan, cleanup, BookFormat.Pdf)
            advanceUntilIdle()
            // The original deleted, with the answer lost on the way, and the server out of reach.
            nas.answersLost += "/Books/Scan.pdf"
            nas.outOfReachOnceLost = true

            assertEquals(SaveOutcome.Failed(SaveFailure.OutOfReach), jobs.save(id, Saving.Replace))
            assertEquals(setOf("/Books/Scan (1).pdf"), nas.paths)
            nas.reachable = true
            val outcome = jobs.save(id, Saving.Replace)

            assertEquals(listOf("server:nas/Books/Scan.pdf"), outcome.savedAs)
            assertEquals(setOf("/Books/Scan.pdf"), nas.paths)
            assertEquals("Cleaned up Scan.pdf", text("/Books/Scan.pdf"))
        }

    @Test
    fun `saving again after a server stops answering as the book takes its name saves it once`() =
        runTest {
            val scan = onNas("Scan.pdf")
            val jobs = jobs()
            val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))
            val id = jobs.cleanUp(scan, cleanup, BookFormat.Pdf)
            advanceUntilIdle()
            // Named beside its original, with the answer lost on the way, and the server out of
            // reach, so the rename can't be told to have gone through.
            nas.answersLost += "/Books/Scan (1).pdf"
            nas.outOfReachOnceLost = true

            assertEquals(SaveOutcome.Failed(SaveFailure.OutOfReach), jobs.save(id, Saving.Replace))
            assertEquals(setOf("/Books/Scan.pdf", "/Books/Scan (1).pdf"), nas.paths)
            nas.reachable = true
            val outcome = jobs.save(id, Saving.Replace)

            assertEquals(listOf("server:nas/Books/Scan.pdf"), outcome.savedAs)
            assertEquals(setOf("/Books/Scan.pdf"), nas.paths)
            assertEquals("Cleaned up Scan.pdf", text("/Books/Scan.pdf"))
        }

    @Test
    fun `a book left beside its original, deleted before the next save, is saved again`() =
        runTest {
            val jobs = jobs()
            val id = leftBesideScan(jobs)
            nas.remove("/Books/Scan (1).pdf")

            val outcome = jobs.save(id, Saving.Replace)

            assertEquals(listOf("server:nas/Books/Scan.pdf"), outcome.savedAs)
            assertEquals(setOf("/Books/Scan.pdf"), nas.paths)
            assertEquals("Cleaned up Scan.pdf", text("/Books/Scan.pdf"))
        }

    @Test
    fun `a book left beside its original, replaced by another before the next save, is saved again`() =
        runTest {
            val jobs = jobs()
            val id = leftBesideScan(jobs)
            // As long as the book, so only what's in it tells them apart.
            nas.put("/Books/Scan (1).pdf", "Cleaned up Scan.PDF".toByteArray())

            val outcome = jobs.save(id, Saving.Replace)

            assertEquals(listOf("server:nas/Books/Scan.pdf"), outcome.savedAs)
            assertEquals(setOf("/Books/Scan.pdf", "/Books/Scan (1).pdf"), nas.paths)
            assertEquals("Cleaned up Scan.pdf", text("/Books/Scan.pdf"))
            assertEquals("Cleaned up Scan.PDF", text("/Books/Scan (1).pdf"))
        }

    @Test
    fun `a Clean up stopped as its book changed on its server says so again without fetching it`() =
        runTest {
            val jobs = jobs()
            val scan = onNas("Scan.pdf")
            nas.put("/Books/Scan.pdf", "Scan.pdf, written again".toByteArray(), modified = 2)
            val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))
            val id = jobs.cleanUp(scan, cleanup, BookFormat.Pdf)
            // Pages made of the book as it was, by a run paused before it changed.
            File(kept, "$id/made/${scan.fingerprint}").mkdirs()
            advanceUntilIdle()

            assertEquals(mapOf(scan.path to ConvertFailure.Changed), jobs.job(id).failures)
            assertFalse(File(kept, "$id/made").exists())
            val read = nas.read
            jobs.retry(id)
            advanceUntilIdle()

            assertEquals(mapOf(scan.path to ConvertFailure.Changed), jobs.job(id).failures)
            assertEquals(read, nas.read)
        }

    @Test
    fun `a new book whose name's answer is lost isn't saved twice`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        nas.answersLost += "/Books/Kokoro.epub"
        nas.outOfReachOnceLost = true

        assertEquals(SaveOutcome.Failed(SaveFailure.OutOfReach), jobs.save(id, Saving.NewFiles()))
        nas.reachable = true
        val outcome = jobs.save(id, Saving.NewFiles())

        assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
        assertEquals(setOf("/Books/Kokoro.fb2", "/Books/Kokoro.epub"), nas.paths)
    }

    @Test
    fun `a book named beside its original as kendai stops is carried on with once it starts again`() =
        runTest {
            val closing = scopeOnTest()
            // Stopped once the book has its name beside its original, before that's deleted.
            nasFiles =
                object : FileSystem by nas {
                    override suspend fun delete(path: String) {
                        if (path == "/Books/Scan.pdf" && closing.isActive) closing.cancel()
                        nas.delete(path)
                    }
                }
            val before = jobs(closing)
            val scan = onNas("Scan.pdf")
            val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))
            val id = before.cleanUp(scan, cleanup, BookFormat.Pdf)
            advanceUntilIdle()
            launch { before.save(id, Saving.Replace) }
            advanceUntilIdle()
            assertEquals(setOf("/Books/Scan.pdf", "/Books/Scan (1).pdf"), nas.paths)

            val after = jobs()
            advanceUntilIdle()
            val outcome = after.save(id, Saving.Replace)

            assertEquals(listOf("server:nas/Books/Scan.pdf"), outcome.savedAs)
            assertEquals(setOf("/Books/Scan.pdf"), nas.paths)
            assertEquals("Cleaned up Scan.pdf", text("/Books/Scan.pdf"))
        }

    @Test
    fun `a copy a dropped connection left held open doesn't stop the book being saved again`() =
        runTest {
            val jobs = jobs()
            val kokoro = onNas("Kokoro.fb2")
            val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
            advanceUntilIdle()
            // As an SMB server holds it, for hours.
            nas.holdsDropped = true
            nas.writeDrops += 4

            assertEquals(
                SaveOutcome.Failed(SaveFailure.OutOfReach),
                jobs.save(id, Saving.NewFiles()),
            )
            val held = nas.paths - "/Books/Kokoro.fb2"
            assertEquals(1, held.size)

            val outcome = jobs.save(id, Saving.NewFiles())

            assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
            assertEquals(setOf("/Books/Kokoro.fb2", "/Books/Kokoro.epub") + held, nas.paths)
        }

    @Test
    fun `copies that saves cut short left a day or more ago go as a book is saved there`() =
        runTest {
            val jobs = jobs()
            val kokoro = onNas("Kokoro.fb2")
            // By the server's clock, years behind this device's, as a device's can be ahead of a
            // server's: one an older kendai left, one cut short a day ago, and one another device
            // is writing.
            nas.now = 10 * DAY
            nas.put("/Books/.kendai-saving.part", ByteArray(3), modified = 2 * DAY)
            nas.put("/Books/.kendai-saving.4e5f6a7b.part", ByteArray(3), modified = 9 * DAY - 1)
            val writing = "/Books/.kendai-saving.0a1b2c3d.part"
            nas.put(writing, ByteArray(3), modified = 10 * DAY - HOUR)
            val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
            advanceUntilIdle()

            jobs.save(id, Saving.NewFiles())

            assertEquals(setOf("/Books/Kokoro.fb2", "/Books/Kokoro.epub", writing), nas.paths)
        }

    @Test
    fun `a save cancelled as it copies a book to its server takes its copy away`() = runTest {
        val scope = scopeOnTest()
        val jobs = jobs(scope)
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        nas.finding = CompletableDeferred()

        launch { jobs.save(id, Saving.NewFiles()) }
        runCurrent()
        assertTrue(nas.paths.any { it.endsWith(".part") })
        scope.cancel()
        advanceUntilIdle()

        assertEquals(setOf("/Books/Kokoro.fb2"), nas.paths)
    }

    @Test
    fun `a name taken on the server is numbered, and one asked for that's taken is refused`() =
        runTest {
            val jobs = jobs()
            nas.caseSensitive = false
            nas.put("/Books/kokoro.epub", "Another Kokoro".toByteArray())
            val kokoro = onNas("Kokoro.fb2")
            val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
            advanceUntilIdle()

            val taken = jobs.save(id, Saving.NewFiles(name = "KOKORO"))
            assertEquals(SaveOutcome.Failed(SaveFailure.NameTaken), taken)

            val outcome = jobs.save(id, Saving.NewFiles())
            assertEquals(listOf("server:nas/Books/Kokoro (1).epub"), outcome.savedAs)
            assertEquals("Another Kokoro", text("/Books/kokoro.epub"))
        }

    @Test
    fun `a book saved into a folder on the server goes there`() = runTest {
        val jobs = jobs()
        nas.folder("/Converted")
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.NewFiles(folder = "server:nas/Converted"))

        assertEquals(listOf("server:nas/Converted/Kokoro.epub"), outcome.savedAs)
        assertEquals("EPUB of Kokoro.fb2", text("/Converted/Kokoro.epub"))
    }

    @Test
    fun `a server's book that can't be fetched stops its job, saying why`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        val gone = JobBook("server:nas/Books/Gone.fb2", "Gone", "0123", size = 10)
        nas.reachable = false

        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertEquals(mapOf(kokoro.path to ConvertFailure.NotFetched), jobs.job(id).failures)

        nas.reachable = true
        val other = jobs.convert(listOf(gone), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(mapOf(gone.path to ConvertFailure.Missing), jobs.job(other).failures)
    }

    @Test
    fun `a book changed on its server since the library looked is converted, and it looks`() =
        runTest {
            val jobs = jobs()
            val kokoro = onNas("Kokoro.fb2").copy(fingerprint = "0123")

            val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
            advanceUntilIdle()

            assertEquals(Job.Status.Ready, jobs.job(id).status)
            assertEquals(listOf("nas"), changed)
        }

    @Test
    fun `a book changed on its server since the library looked is the book it replaces`() =
        runTest {
            val jobs = jobs()
            val kokoro = onNas("Kokoro.fb2").copy(fingerprint = "0123")
            val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
            advanceUntilIdle()

            val outcome = jobs.save(id, Saving.Replace)

            assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
            assertEquals(setOf("/Books/Kokoro.epub"), nas.paths)
            // Its places come from the book as it was converted.
            val now = Fingerprint.of(CountingSource("Kokoro.fb2".toByteArray()))
            assertEquals(now, shelved.single().first.fingerprint)
        }

    @Test
    fun `a server's book changed since its clean-up was set up stops it, and the library looks`() =
        runTest {
            val jobs = jobs()
            val scan = onNas("Scan.pdf").copy(fingerprint = "0123")
            val guide = onNas("Walkthrough.txt").copy(fingerprint = "4567")

            val cleaned =
                jobs.cleanUp(scan, Cleanup(Fixes(), listOf(PlannedPage(0))), BookFormat.Pdf)
            val converted = jobs.convertGuide(guide, TextEncoding.ShiftJis)
            advanceUntilIdle()

            assertEquals(Job.Status.Stopped, jobs.job(cleaned).status)
            assertEquals(mapOf(scan.path to ConvertFailure.Changed), jobs.job(cleaned).failures)
            assertEquals(mapOf(guide.path to ConvertFailure.Changed), jobs.job(converted).failures)
            assertEquals(listOf("nas", "nas"), changed)
        }

    @Test
    fun `a server's book that changes while its clean-up is paused stops it as it resumes`() =
        runTest {
            lateinit var jobs: Jobs
            var id = 0L
            nasFiles = doingAt(MB.toLong()) { jobs.pause(id) }
            jobs = jobs()
            val nemo = onNas("Little Nemo.cbz", Random(1).nextBytes(3 * MB))
            id = jobs.cleanUp(nemo, Cleanup(Fixes(), listOf(PlannedPage(0))), BookFormat.Cbz)
            advanceUntilIdle()
            assertEquals(Job.Status.Paused, jobs.job(id).status)
            nas.put("/Books/Little Nemo.cbz", Random(2).nextBytes(3 * MB))

            jobs.resume(id)
            advanceUntilIdle()

            assertEquals(Job.Status.Stopped, jobs.job(id).status)
            assertEquals(mapOf(nemo.path to ConvertFailure.Changed), jobs.job(id).failures)
        }

    @Test
    fun `a pause as a server's book comes stops at once, and it comes again as the job resumes`() =
        runTest {
            lateinit var jobs: Jobs
            var id = 0L
            var seen: Progress? = null
            nasFiles =
                doingAt(MB.toLong()) {
                    seen = jobs.job(id).progress
                    jobs.pause(id)
                }
            jobs = jobs()
            val nemo = onNas("Little Nemo.cbz", Random(1).nextBytes(3 * MB))
            val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))

            id = jobs.cleanUp(nemo, cleanup, BookFormat.Cbz)
            advanceUntilIdle()
            assertEquals(Job.Status.Paused, jobs.job(id).status)
            val progress = checkNotNull(seen)
            assertTrue(checkNotNull(progress.fetched) in 0.3f..0.34f)
            assertNull(progress.secondsLeft)

            jobs.resume(id)
            advanceUntilIdle()
            assertEquals(Job.Status.Ready, jobs.job(id).status)
            assertEquals(setOf(nemo.fingerprint), fetched.fingerprints.value)
            assertFalse(File(kept, "$id/1.partial").exists())
        }

    private companion object {
        const val MB = 1024 * 1024
        const val HOUR = 60 * 60 * 1000L
        const val DAY = 24 * HOUR
    }
}

/** Where saving put the books, or else what went wrong. */
private val SaveOutcome.savedAs: Any
    get() = (this as? SaveOutcome.Saved)?.files ?: this
