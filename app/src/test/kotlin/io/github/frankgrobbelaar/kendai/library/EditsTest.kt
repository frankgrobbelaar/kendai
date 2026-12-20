package io.github.frankgrobbelaar.kendai.library

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.parentOf
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** Details edited in kendai: what the library shows with them, and what keeps them. */
// Android's real picture decoding, for the covers kept.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class EditsTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var covers: Covers
    private lateinit var edits: Edits
    private var now = 1_000L

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        covers = Covers(File(folder.root, "covers"))
        edits = Edits(database.edits(), covers, clock = { now })
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    /** Puts [book] in the library, by its [authors], with a file at [path]. */
    private suspend fun shelve(book: BookEntity, path: String, authors: List<Author>) {
        val library = database.library()
        library.changeFolders(gone = emptyList(), added = listOf(FolderEntity(parentOf(path), 1)))
        library.putBook(book, authors)
        library.putCopy(CopyEntity(path, book.fingerprint, parentOf(path), 1, 1))
    }

    private fun bookOf(
        fingerprint: String,
        title: String,
        author: String,
        format: BookFormat = BookFormat.Epub,
        series: String = "",
        number: String = "",
    ) =
        BookEntity(
            fingerprint = fingerprint,
            title = title,
            author = author,
            series = series,
            seriesIndex = seriesIndexOf(number),
            format = format,
            kind = format.kind,
            size = 1,
            addedAt = 1,
            hasCover = true,
            excerpt = "",
            seriesNumber = number,
        )

    private suspend fun study() =
        shelve(
            bookOf("study", "A Study in Scarlet", "A. C. Doyle", series = "Holmes", number = "1"),
            "/Books/Study.epub",
            listOf(Author("A. C. Doyle", "Doyle, A. C."), Author("Joseph Bell")),
        )

    private suspend fun watchmen() =
        shelve(
            bookOf("watchmen", "Watchmen", "Alan Moore, Dave Gibbons", BookFormat.Cbz),
            "/Comics/Watchmen.cbz",
            authorsIn("Alan Moore, Dave Gibbons", COMIC_AUTHORS),
        )

    private fun png(): ByteArray =
        ByteArrayOutputStream()
            .also { ImageIO.write(BufferedImage(60, 90, BufferedImage.TYPE_INT_RGB), "png", it) }
            .toByteArray()

    @Test
    fun `edited details are what the library shows of a book, wherever it lists it`() = runTest {
        study()
        edits.save(
            listOf(
                EditEntity(
                    "study",
                    title = "A Study",
                    series = "Sherlock Holmes",
                    seriesNumber = "1A",
                    kind = BookKind.Guide,
                )
            )
        )

        val library = database.library()
        val book = library.books().first().single().book
        assertEquals(
            listOf("A Study", "A. C. Doyle", "Sherlock Holmes", "1A"),
            listOf(book.title, book.author, book.series, book.seriesNumber),
        )
        assertEquals(BookKind.Guide, book.kind)
        assertNull(book.seriesIndex)
        assertEquals("A Study", library.recentlyAdded(10).first().single().book.title)
        assertEquals("A Study", library.shelved().first().single().book.title)
        database.states().hide(listOf("study"), now = 1)
        assertEquals("A Study", database.states().hiddenBooks().first().single().book.title)
    }

    @Test
    fun `one book is read with its edits and its files, or as a file has it to edit`() = runTest {
        study()
        val library = database.library()
        library.changeFolders(gone = emptyList(), added = listOf(FolderEntity("/Copies", 1)))
        library.putCopy(CopyEntity("/Copies/Study.epub", "study", "/Copies", 1, 1))
        edits.save(listOf(EditEntity("study", title = "A Study")))

        assertEquals("A Study", library.book("study").first()?.book?.title)
        assertNull(library.book("sign").first())
        assertEquals(
            listOf("/Books/Study.epub", "/Copies/Study.epub"),
            library.copiesOf("study").first(),
        )
        val own = library.ownBooksAt(listOf("/Copies/Study.epub")).single()
        assertEquals("A Study in Scarlet", own.book.title)
        assertEquals("/Copies/Study.epub", own.path)
    }

    @Test
    fun `reading a book's file again leaves its edits as they are`() = runTest {
        study()
        edits.save(listOf(EditEntity("study", author = "Arthur Conan Doyle")))

        val library = database.library()
        library.readAgain("study", "A. Conan Doyle", "1", listOf(Author("A. Conan Doyle")))
        library.putBook(bookOf("study", "Scarlet", "Doyle"), listOf(Author("Doyle")))

        assertEquals("Arthur Conan Doyle", library.books().first().single().book.author)
        assertEquals("Arthur Conan Doyle", edits.of("study").first()?.author)
    }

    @Test
    fun `edited authors take the place of all a book's, keeping their sort names`() = runTest {
        study()
        watchmen()
        edits.save(
            listOf(
                EditEntity("study", author = "a. c.  doyle"),
                EditEntity("watchmen", author = "Alan Moore, Dave Gibbons, John Higgins"),
            )
        )

        val library =
            Library(
                dao = database.library(),
                files = DeviceFileSystem(),
                covers = covers,
                scope = backgroundScope,
                storageRoot = folder.root.path,
            )
        val authors = library.authors.first().groupBy({ it.fingerprint }) { it }
        // One name is one author: the book's other author goes.
        assertEquals(
            listOf(AuthorEntity("study", 0, "a. c. doyle", "Doyle, A. C.")),
            authors.getValue("study"),
        )
        assertEquals(
            listOf("Alan Moore", "Dave Gibbons", "John Higgins"),
            authors.getValue("watchmen").map { it.name },
        )
    }

    @Test
    fun `a book whose edits are all taken back has none, and its cover kept is deleted`() =
        runTest {
            study()
            val name = checkNotNull(edits.keepCover("study", png(), picked = png()))
            edits.save(listOf(EditEntity("study", title = "A Study", cover = name)))
            assertEquals(name, database.library().books().first().single().editedCover)
            assertTrue(covers.fileOf(name).isFile)
            assertTrue(covers.pickedOf(name).isFile)

            edits.save(listOf(EditEntity("study")))

            assertNull(edits.of("study").first())
            assertNull(database.library().books().first().single().editedCover)
            // The picture it was picked as goes with it.
            assertFalse(covers.fileOf(name).exists())
            assertFalse(covers.pickedOf(name).exists())
        }

    @Test
    fun `a book saved from another takes its edits, sharing its cover until both let it go`() =
        runTest {
            study()
            val name = checkNotNull(edits.keepCover("study", png()))
            edits.save(listOf(EditEntity("study", language = "en", cover = name)))

            edits.carryOver(from = "study", to = "study-2")
            assertEquals(
                EditEntity("study-2", language = "en", cover = name),
                edits.of("study-2").first()?.details,
            )

            edits.save(listOf(EditEntity("study", language = "en")))
            assertTrue(covers.fileOf(name).isFile)
            edits.save(listOf(EditEntity("study-2")))
            assertFalse(covers.fileOf(name).exists())
        }

    @Test
    fun `a book written over lets its kept cover go, unless another file of it is left`() =
        runTest {
            study()
            val name = checkNotNull(edits.keepCover("study", png()))
            edits.save(listOf(EditEntity("study", title = "A Study", cover = name)))

            // Its cover written into the new file, the book it was keeps its other edits.
            edits.carryOver(from = "study", to = "study-2", replaced = "/Books/Study.epub") {
                it.copy(cover = null)
            }

            assertEquals(EditEntity("study", title = "A Study"), edits.of("study").first()?.details)
            assertFalse(covers.fileOf(name).exists())
        }

    @Test
    fun `a book written over with another file of it left keeps its kept cover`() = runTest {
        study()
        database.library().putCopy(CopyEntity("/Books/Old/Study.epub", "study", "/Books", 1, 1))
        val name = checkNotNull(edits.keepCover("study", png()))
        edits.save(listOf(EditEntity("study", cover = name)))

        edits.carryOver(from = "study", to = "study-2", replaced = "/Books/Study.epub") {
            it.copy(cover = null)
        }

        assertEquals(name, edits.of("study").first()?.cover)
        assertTrue(covers.fileOf(name).isFile)
    }

    @Test
    fun `a book saved from another takes what's left of its edits, or none if nothing is`() =
        runTest {
            edits.save(
                listOf(
                    EditEntity("study", title = "A Study", language = "en"),
                    EditEntity("sign", title = "The Sign"),
                )
            )

            edits.carryOver(from = "study", to = "study-2") { it.copy(title = null) }
            edits.carryOver(from = "sign", to = "sign-2") { it.copy(title = null) }

            assertEquals(
                EditEntity("study-2", language = "en"),
                edits.of("study-2").first()?.details,
            )
            assertNull(edits.of("sign-2").first())
            assertEquals("The Sign", edits.of("sign").first()?.title)
        }

    @Test
    fun `a book's own edits aren't replaced by those of the book it was saved from`() = runTest {
        edits.save(
            listOf(EditEntity("study", title = "A Study"), EditEntity("copy", title = "Mine"))
        )

        edits.carryOver(from = "study", to = "copy")

        assertEquals("Mine", edits.of("copy").first()?.title)
        assertNotNull(edits.of(listOf("study", "copy", "other"))["study"])
        assertEquals(setOf("study", "copy"), edits.of(listOf("study", "copy", "other")).keys)
    }

    @Test
    fun `a book is shown by its author, with the cover kept for it or its own, if any`() = runTest {
        study()
        shelve(
            bookOf("plain", "Plain", "Nobody").copy(hasCover = false),
            "/Books/Plain.epub",
            emptyList(),
        )
        val library =
            Library(
                dao = database.library(),
                files = DeviceFileSystem(),
                covers = covers,
                scope = backgroundScope,
                storageRoot = folder.root.path,
            )
        assertEquals(ShownBook("A. C. Doyle", covers.fileOf("study")), library.shownOf("study"))
        assertEquals(ShownBook("Nobody", cover = null), library.shownOf("plain"))
        assertNull(library.shownOf("gone"))

        val name = checkNotNull(edits.keepCover("study", png()))
        edits.save(listOf(EditEntity("study", author = "Arthur Conan Doyle", cover = name)))

        assertEquals(
            ShownBook("Arthur Conan Doyle", covers.fileOf(name)),
            library.shownOf("study"),
        )
    }

    @Test
    fun `each new cover kept has a name of its own, so none is shown from before`() = runTest {
        val first = edits.keepCover("study", png())
        now = 2_000L
        val second = edits.keepCover("study", png())

        assertEquals(listOf("study-1000", "study-2000"), listOf(first, second))
        now = 3_000L
        assertNull(edits.keepCover("study", "not a picture".toByteArray(), picked = png()))
        // Nothing of one that isn't a picture stays.
        assertFalse(covers.pickedOf("study-3000").exists())
        // Only a cover kept as a picture picked has one.
        covers.keepPicked("study-1000", png())
        val kept =
            listOf(EditEntity("study", cover = "study-1000"), EditEntity("sign", cover = "x"))
        assertEquals(mapOf("study" to covers.pickedOf("study-1000").path), edits.pickedCovers(kept))
    }
}
