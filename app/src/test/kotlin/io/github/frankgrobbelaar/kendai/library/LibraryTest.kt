package io.github.frankgrobbelaar.kendai.library

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.bytesAt
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LibraryTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private val files = Gate(DeviceFileSystem())

    private val root
        get() = folder.root.toPath().invariantSeparatorsPathString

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

    private fun TestScope.library(clock: () -> Long = System::currentTimeMillis) =
        Library(
            dao = database.library(),
            files = files,
            covers = Covers(File(folder.root, ".covers")),
            scope = backgroundScope,
            storageRoot = root,
            clock = clock,
        )

    private fun file(path: String) = File(folder.root, path).apply { parentFile?.mkdirs() }

    private suspend fun Library.shelvedPaths() =
        shelved.first().map { it.path.removePrefix("$root/") }.toSet()

    @Test
    fun `finds the books in its folders and nothing else`() = runTest {
        Samples.epub(file("Books/Moby-Dick.epub"))
        Samples.text(file("Books/Guides/Starfall.txt"), "STARFALL TACTICS")
        Samples.text(file("Books/Notes.docx"), "not a book kendai reads")
        Samples.epub(file("Books/.trash/Old.epub"))
        Samples.epub(file("Download/Elsewhere.epub"))
        val library = library()

        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()

        assertEquals(
            setOf("Books/Moby-Dick.epub", "Books/Guides/Starfall.txt"),
            library.shelvedPaths(),
        )
        val moby = library.shelved.first().single { it.path.endsWith("Moby-Dick.epub") }.book
        assertEquals("Herman Melville", moby.author)
        assertEquals(BookKind.Book, moby.kind)
    }

    @Test
    fun `a look says how far it's got a few times a second, and once it's done`() = runTest {
        repeat(4) { Samples.text(file("Books/Guide $it.txt"), "GUIDE $it") }
        var now = 0L
        var step = 0L
        val library = library(clock = { now.also { now += step } })
        library.addFolders(listOf("$root/Books"))
        val said = mutableListOf<Finding>()
        backgroundScope.launch(Dispatchers.Unconfined) {
            library.finding.filterNotNull().collect { said += it }
        }

        // Found in one moment, the first is said at once, and the rest once they all are.
        library.lookSoon().await()
        assertEquals(listOf(Finding(0, 0), Finding(1, 1), Finding(4, 4)), said)
        // A tenth of a second apart, unchanged, the fourth is said 300 ms after the first.
        said.clear()
        step = 100
        library.lookSoon().await()
        assertEquals(listOf(Finding(0, 0), Finding(1, 0), Finding(4, 0)), said)
    }

    @Test
    fun `a look says what it's found as it lists each folder, too`() = runTest {
        repeat(4) { Samples.text(file("Books/Guide $it.txt"), "GUIDE $it") }
        Samples.text(file("Later/Last.txt"), "LAST")
        var now = 0L
        var step = 0L
        val library = library(clock = { now.also { now += step } })
        library.addFolders(listOf("$root/Books", "$root/Later"))
        library.lookSoon().await()
        val said = mutableListOf<Finding>()
        backgroundScope.launch(Dispatchers.Unconfined) {
            library.finding.filterNotNull().collect { said += it }
        }

        // Found 80 ms apart, the last three in Books are said as Later is listed, not with the
        // file found after them: on a slow server, that can be a while.
        step = 80
        library.lookSoon().await()

        assertEquals(listOf(Finding(0, 0), Finding(1, 0), Finding(4, 0), Finding(5, 0)), said)
    }

    @Test
    fun `a file renamed, moved, copied or deleted shows at once, as the next look finds it`() =
        runTest {
            Samples.epub(file("Books/Moby-Dick.epub"))
            val library = library()
            library.addFolders(listOf("$root/Books"))
            library.lookSoon().await()
            val moby = library.shelved.first().single().book.fingerprint
            val renamed = file("Books/Classics/Melville - Moby-Dick.epub")
            File(folder.root, "Books/Moby-Dick.epub").renameTo(renamed)
            val entry = files.find(renamed.toPath().invariantSeparatorsPathString)

            library.filesChanged(moby, from = "$root/Books/Moby-Dick.epub", to = entry)

            assertEquals(setOf("Books/Classics/Melville - Moby-Dick.epub"), library.shelvedPaths())
            val moved = library.shelvedAt(listOfNotNull(entry?.path, "$root/Gone.epub"))
            assertEquals(listOfNotNull(entry?.path), moved.map { it.path })
            // A copy outside the library's folders isn't one of its files; a deleted one goes.
            library.filesChanged(moby, from = null, to = entry?.copy(path = "$root/Elsewhere.epub"))
            library.filesChanged(moby, from = entry?.path, to = null)
            assertEquals(emptySet<String>(), library.shelvedPaths())
            File(folder.root, "Books/Classics").deleteRecursively()
            library.lookSoon().await()
            assertEquals(emptySet<String>(), library.shelvedPaths())
        }

    @Test
    fun `books are read at the paths asked alone, in their order, each once, but those hidden`() =
        runTest {
            val dao = database.library()
            val states = BookStates(database.states())
            dao.changeFolders(gone = emptyList(), added = listOf(FolderEntity("/Books", 1)))
            for (title in listOf("Moby", "Typee", "Omoo", "Mardi")) {
                dao.putBook(
                    BookEntity(
                        title,
                        title,
                        "",
                        "",
                        null,
                        BookFormat.Epub,
                        BookKind.Book,
                        1,
                        1,
                        false,
                        "",
                    ),
                    authors = emptyList(),
                )
            }
            for ((path, title) in
                listOf(
                    "Moby.epub" to "Moby",
                    "Typee.epub" to "Typee",
                    "Hidden/Omoo.epub" to "Omoo",
                    "Mardi.epub" to "Mardi",
                )) {
                dao.putCopy(CopyEntity("/Books/$path", title, "/Books", 1, 1))
            }
            states.hide(listOf("Mardi"))
            states.hideFolder("/Books/Hidden")
            // More than the SQLite the tests run on takes in one statement, 32,766 (Android 11's
            // takes 999), so this fails unless they're asked for in batches.
            val gone = List(33_000) { "/Books/Gone $it.epub" }

            val found =
                library()
                    .shelvedAt(
                        gone +
                            listOf(
                                "/Books/Typee.epub",
                                "/Books/Moby.epub",
                                "/Books/Typee.epub",
                                "/Books/Hidden/Omoo.epub",
                                "/Books/Mardi.epub",
                            )
                    )

            assertEquals(listOf("/Books/Typee.epub", "/Books/Moby.epub"), found.map { it.path })
            assertEquals(listOf("Typee", "Moby"), found.map { it.book.title })
        }

    @Test
    fun `a copy is put under the folders as they are as it's put, though one gives way`() =
        runTest {
            val dao = database.library()
            val library = library()
            library.addFolders(listOf("$root/Books"))
            val moved = CopyEntity("$root/Books/Moby-Dick.epub", "moby", "", 1, 1)
            val giving =
                backgroundScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    dao.removeFolder("$root/Books")
                }

            dao.replaceCopy("moby", from = null) { tree ->
                // Asked while the copy is put, the folder gives way after it, taking it along; read
                // before, the copy would be put under a folder that's gone.
                giving.start()
                moved.copy(folder = checkNotNull(tree.holderOf(moved.path)))
            }
            giving.await()

            // The removal waited for the copy to be put, and took it along.
            assertEquals(emptyList<String>(), dao.folderList())
            assertEquals(emptyList<CopyEntity>(), dao.copies())
        }

    @Test
    fun `nested folders that look alike on the device are walked through, as nothing loops`() =
        runTest {
            Samples.epub(file("Books/Batman/Batman/Batman/Year One.epub"), title = "Year One")
            alike("Books/Batman", "Books/Batman/Batman")
            val library = library()
            library.addFolders(listOf("$root/Books"))

            library.lookSoon().await()

            assertEquals(setOf("Books/Batman/Batman/Batman/Year One.epub"), library.shelvedPaths())
        }

    /** Makes the folders at [paths], each holding the next, alike: what they hold and when. */
    private fun alike(vararg paths: String) {
        paths.forEach {
            file("$it/Thumbs.db").apply { writeBytes(byteArrayOf(1)) }.setLastModified(5_000)
        }
        paths.forEach { File(folder.root, it).setLastModified(5_000) }
        File(folder.root, paths.last()).listFiles().orEmpty().forEach { it.setLastModified(5_000) }
    }

    @Test
    fun `a changed file is read again, and one that's gone is dropped`() = runTest {
        val moby = Samples.epub(file("Books/Moby-Dick.epub"))
        val guide = Samples.text(file("Books/Starfall.txt"), "version 1")
        val library = library()
        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()
        val before = library.shelved.first().single { it.path.endsWith(".txt") }.book.fingerprint

        guide.writeText("version 2, much longer")
        moby.delete()
        library.lookSoon().await()

        assertEquals(setOf("Books/Starfall.txt"), library.shelvedPaths())
        val after = library.shelved.first().single().book.fingerprint
        assertNotEquals(before, after)
    }

    @Test
    fun `a book whose last file a look finds gone is missing, where it was, until it turns up`() =
        runTest {
            val moby = Samples.epub(file("Books/Classics/Moby-Dick.epub"))
            val bytes = moby.readBytes()
            val library = library()
            library.addFolders(listOf("$root/Books"))
            library.lookSoon().await()
            val fingerprint = library.shelved.first().single().book.fingerprint

            moby.delete()
            library.lookSoon().await()

            val missing = library.missing.first().single()
            assertEquals(fingerprint, missing.book.fingerprint)
            assertEquals("$root/Books/Classics/Moby-Dick.epub", missing.path)
            // Hidden, or last seen in a hidden folder, it's left out, as everywhere.
            val states = BookStates(database.states())
            states.hide(listOf(fingerprint))
            assertEquals(emptyList<ShelvedBook>(), library.missing.first())
            states.unhide(fingerprint)
            states.hideFolder("$root/Books/Classics")
            assertEquals(emptyList<ShelvedBook>(), library.missing.first())
            states.unhideFolder("$root/Books/Classics")
            assertEquals(1, library.missing.first().size)
            // Found anywhere the library looks, it's no longer missing.
            file("Books/Found/Moby-Dick.epub").writeBytes(bytes)
            library.lookSoon().await()
            assertEquals(emptyList<ShelvedBook>(), library.missing.first())
            // Nor is one last seen where the library no longer looks, as it isn't looked for there.
            File(folder.root, "Books/Found/Moby-Dick.epub").delete()
            library.lookSoon().await()
            assertEquals(1, library.missing.first().size)
            library.arrange(FolderChanges(leftOut = setOf("$root/Books/Found")))
            assertEquals(emptyList<ShelvedBook>(), library.missing.first())
        }

    @Test
    fun `a book kendai let go, or with a file left, isn't missing`() = runTest {
        val deleted = Samples.epub(file("Books/Deleted.epub"), title = "Deleted")
        val twice = Samples.epub(file("Books/Twice.epub"), title = "Twice")
        file("Books/Copies/Twice.epub").writeBytes(twice.readBytes())
        val library = library()
        library.addFolders(listOf("$root/Books", "$root/Other"))
        library.lookSoon().await()
        val deletedBook = library.shelved.first().single { it.book.title == "Deleted" }
        // New since, so the look under way below finds them, after their folders went.
        Samples.epub(file("Books/Left/Left.epub"), title = "Left")
        Samples.epub(file("Other/Removed.epub"), title = "Removed")

        // While a look's under way: deleted by kendai, a file of it left elsewhere, its folder left
        // out or taken out.
        val look = files.holding { library.lookSoon() }
        library.filesChanged(deletedBook.book.fingerprint, from = deletedBook.path, to = null)
        deleted.delete()
        twice.delete()
        library.arrange(FolderChanges(leftOut = setOf("$root/Books/Left")))
        library.removeFolder("$root/Other")
        files.letGo()
        look.await()
        library.lookSoon().await()

        assertEquals(setOf("Books/Copies/Twice.epub"), library.shelvedPaths())
        assertEquals(emptyList<ShelvedBook>(), library.missing.first())
    }

    @Test
    fun `a file kendai takes away as a look reads it isn't put back, nor its book missing after`() =
        runTest {
            val moby = Samples.epub(file("Books/Moby-Dick.epub"))
            val library = library()
            library.addFolders(listOf("$root/Books"))
            library.lookSoon().await()
            val book = library.shelved.first().single()
            // Changed outside kendai, so the next look reads it again.
            check(moby.setLastModified(moby.lastModified() - 60_000))

            // Deleted by kendai while that look reads it, through what still has it open.
            val look = files.reading("Moby-Dick.epub") { library.lookSoon() }
            check(moby.delete())
            library.filesChanged(book.book.fingerprint, from = book.path, to = null)
            files.letGo()
            look.await()

            assertEquals(emptySet<String>(), library.shelvedPaths())
            library.lookSoon().await()
            assertEquals(emptyList<ShelvedBook>(), library.missing.first())
        }

    @Test
    fun `a book deleted as a look reads it stays deleted, kendai knowing it as it was before`() =
        runTest {
            val moby = Samples.epub(file("Books/Moby-Dick.epub"))
            val library = library()
            library.addFolders(listOf("$root/Books"))
            library.lookSoon().await()
            val book = library.shelved.first().single()
            // Replaced in its own place, as by Clean up, its new fingerprint not known till a look.
            Samples.epub(moby, title = "Moby-Dick, cleaned up")
            check(moby.setLastModified(moby.lastModified() - 60_000))

            // Deleted by kendai, by the fingerprint it knows, while the look reads the new one.
            val look = files.reading("Moby-Dick.epub") { library.lookSoon() }
            check(moby.delete())
            library.filesChanged(book.book.fingerprint, from = book.path, to = null)
            files.letGo()
            look.await()

            assertEquals(emptySet<String>(), library.shelvedPaths())
        }

    @Test
    fun `a book saved in its own place as a look starts is kept as the look finds it`() = runTest {
        val moby = Samples.epub(file("Books/Moby-Dick.epub"))
        val library = library()
        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()
        val book = library.shelved.first().single()

        // Cleaned up and saved in its place by kendai, as a look starts.
        val look = files.holding { library.lookSoon() }
        Samples.epub(moby, title = "Moby-Dick, cleaned up")
        library.filesChanged(book.book.fingerprint, from = book.path, to = null)
        files.letGo()
        look.await()

        assertEquals(listOf("Moby-Dick, cleaned up"), library.shelved.first().map { it.book.title })
    }

    @Test
    fun `a book kendai deleted isn't missing, though a look found it gone first`() = runTest {
        val moby = Samples.epub(file("Books/Moby-Dick.epub"))
        val library = library()
        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()
        val book = library.shelved.first().single()

        moby.delete()
        library.lookSoon().await()
        assertEquals(1, library.missing.first().size)
        library.filesChanged(book.book.fingerprint, from = book.path, to = null)

        assertEquals(emptyList<ShelvedBook>(), library.missing.first())
    }

    @Test
    fun `a look under way as a folder's put back leaves the books in it to the next`() = runTest {
        Samples.epub(file("Books/Moby-Dick.epub"))
        Samples.epub(file("Other/Typee.epub"), title = "Typee")
        val library = library()
        library.addFolders(listOf("$root/Books", "$root/Other"))
        library.lookSoon().await()
        val removed = library.removeFolder("$root/Other")
        library.lookSoon().await()
        // As a look under way as the folder went would have put it back, finding it there.
        database.library().putCopy(removed.copies.single())

        // A look that started without the folder ends with it back.
        val look = files.holding { library.lookSoon() }
        files.opened.clear()
        library.putBack(removed)
        files.letGo()
        look.await()
        library.lookSoon().await()

        // The book stayed, so the look after found it as it was, without reading it again.
        assertEquals(setOf("Books/Moby-Dick.epub", "Other/Typee.epub"), library.shelvedPaths())
        assertFalse("$root/Other/Typee.epub" in files.opened)
        assertEquals(emptyList<ShelvedBook>(), library.missing.first())
    }

    @Test
    fun `a folder removed comes back as it was, its books at once, hidden and left out alike`() =
        runTest {
            Samples.epub(file("Books/Moby-Dick.epub"), title = "Moby-Dick")
            Samples.epub(file("Books/Old/Typee.epub"), title = "Typee")
            Samples.epub(file("Books/Skip/Omoo.epub"), title = "Omoo")
            val mardi = Samples.epub(file("Books/Mardi.epub"), title = "Mardi")
            val library = library()
            val states = BookStates(database.states())
            library.addFolders(listOf("$root/Books"))
            library.arrange(FolderChanges(leftOut = setOf("$root/Books/Skip")))
            library.lookSoon().await()
            states.hideFolder("$root/Books/Old")
            mardi.delete()
            library.lookSoon().await()
            assertEquals(listOf("Mardi"), library.missing.first().map { it.book.title })
            suspend fun copies() =
                database.library().copies().map { it.path.removePrefix("$root/") }.toSet()

            val removed = library.removeFolder("$root/Books")
            assertEquals(emptySet<String>(), copies())
            assertEquals(FolderTree(emptySet()), library.tree.first())
            assertEquals(emptyList<String>(), states.hiddenFolderPaths.first())
            // Not looked for where the library doesn't look, it isn't missing.
            assertEquals(emptyList<ShelvedBook>(), library.missing.first())

            library.putBack(removed)

            // Its books are back before the look that follows, the hidden one still hidden.
            assertEquals(setOf("Books/Moby-Dick.epub", "Books/Old/Typee.epub"), copies())
            assertEquals(
                FolderTree(setOf("$root/Books"), setOf("$root/Books/Skip")),
                library.tree.first(),
            )
            assertEquals(listOf("$root/Books/Old"), states.hiddenFolderPaths.first())
            assertEquals(listOf("Mardi"), library.missing.first().map { it.book.title })
            library.lookSoon().await()
            assertEquals(setOf("Books/Moby-Dick.epub"), library.shelvedPaths())
        }

    @Test
    fun `a folder put back inside one added meanwhile belongs to that one`() = runTest {
        Samples.epub(file("Books/Moby-Dick.epub"))
        val library = library()
        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()

        val removed = library.removeFolder("$root/Books")
        library.addFolders(listOf(root))
        library.putBack(removed)

        assertEquals(FolderTree(setOf(root)), library.tree.first())
        assertEquals(listOf(root), database.library().copies().map { it.folder })
    }

    @Test
    fun `a book written again keeps when it was found`() = runTest {
        var now = 1_000L
        val library = library(clock = { now })
        val moby = Samples.epub(file("Books/Moby-Dick.epub"))
        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()
        val before = library.shelved.first().single().book

        now = 9_000L
        Samples.epub(moby, title = "Moby Dick; or, The Whale")
        library.carryOver(from = before.fingerprint, to = Fingerprint.of(moby))
        library.lookSoon().await()

        val after = library.shelved.first().single().book
        assertNotEquals(before.fingerprint, after.fingerprint)
        assertEquals("Moby Dick; or, The Whale", after.title)
        assertEquals(1_000L, after.addedAt)
        assertEquals(
            listOf(after.fingerprint),
            library.recentlyAdded.first().map { it.book.fingerprint },
        )
    }

    @Test
    fun `a book written again isn't new when the look finds it`() = runTest {
        val library = library(clock = { 1_000L })
        Samples.epub(file("Books/Moby-Dick.epub"))
        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()
        val before = library.shelved.first().single().book

        library.carryOver(from = before.fingerprint, to = "written")
        val found = before.copy(fingerprint = "written", title = "Moby Dick", addedAt = 9_000L)

        assertFalse(database.library().putBook(found, listOf(Author("Herman Melville"))))
    }

    @Test
    fun `a book known from before every author was kept is read again, once`() = runTest {
        val creators =
            """<dc:creator opf:file-as="Doyle, Arthur Conan">Arthur Conan Doyle</dc:creator>
                <dc:creator>Joseph Bell</dc:creator>"""
        Samples.epub(file("Books/Study.epub"), title = "A Study in Scarlet", creators = creators)
        Samples.text(file("Books/Broken.epub"), "this is not a zip")
        val library = library()
        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()
        val books = library.shelved.first().associate { it.path.substringAfterLast('/') to it.book }
        val study = checkNotNull(books["Study.epub"]).fingerprint
        val broken = checkNotNull(books["Broken.epub"]).fingerprint
        // As kendai's database was before: the first author alone, each book to be read again.
        database.asBefore(study, "Arthur Conan Doyle")
        database.asBefore(broken, "Broken")
        files.opened.clear()

        library.lookSoon().await()
        library.lookSoon().await()

        assertEquals(
            listOf(
                AuthorEntity(study, 0, "Arthur Conan Doyle", "Doyle, Arthur Conan"),
                AuthorEntity(study, 1, "Joseph Bell", ""),
            ),
            database.library().authors().first().filter { it.fingerprint == study },
        )
        // A book whose details can't be read keeps what was known of it.
        assertEquals(
            listOf(AuthorEntity(broken, 0, "Broken", "")),
            database.library().authors().first().filter { it.fingerprint == broken },
        )
        assertEquals(emptyList<String>(), database.library().rereads())
        // Each opened once, by the first look.
        assertEquals(
            listOf("Broken.epub", "Study.epub"),
            files.opened.map { it.substringAfterLast('/') }.sorted(),
        )
    }

    @Test
    fun `a folder that can't be read keeps what was found in it`() = runTest {
        Samples.epub(file("Books/Moby-Dick.epub"))
        Samples.text(file("Books/Guides/Starfall.txt"), "STARFALL")
        val library = library()
        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()

        files.blocked = "$root/Books/Guides"
        file("Books/Moby-Dick.epub").delete()
        library.lookSoon().await()

        assertEquals(setOf("Books/Guides/Starfall.txt"), library.shelvedPaths())
    }

    @Test
    fun `the Android folder at the top of the storage holds apps' data, not books`() = runTest {
        Samples.epub(file("Android/data/some.app/Cached.epub"))
        Samples.epub(file("Books/Moby-Dick.epub"))
        val library = library()

        library.addFolders(listOf(root))
        library.lookSoon().await()

        assertEquals(setOf("Books/Moby-Dick.epub"), library.shelvedPaths())
    }

    @Test
    fun `a folder inside one the library holds isn't added, and a new outer one takes over`() =
        runTest {
            val library = library()

            library.addFolders(listOf("$root/Books/Classics", "$root/Download"))
            library.addFolders(listOf("$root/Books"))
            library.addFolders(listOf("$root/Books/Classics/Russian"))

            assertEquals(listOf("$root/Books", "$root/Download"), library.folders.first())
        }

    @Test
    fun `a book found again through an outer folder belongs to it`() = runTest {
        Samples.epub(file("Books/Classics/Kokoro.epub"))
        val library = library()
        library.addFolders(listOf("$root/Books/Classics"))
        library.lookSoon().await()

        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()
        library.removeFolder("$root/Books")

        assertEquals(emptySet<String>(), library.shelvedPaths())
    }

    @Test
    fun `removing a folder takes its books out of the library but not off the device`() = runTest {
        val moby = Samples.epub(file("Books/Moby-Dick.epub"))
        val library = library()
        library.addFolders(listOf("$root/Books"))
        library.lookSoon().await()

        library.removeFolder("$root/Books")

        assertEquals(emptySet<String>(), library.shelvedPaths())
        assertEquals(emptyList<String>(), library.folders.first())
        assertTrue(moby.exists())
    }

    @Test
    fun `asking during a look looks again afterwards, for a folder added meanwhile`() = runTest {
        Samples.epub(file("Books/Moby-Dick.epub"))
        Samples.epub(file("Comics/Nemo.epub"), title = "Little Nemo")
        val library = library()
        library.addFolders(listOf("$root/Books"))
        val first = files.holding { library.lookSoon() }

        library.addFolders(listOf("$root/Comics"))
        val second = library.lookSoon()
        files.letGo()
        first.await()
        second.await()

        assertEquals(setOf("Books/Moby-Dick.epub", "Comics/Nemo.epub"), library.shelvedPaths())
    }

    @Test
    fun `a folder removed during a look doesn't come back with what the look found`() = runTest {
        Samples.epub(file("Books/Moby-Dick.epub"))
        Samples.epub(file("Download/Router manual.epub"), title = "Router manual")
        val library = library()
        library.addFolders(listOf("$root/Books", "$root/Download"))
        val look = files.holding { library.lookSoon() }

        library.removeFolder("$root/Download")
        val after = library.lookSoon()
        files.letGo()
        look.await()

        assertEquals(
            setOf("Books/Moby-Dick.epub"),
            library.recentlyAdded
                .first()
                .map {
                    it.path.removePrefix("$root/")
                }
                .toSet(),
        )
        after.await()
        assertEquals(setOf("Books/Moby-Dick.epub"), library.shelvedPaths())
    }

    /**
     * The device, with a folder that can't be read, and a look that can be held still part-way, at
     * its first listing, until it's let go.
     */
    private class Gate(private val inner: FileSystem) : FileSystem by inner {
        @Volatile var blocked: String? = null
        @Volatile private var hold: CompletableDeferred<Unit>? = null
        @Volatile private var entered: CompletableDeferred<Unit>? = null

        override suspend fun list(path: String): List<Entry> {
            hold?.let {
                entered?.complete(Unit)
                it.await()
            }
            if (path == blocked) throw FileSystemException.AccessDenied(path)
            return inner.list(path)
        }

        /** The paths of the files opened, in order. */
        val opened = CopyOnWriteArrayList<String>()

        /** The name of the file a look is held still at as it reads it, if one is. */
        @Volatile private var heldAt: String? = null
        @Volatile private var reading: CompletableDeferred<Unit>? = null
        @Volatile private var opening: CompletableDeferred<Unit>? = null

        override suspend fun open(path: String): Source {
            val held = heldAt
            if (held == null || !path.endsWith("/$held"))
                return inner.open(path).also { opened += path }
            // Read whole first, as what has a file open still reads it once it's deleted.
            val bytes = inner.open(path).use { it.bytesAt(0, it.size.toInt()) }
            opened += path
            heldAt = null
            opening?.complete(Unit)
            reading?.await()
            return object : Source {
                override val size = bytes.size.toLong()

                override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
                    if (position >= size) return -1
                    val count = minOf(length.toLong(), size - position).toInt()
                    bytes.copyInto(into, at, position.toInt(), position.toInt() + count)
                    return count
                }

                override fun close() = Unit
            }
        }

        /**
         * Starts a look with [start] and returns once it's opened the file called [name], which it
         * reads once it's let go.
         */
        suspend fun <T> reading(name: String, start: () -> T): T {
            reading = CompletableDeferred()
            heldAt = name
            val opened = CompletableDeferred<Unit>().also { opening = it }
            return start().also { opened.await() }
        }

        /** Starts a look with [start] and returns once it's held at its first listing. */
        suspend fun <T> holding(start: () -> T): T {
            hold = CompletableDeferred()
            val inside = CompletableDeferred<Unit>().also { entered = it }
            return start().also { inside.await() }
        }

        fun letGo() {
            val held = hold
            hold = null
            held?.complete(Unit)
            reading?.complete(Unit)
        }
    }
}

/** The book [fingerprint] by [author] alone, to be read again, as kendai's database was. */
internal fun LibraryDatabase.asBefore(fingerprint: String, author: String) {
    val db = openHelper.writableDatabase
    db.execSQL("DELETE FROM authors WHERE fingerprint = ?", arrayOf(fingerprint))
    db.execSQL(
        "INSERT INTO authors (fingerprint, position, name, sortName) VALUES (?, 0, ?, '')",
        arrayOf(fingerprint, author),
    )
    db.execSQL("INSERT INTO rereads (fingerprint) VALUES (?)", arrayOf(fingerprint))
}
