package io.github.frankgrobbelaar.kendai.library

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * Books on a server with too much to read in place, known only in part until a copy of them is read
 * whole.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class PartialBooksTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    /** The time, in milliseconds, as the library has it. */
    private var now = 1L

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

    private fun TestScope.library() =
        Library(
            dao = database.library(),
            files =
                Locations(
                    device = DeviceFileSystem(),
                    serverOf = { id -> server.takeIf { it.id == id } },
                    connect = { nas },
                ),
            covers = Covers(File(folder.root, ".covers")),
            scope = backgroundScope,
            storageRoot = folder.root.toPath().invariantSeparatorsPathString,
            clock = { now },
        )

    /**
     * A book whose cover is more than a server's book is read for in place, with what comes before
     * it, though not too big to keep, so a copy of it read whole has it.
     */
    private fun bigBook(): ByteArray {
        val cover = Samples.PNG + Random(1).nextBytes(MAX_ENTRY_BYTES - 64 * 1024)
        val file = File(folder.newFolder(), "book.epub")
        return Samples.epub(file, title = "The Big One", cover = cover).readBytes()
    }

    /** The library's one book, once a look has found [book] in the NAS's Books folder. */
    private suspend fun Library.found(book: ByteArray): BookEntity {
        nas.put("/Books/Big.epub", book)
        addFolders(listOf("server:nas/Books"))
        lookSoon(setOf("nas")).await()
        return shelved.first().single().book
    }

    @Test
    fun `a book too big to read in place is kept in part, then completed by a copy on the device`() =
        runTest {
            val big = bigBook()
            val library = library()
            val partial = library.found(big)
            assertEquals("The Big One", partial.title)
            assertTrue(partial.partial)

            now = 2L
            File(folder.newFolder("Books"), "Big.epub").writeBytes(big)
            library.addFolders(listOf("${folder.root.path}/Books"))
            library.lookSoon().await()

            // Read again from the device, though its fingerprint is known, and read whole there.
            val whole = library.shelved.first().map { it.book }.distinct().single()
            assertFalse(whole.partial)
            assertEquals(partial.addedAt, whole.addedAt)
        }

    @Test
    fun `a book too big to read in place is completed by a copy of it fetched whole`() = runTest {
        val big = bigBook()
        val library = library()
        val partial = library.found(big)
        assertTrue(partial.partial)
        assertFalse(partial.hasCover)
        now = 2L
        val copy = File(folder.newFolder(), "Big.epub").apply { writeBytes(big) }

        library.complete(partial.fingerprint, copy)

        val whole = library.shelved.first().single().book
        assertFalse(whole.partial)
        assertTrue(whole.hasCover)
        assertEquals(partial.addedAt, whole.addedAt)
    }

    @Test
    fun `a book known whole isn't read again from a copy of it`() = runTest {
        val library = library()
        val known = library.found(Samples.epub(File(folder.newFolder(), "a.epub")).readBytes())
        val other = Samples.epub(File(folder.newFolder(), "b.epub"), title = "Other")

        library.complete(known.fingerprint, other)

        assertEquals(known, library.shelved.first().single().book)
    }
}
