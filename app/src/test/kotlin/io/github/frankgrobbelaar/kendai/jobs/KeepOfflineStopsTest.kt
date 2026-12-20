package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A job keeping books offline, paused or cancelled while its server doesn't answer. */
// Under Robolectric, as a job that stops in a way nobody foresaw is noted down in Android's log.
@RunWith(RobolectricTestRunner::class)
// The test scheduler's advanceUntilIdle, to run jobs to where they wait.
@OptIn(ExperimentalCoroutinesApi::class)
class KeepOfflineStopsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val kept by lazy { temporary.newFolder("jobs") }
    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    /** The server's answer to the first file opened, which comes once it's completed. */
    private val answer = CompletableDeferred<Unit>()

    /** The NAS, whose first file opens only once [answer] comes, as on a link that's gone bad. */
    private val slowToOpen =
        object : FileSystem by nas {
            private var opens = 0

            override suspend fun open(path: String): Source {
                if (opens++ == 0) answer.await()
                return nas.open(path)
            }
        }

    /** The books kept offline, as the latest [jobs] keep them. */
    private lateinit var offline: FetchedBooks

    /** A book on the NAS of [size] made-up bytes, to keep offline. */
    private fun onNas(name: String, size: Int): JobBook {
        val bytes = Random(name.hashCode()).nextBytes(size)
        nas.put("/Books/$name", bytes)
        val fingerprint = Fingerprint.of(CountingSource(bytes))
        return JobBook("server:nas/Books/$name", name.substringBeforeLast('.'), fingerprint)
    }

    /** Jobs on the test's scheduler, in a scope of their own, as kendai would start them. */
    private fun TestScope.jobs(): Jobs {
        val io = StandardTestDispatcher(testScheduler)
        val locations =
            Locations(
                device = DeviceFileSystem(io),
                serverOf = { server },
                connect = { slowToOpen },
            )
        offline =
            FetchedBooks(temporary.newFolder("offline"), locations, allocate = { _, _ -> }, io = io)
        return Jobs(
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            folder = kept,
            converter = FakeConverter(),
            shelf = { _, _, _, _ -> },
            offline = offline,
            io = io,
        )
    }

    private fun Jobs.job(id: Long): Job = all.value.single { it.id == id }

    @Test
    fun `a download paused as its server stops answering pauses at once, and carries on`() =
        runTest {
            val jobs = jobs()
            val nemo = onNas("Little Nemo.cbz", 3 * MB)

            val id = jobs.keepOffline(listOf(nemo), from = "NAS")
            advanceUntilIdle()
            jobs.pause(id)
            advanceUntilIdle()
            assertEquals(Job.Status.Paused, jobs.job(id).status)

            // Resumed, it waits for the call it let go of to be answered, then carries on.
            jobs.resume(id)
            advanceUntilIdle()
            assertEquals(Job.Status.Running, jobs.job(id).status)
            answer.complete(Unit)
            advanceUntilIdle()

            assertEquals(Job.Status.Saved, jobs.job(id).status)
            assertEquals(setOf(nemo.fingerprint), offline.fingerprints.value)
            assertEquals(1, nas.opened.first().second.closes)
        }

    @Test
    fun `a download cancelled as its server stops answering goes at once, leaving nothing`() =
        runTest {
            val jobs = jobs()

            val id = jobs.keepOffline(listOf(onNas("Little Nemo.cbz", 3 * MB)), from = "NAS")
            advanceUntilIdle()
            jobs.cancel(id)
            advanceUntilIdle()
            assertNull(jobs.all.value.find { it.id == id })
            answer.complete(Unit)
            advanceUntilIdle()

            assertFalse(File(kept, id.toString()).exists())
            assertEquals(0L, nas.read)
            assertEquals(emptySet<String>(), offline.fingerprints.value)
        }

    @Test
    fun `Try again carries each book on from its own bytes, whichever comes first`() = runTest {
        answer.complete(Unit)
        val jobs = jobs()
        val kokoro = onNas("Kokoro.epub", MB)
        val nemo = onNas("Little Nemo.cbz", 3 * MB)
        // Kokoro is gone from the server for a while, so Little Nemo starts first, and stops a
        // byte past its first megabyte, however often the connection's made again.
        val bytes = Random("Kokoro.epub".hashCode()).nextBytes(MB)
        nas.remove("/Books/Kokoro.epub")
        repeat(3) { nas.drops += MB + 1L }

        val id = jobs.keepOffline(listOf(kokoro, nemo), from = "NAS")
        advanceUntilIdle()
        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertEquals(mapOf(nemo.path to MB.toLong()), jobs.job(id).partlyDownloaded)

        nas.put("/Books/Kokoro.epub", bytes)
        val before = nas.read
        jobs.retry(id)
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.job(id).status)
        // Kokoro whole, then only what Little Nemo had left, and the 64 KB before it, to check.
        assertEquals(3L * MB + 64 * 1024, nas.read - before)
        assertEquals(setOf(kokoro.fingerprint, nemo.fingerprint), offline.fingerprints.value)
        assertEquals(emptyMap<String, Long>(), jobs.job(id).partlyDownloaded)
    }

    private companion object {
        const val MB = 1024 * 1024
    }
}
