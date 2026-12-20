package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.convert.PdfLocks
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.library.BookFormat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// The test scheduler's advanceUntilIdle, to let each step's PDF be looked at.
@OptIn(ExperimentalCoroutinesApi::class)
class ConvertingTest {
    /** The conversions started: their books' titles, format and passwords by title. */
    private val started = mutableListOf<Triple<List<String>, BookFormat, Map<String, String>>>()

    /** Each locked PDF's password, by its path. */
    private val locked =
        mapOf(
            "/Books/Ledger.pdf" to "open sesame",
            "/Books/Taxes.pdf" to "hunter2",
            "server:nas/Books/Ledger.pdf" to "open sesame",
        )

    /** What's asked of the PDFs, held until the test lets it go, while [holding]. */
    private var holding: CompletableDeferred<Unit>? = null

    /** The paths of PDFs that fail to open, as none should, and what failed, as it's reported. */
    private val failing = mutableSetOf<String>()
    private val failed = mutableListOf<Throwable>()

    private val locks = PdfLocks { path, password ->
        holding?.await()
        check(path !in failing) { "PDFium failed" }
        locked[path]?.let { it == password } ?: true
    }

    private fun book(name: String) = JobBook("/Books/$name", name.substringBeforeLast('.'), name)

    private fun TestScope.converting() =
        // On the test's scheduler, which runs it to where it waits, as the screen's scope would.
        // What fails is reported, as kendai's scope reports it.
        Converting(
            CoroutineScope(
                SupervisorJob() +
                    StandardTestDispatcher(testScheduler) +
                    CoroutineExceptionHandler { _, e -> failed += e }
            ),
            locks,
        ) { books, into, passwords ->
            val titles = books.associate { it.path to it.title }
            started += Triple(books.map { it.title }, into, passwords.mapKeys { titles[it.key]!! })
        }

    @Test
    fun `books with nothing locked convert at once`() = runTest {
        val converting = converting()

        converting.convert(listOf(book("Kokoro.fb2"), book("Notes.pdf")), BookFormat.Epub)
        advanceUntilIdle()

        assertNull(converting.password.value)
        assertEquals(
            listOf(Triple(listOf("Kokoro", "Notes"), BookFormat.Epub, emptyMap<String, String>())),
            started,
        )
    }

    @Test
    fun `each locked PDF's password is asked for in turn, and tried before the next`() = runTest {
        val converting = converting()
        val books = listOf(book("Ledger.pdf"), book("Kokoro.fb2"), book("Taxes.pdf"))

        converting.convert(books, BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(PasswordAsk("Ledger"), converting.password.value)

        converting.unlock("open sez me")
        advanceUntilIdle()
        assertEquals(PasswordAsk("Ledger", wrong = true), converting.password.value)

        converting.unlock("open sesame")
        advanceUntilIdle()
        assertEquals(PasswordAsk("Taxes"), converting.password.value)
        assertTrue(started.isEmpty())

        converting.unlock("hunter2")
        advanceUntilIdle()
        assertNull(converting.password.value)
        val passwords = mapOf("Ledger" to "open sesame", "Taxes" to "hunter2")
        assertEquals(
            listOf(Triple(listOf("Ledger", "Kokoro", "Taxes"), BookFormat.Epub, passwords)),
            started,
        )
    }

    @Test
    fun `a conversion asked for while another asks for a password waits its turn`() = runTest {
        val converting = converting()
        converting.convert(listOf(book("Ledger.pdf")), BookFormat.Epub)
        advanceUntilIdle()

        converting.convert(listOf(book("Kokoro.fb2")), BookFormat.Mobi)
        converting.convert(listOf(book("Taxes.pdf")), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(PasswordAsk("Ledger"), converting.password.value)
        assertTrue(started.isEmpty())

        converting.unlock("open sesame")
        advanceUntilIdle()
        assertEquals(PasswordAsk("Taxes"), converting.password.value)
        converting.unlock("hunter2")
        advanceUntilIdle()
        assertNull(converting.password.value)
        assertEquals(listOf("Ledger", "Kokoro", "Taxes"), started.map { it.first.single() })
    }

    @Test
    fun `the PDFs being opened to find those locked are counted until they're open`() = runTest {
        val converting = converting()
        holding = CompletableDeferred()

        converting.convert(listOf(book("Notes.pdf"), book("Kokoro.fb2")), BookFormat.Epub)
        converting.convert(listOf(book("Ledger.pdf"), book("Taxes.pdf")), BookFormat.Epub)
        advanceUntilIdle()
        val opening = converting.opening.value
        holding?.complete(Unit)
        advanceUntilIdle()

        assertEquals(OpeningPdfs(0, 3), opening)
        assertNull(converting.opening.value)
        assertEquals(PasswordAsk("Ledger"), converting.password.value)
        assertEquals(listOf("Notes", "Kokoro"), started.single().first)
    }

    @Test
    fun `stopping the opening leaves out the conversions opening, and those asked about go on`() =
        runTest {
            val converting = converting()
            converting.convert(listOf(book("Ledger.pdf")), BookFormat.Epub)
            advanceUntilIdle()
            holding = CompletableDeferred()
            converting.convert(listOf(book("Notes.pdf"), book("Kokoro.fb2")), BookFormat.Epub)
            advanceUntilIdle()
            val opening = converting.opening.value
            converting.stopOpening()
            holding?.complete(Unit)
            converting.unlock("open sesame")
            // Stopped before it starts opening.
            converting.convert(listOf(book("Taxes.pdf")), BookFormat.Epub)
            converting.stopOpening()
            converting.convert(listOf(book("Kokoro.fb2")), BookFormat.Mobi)
            advanceUntilIdle()

            assertEquals(OpeningPdfs(0, 1), opening)
            assertNull(converting.opening.value)
            assertNull(converting.password.value)
            assertEquals(listOf("Ledger", "Kokoro"), started.map { it.first.single() })
        }

    @Test
    fun `a conversion whose PDFs fail to open goes, and those after it go on`() = runTest {
        val converting = converting()
        failing += "/Books/Notes.pdf"

        converting.convert(listOf(book("Notes.pdf"), book("Kokoro.fb2")), BookFormat.Epub)
        converting.convert(listOf(book("Ledger.pdf")), BookFormat.Epub)
        converting.convert(listOf(book("Kokoro.fb2")), BookFormat.Mobi)
        advanceUntilIdle()
        assertEquals(PasswordAsk("Ledger"), converting.password.value)
        converting.unlock("open sesame")
        advanceUntilIdle()

        assertEquals("PDFium failed", failed.single().message)
        assertNull(converting.opening.value)
        assertEquals(listOf("Ledger", "Kokoro"), started.map { it.first.single() })
    }

    @Test
    fun `a password that fails to be tried is asked for again`() = runTest {
        val converting = converting()
        converting.convert(listOf(book("Ledger.pdf"), book("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        failing += "/Books/Ledger.pdf"
        converting.unlock("open sesame")
        advanceUntilIdle()
        assertEquals(PasswordAsk("Ledger"), converting.password.value)
        failing.clear()
        converting.unlock("open sesame")
        advanceUntilIdle()

        assertEquals("PDFium failed", failed.single().message)
        assertNull(converting.password.value)
        assertEquals(listOf("Ledger", "Kokoro"), started.single().first)
    }

    @Test
    fun `a password being tried waits, and another isn't tried meanwhile`() = runTest {
        val converting = converting()
        converting.convert(listOf(book("Ledger.pdf")), BookFormat.Epub)
        advanceUntilIdle()

        holding = CompletableDeferred()
        converting.unlock("open sesame")
        converting.unlock("open sez me")
        advanceUntilIdle()
        assertEquals(PasswordAsk("Ledger", trying = true), converting.password.value)

        holding?.complete(Unit)
        advanceUntilIdle()
        assertNull(converting.password.value)
        assertEquals(mapOf("Ledger" to "open sesame"), started.single().third)
    }

    @Test
    fun `a PDF whose password isn't given is left out, and with none left nothing starts`() =
        runTest {
            val converting = converting()

            converting.convert(listOf(book("Ledger.pdf"), book("Kokoro.fb2")), BookFormat.Epub)
            advanceUntilIdle()
            converting.skip()
            advanceUntilIdle()
            assertEquals(listOf("Kokoro"), started.single().first)

            converting.convert(listOf(book("Ledger.pdf"), book("Taxes.pdf")), BookFormat.Epub)
            advanceUntilIdle()
            converting.skip()
            advanceUntilIdle()
            assertEquals(PasswordAsk("Taxes"), converting.password.value)
            converting.skip()
            advanceUntilIdle()
            assertNull(converting.password.value)
            assertEquals(1, started.size)
        }

    @Test
    fun `a PDF left out while its password is tried stays out`() = runTest {
        val converting = converting()
        converting.convert(listOf(book("Ledger.pdf"), book("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        holding = CompletableDeferred()
        converting.unlock("open sesame")
        converting.skip()
        holding?.complete(Unit)
        advanceUntilIdle()

        assertNull(converting.password.value)
        assertEquals(listOf("Kokoro"), started.single().first)
        assertEquals(emptyMap<String, String>(), started.single().third)
    }

    @Test
    fun `only PDFs becoming EPUBs are asked about`() = runTest {
        val converting = converting()

        // Not a conversion offered, but nothing else is asked about either.
        converting.convert(listOf(book("Ledger.pdf")), BookFormat.Mobi)
        advanceUntilIdle()

        assertNull(converting.password.value)
        assertEquals(listOf("Ledger"), started.single().first)
    }

    @Test
    fun `a server's PDF is left to its job, which asks once it has fetched it`() = runTest {
        val converting = converting()
        val book = JobBook("server:nas/Books/Ledger.pdf", "Ledger", "ledger")

        converting.convert(listOf(book), BookFormat.Epub)
        advanceUntilIdle()

        assertNull(converting.password.value)
        assertEquals(
            listOf(Triple(listOf("Ledger"), BookFormat.Epub, emptyMap<String, String>())),
            started,
        )
    }
}
