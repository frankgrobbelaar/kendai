package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.jobs.FakeConverter
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.Groups
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.Highlight
import io.github.frankgrobbelaar.kendai.places.HighlightColour.Ochre
import io.github.frankgrobbelaar.kendai.places.HighlightColour.Sage
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.places.ReadingData
import io.github.frankgrobbelaar.kendai.servers.ReversingCipher
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.CategoryName
import io.github.frankgrobbelaar.kendai.ui.library.ChosenReading
import io.github.frankgrobbelaar.kendai.ui.library.ForChosen
import io.github.frankgrobbelaar.kendai.ui.library.HomeList
import io.github.frankgrobbelaar.kendai.ui.library.LibraryUiState
import io.github.frankgrobbelaar.kendai.ui.library.LibraryView
import io.github.frankgrobbelaar.kendai.ui.library.LibraryViewModel
import io.github.frankgrobbelaar.kendai.ui.library.MissingBook
import io.github.frankgrobbelaar.kendai.ui.library.Progress
import io.github.frankgrobbelaar.kendai.ui.library.Seeking
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The library's groups, Home's Continue reading and pinned groups, See all, statuses and hiding,
 * and the views by author, series and kind.
 */
@RunWith(RobolectricTestRunner::class)
class OrganiseViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private var made = 0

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
                .setQueryCoroutineContext(StandardTestDispatcher(main.dispatcher.scheduler))
                .build()
        Samples.epub(file("Books/Moby-Dick.epub"))
        Samples.epub(
            file("Books/Classics/Kokoro.epub"),
            title = "Kokoro",
            author = "Natsume Sōseki",
        )
        Samples.epub(
            file("Books/Classics/Botchan.epub"),
            title = "Botchan",
            author = "Natsume Sōseki",
        )
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun file(path: String) = File(folder.root, path).apply { parentFile?.mkdirs() }

    private suspend fun TestScope.libraryScreen(
        saved: SavedStateHandle = SavedStateHandle()
    ): LibraryViewModel {
        val servers =
            Servers(ServerStore(MemoryStore()), StoredSecrets(MemoryStore(), ReversingCipher()))
        val locations =
            Locations(
                device = DeviceFileSystem(),
                serverOf = { servers.find(it) },
                connect = { error("No servers here") },
            )
        val offline = FetchedBooks(File(folder.root, ".offline"), locations, allocate = { _, _ -> })
        val library =
            Library(
                dao = database.library(),
                files = locations,
                covers = Covers(File(folder.root, ".covers")),
                scope = backgroundScope,
                storageRoot = root,
            )
        library.addFolders(listOf("$root/Books"))
        val screen =
            LibraryViewModel(
                library = library,
                settings = KendaiSettings(MemoryStore()),
                storageAccess = { true },
                jobs =
                    Jobs(
                        scope = backgroundScope,
                        folder = File(folder.root, ".jobs"),
                        converter = FakeConverter(),
                        shelf = { _, _, _, _ -> },
                        offline = offline,
                    ),
                servers = servers,
                groups =
                    Groups(
                        database.groups(),
                        io = StandardTestDispatcher(testScheduler),
                        newId = { "group-${++made}" },
                    ),
                states = BookStates(database.states(), io = StandardTestDispatcher(testScheduler)),
                saved = saved,
                offline = offline,
                deviceName = "Device",
                readingData =
                    ReadingData(
                        database.readingData(),
                        OpenBooks(),
                        io = StandardTestDispatcher(testScheduler),
                    ),
                compute = StandardTestDispatcher(testScheduler),
            )
        backgroundScope.launch { screen.state.collect {} }
        return screen
    }

    /** The library's three books, once they're found. */
    private suspend fun LibraryViewModel.books(): Map<String, BookItem> =
        state.first { it.recent?.size == 3 }.recent.orEmpty().associateBy { it.title }

    /** Waits for the state that [ready] says is the one, and returns it. */
    private suspend fun LibraryViewModel.until(ready: (LibraryUiState) -> Boolean) =
        state.first(ready)

    @Test
    fun `home's continue reading has the books being read, the one read last first`() = runTest {
        val screen = libraryScreen()
        val books = screen.books()
        val places = database.places()
        val page3 = """{"href": "c.xhtml", "type": "text/html", "locations": {"position": 3}}"""
        places.keep(PlaceEntity(books.getValue("Moby-Dick").fingerprint, page3, 0.25, savedAt = 2))
        places.keep(PlaceEntity(books.getValue("Kokoro").fingerprint, page3, 0.5, savedAt = 5))
        // Read to the end, so no longer being read.
        places.keep(PlaceEntity(books.getValue("Botchan").fingerprint, page3, 1.0, savedAt = 9))

        val home = screen.until { state -> state.recent.orEmpty().all { it.progress != null } }

        val reading = home.reading.orEmpty()
        assertEquals(listOf("Kokoro", "Moby-Dick"), reading.map { it.title })
        assertEquals(Progress(0.25f, 25, page = 3), reading.last().progress)
        // Recently added says how far through, but not the page.
        val botchan = home.recent.orEmpty().single { it.title == "Botchan" }
        assertEquals(Progress(1f, 100), botchan.progress)
    }

    @Test
    fun `see all shows a home list on its own page, and up goes back home`() = runTest {
        val screen = libraryScreen()
        val books = screen.books()

        screen.seeAll(HomeList.RecentlyAdded)
        val page = screen.until { it.seeing == HomeList.RecentlyAdded }
        assertTrue(page.canGoUp)
        assertEquals(books.values.map { it.path }.toSet(), page.books.map { it.path }.toSet())

        screen.up()
        val home = screen.until { it.seeing == null }
        assertFalse(home.canGoUp)
        assertEquals(LibraryView.Home, home.view)
    }

    @Test
    fun `groups hold books from anywhere, nest, and show on home once pinned`() = runTest {
        val screen = libraryScreen()
        val books = screen.books()
        screen.makeGroup("Japan", parent = null)
        screen.until { it.groups.size == 1 }
        screen.makeGroup(" Classics ", parent = "group-1")
        screen.until { it.groups.size == 2 }

        screen.toggle(books.getValue("Kokoro"))
        screen.toggle(books.getValue("Moby-Dick"))
        screen.until { it.selected.size == 2 }
        screen.setChosenIn("group-2", inside = true)
        assertEquals(setOf("group-2"), screen.until { it.ticked.isNotEmpty() }.ticked)
        screen.clearSelection()

        screen.show(LibraryView.Groups)
        val top = screen.until { it.groupShelf != null }
        assertEquals(
            listOf("Japan" to 0, "Classics" to 1),
            top.groups.map { it.group.name to it.depth },
        )
        assertEquals(listOf("Japan"), top.groupShelf?.groups?.map { it.name })
        assertEquals(2, top.groups.first().group.count.books)

        screen.openGroup("group-2")
        val classics = screen.until { it.group?.id == "group-2" }
        assertEquals(listOf("Japan", "Classics"), classics.groupShelf?.crumbs?.map { it.name })
        assertEquals(listOf("Kokoro", "Moby-Dick"), classics.books.map { it.title })
        // A group's book says it's on the device, where Home says its folder.
        assertTrue(classics.books.all { it.meta.endsWith(" · Device") })
        assertTrue(books.getValue("Kokoro").meta.endsWith(" · Classics"))
        assertTrue(classics.canGoUp)

        screen.up()
        assertEquals("group-1", screen.until { it.group?.id == "group-1" }.group?.id)
        screen.pinGroup("group-2", pinned = true)
        assertEquals(
            listOf("Classics"),
            screen.until { it.pinned.isNotEmpty() }.pinned.map { it.name },
        )
    }

    @Test
    fun `a pinned group opened from home goes back home, unless gone up past it`() = runTest {
        val screen = libraryScreen()
        screen.books()
        screen.makeGroup("Games", parent = null)
        screen.until { it.groups.size == 1 }
        screen.makeGroup("Starfall", parent = "group-1")
        screen.until { it.groups.size == 2 }

        screen.openPinned("group-2")
        assertEquals(LibraryView.Groups, screen.until { it.group?.id == "group-2" }.view)
        screen.up()
        val home = screen.until { it.view == LibraryView.Home }
        assertNull(home.groupShelf)

        screen.openPinned("group-2")
        screen.until { it.group?.id == "group-2" }
        screen.openGroup("group-1")
        screen.until { it.group?.id == "group-1" }
        screen.up()
        val top = screen.until { it.groupShelf?.group == null && it.groupShelf != null }
        assertEquals(LibraryView.Groups, top.view)
        assertFalse(top.canGoUp)
    }

    @Test
    fun `moving the books chosen takes them out of the group open alone, into the one chosen`() =
        runTest {
            val screen = libraryScreen()
            val kokoro = screen.books().getValue("Kokoro")
            listOf("To read", "Classics", "Favourites").forEachIndexed { index, name ->
                screen.makeGroup(name, parent = null)
                screen.until { it.groups.size == index + 1 }
            }
            screen.toggle(kokoro)
            screen.until { it.selected.isNotEmpty() }
            screen.setChosenIn("group-1", inside = true)
            screen.setChosenIn("group-2", inside = true)
            screen.until { it.ticked.size == 2 }

            // Inside To read, out of it alone.
            screen.show(LibraryView.Groups)
            screen.openGroup("group-1")
            screen.toggle(screen.until { it.group?.id == "group-1" }.books.single())
            screen.until { it.selected.isNotEmpty() }
            screen.moveChosenTo("group-3")
            assertTrue(screen.until { it.group?.count?.books == 0 }.selected.isEmpty())

            // With no group open, as a sheet left open over Home could ask, only into it.
            screen.show(LibraryView.Home)
            screen.until { it.view == LibraryView.Home && it.groupShelf == null }
            screen.toggle(kokoro)
            assertEquals(setOf("group-2", "group-3"), screen.until { it.ticked.size == 2 }.ticked)
            screen.moveChosenTo("group-1")
            screen.toggle(kokoro)
            assertEquals(3, screen.until { it.ticked.size == 3 }.ticked.size)
        }

    @Test
    fun `a name of only spaces makes and renames nothing, and a group never goes inside itself`() =
        runTest {
            val screen = libraryScreen()
            screen.makeGroup("Games", parent = null)
            screen.until { it.groups.size == 1 }
            screen.makeGroup("Starfall", parent = "group-1")
            screen.until { it.groups.size == 2 }

            // Each as a sheet left open over an older view could ask; none of them throws.
            screen.makeGroup("  ", parent = null)
            screen.renameGroup("group-1", " ")
            screen.moveGroup("group-1", parent = "group-2")
            screen.moveGroup("group-1", parent = "group-1")
            screen.makeGroup("Tidewater", parent = null)

            val groups = screen.until { it.groups.size == 3 }.groups
            assertEquals(
                listOf("Games" to 0, "Starfall" to 1, "Tidewater" to 0),
                groups.map { it.group.name to it.depth },
            )
        }

    @Test
    fun `a group made for the books chosen holds them, and moving them there stops choosing`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.books()
            screen.toggle(books.getValue("Botchan"))
            screen.until { it.selected.isNotEmpty() }

            screen.makeGroup("To read", parent = null, forChosen = ForChosen.Add)
            assertEquals(setOf("group-1"), screen.until { it.ticked.isNotEmpty() }.ticked)

            screen.clearSelection()

            // Moving is from the group open: out of To read, into a group made for it.
            screen.show(LibraryView.Groups)
            screen.openGroup("group-1")
            val toRead = screen.until { it.group?.id == "group-1" && it.books.isNotEmpty() }
            screen.toggle(toRead.books.single())
            screen.until { it.selected.isNotEmpty() }
            screen.makeGroup("Next", parent = null, forChosen = ForChosen.Move)
            val moved = screen.until {
                it.groups.size == 2 && it.selected.isEmpty() && it.group?.count?.books == 0
            }
            assertEquals(1, moved.groups.single { it.group.name == "Next" }.group.count.books)
        }

    @Test
    fun `removing books chosen leaves the rest, and deleting the group open shows its group`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.books()
            screen.makeGroup("Japan", parent = null)
            screen.until { it.groups.size == 1 }
            screen.makeGroup("Classics", parent = "group-1")
            screen.until { it.groups.size == 2 }
            screen.toggle(books.getValue("Kokoro"))
            screen.toggle(books.getValue("Botchan"))
            screen.until { it.selected.size == 2 }
            screen.setChosenIn("group-1", inside = true)
            screen.until { it.ticked.isNotEmpty() }

            screen.show(LibraryView.Groups)
            screen.openGroup("group-1")
            val japan = screen.until { it.group?.id == "group-1" && it.books.size == 2 }
            screen.toggle(japan.books.single { it.title == "Kokoro" })
            screen.until { it.selected.size == 1 }
            screen.removeChosen()
            assertEquals(
                listOf("Botchan"),
                screen.until { it.books.size == 1 }.books.map { it.title },
            )
            assertTrue(screen.state.value.selected.isEmpty())

            screen.openGroup("group-2")
            screen.until { it.group?.id == "group-2" }
            screen.deleteGroup("group-2", withGroupsInside = false)
            val back = screen.until { it.groups.size == 1 }
            assertEquals("group-1", back.group?.id)
            assertEquals(listOf("Japan"), back.groups.map { it.group.name })
        }

    @Test
    fun `a book whose files have gone stays in its groups, missing, until it's found or removed`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.books()
            val kokoro = books.getValue("Kokoro")
            read(kokoro, page = 3, progression = 0.5, at = 1)
            screen.toggle(kokoro)
            screen.toggle(books.getValue("Botchan"))
            screen.until { it.selected.size == 2 }
            screen.makeGroup("Japan", parent = null, forChosen = ForChosen.Add)
            screen.until { it.ticked.isNotEmpty() }
            screen.clearSelection()
            screen.show(LibraryView.Groups)
            screen.openGroup("group-1")
            screen.until { it.group?.id == "group-1" && it.books.size == 2 }
            val file = File(folder.root, "Books/Classics/Kokoro.epub")
            val bytes = file.readBytes()

            file.delete()
            screen.refresh()

            val japan = screen.until { it.groupShelf?.missing.orEmpty().isNotEmpty() }
            assertEquals(listOf("Botchan"), japan.books.map { it.title })
            val missing = japan.groupShelf?.missing.orEmpty().single()
            assertEquals("Kokoro", missing.book.title)
            assertEquals("Natsume Sōseki · EPUB", missing.book.meta)
            assertEquals("Device › Books › Classics", missing.lastSeen)
            // It isn't counted, as it can't be read.
            assertEquals(1, japan.group?.count?.books)

            // Find it looks through the library's folders, then says it's done, not finding it.
            screen.missing.find(kokoro.fingerprint)
            assertEquals(
                Seeking(kokoro.fingerprint, done = true),
                screen.until { it.seeking?.done == true }.seeking,
            )
            screen.missing.forget()
            assertNull(screen.until { it.seeking == null }.seeking)

            // Back anywhere the library looks, it's found.
            file("Books/Found/Kokoro.epub").writeBytes(bytes)
            screen.missing.find(kokoro.fingerprint)
            val found = screen.until { it.books.size == 2 && it.seeking?.done == true }
            assertEquals(emptyList<MissingBook>(), found.groupShelf?.missing)

            // Gone again, Remove from library takes it out of its groups, keeping its place.
            File(folder.root, "Books/Found/Kokoro.epub").delete()
            screen.refresh()
            screen.until { it.groupShelf?.missing.orEmpty().isNotEmpty() }
            screen.missing.remove(kokoro.fingerprint)
            val removed = screen.until {
                it.groupShelf?.missing.orEmpty().isEmpty() && it.books.size == 1
            }
            assertEquals(1, removed.group?.count?.books)
            assertEquals(emptyList<Any>(), database.library().missing().first())
            assertEquals(0.5, database.places().place(kokoro.fingerprint)?.progression)
        }

    /** Leaves [book] on [page], as far through as [progression], [at] a time. */
    private suspend fun read(book: BookItem, page: Int, progression: Double, at: Long) {
        val locator =
            """{"href": "c.xhtml", "type": "text/html", "locations": {"position": $page}}"""
        database.places().keep(PlaceEntity(book.fingerprint, locator, progression, savedAt = at))
    }

    private fun LibraryUiState.readingTitles() = reading.orEmpty().map { it.title }

    @Test
    fun `books marked by hand leave continue reading or join it, until they're read on`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.books()
            read(books.getValue("Moby-Dick"), page = 3, progression = 0.25, at = 2)
            read(books.getValue("Kokoro"), page = 3, progression = 0.5, at = 5)
            screen.until { it.readingTitles() == listOf("Kokoro", "Moby-Dick") }

            screen.toggle(books.getValue("Kokoro"))
            screen.until { it.selected.isNotEmpty() }
            screen.marking.status(ReadingStatus.Finished)
            screen.until { it.selected.isEmpty() && it.readingTitles() == listOf("Moby-Dick") }

            // Marked being read before it's ever opened, it's the one marked last.
            screen.toggle(books.getValue("Botchan"))
            screen.until { it.selected.isNotEmpty() }
            screen.marking.status(ReadingStatus.Reading)
            screen.until { it.readingTitles() == listOf("Botchan", "Moby-Dick") }

            // Opened where it was left, Kokoro is still finished; read on, it's being read again.
            read(books.getValue("Kokoro"), page = 3, progression = 0.5, at = 7)
            read(books.getValue("Kokoro"), page = 4, progression = 0.51, at = 8)
            screen.until { "Kokoro" in it.readingTitles() }
        }

    @Test
    fun `the books chosen say what they're marked, so the actions offer what would change it`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.books()
            read(books.getValue("Moby-Dick"), page = 3, progression = 0.25, at = 2)
            screen.until { it.readingTitles() == listOf("Moby-Dick") }

            screen.toggle(books.getValue("Moby-Dick"))
            screen.toggle(books.getValue("Kokoro"))
            val chosen = screen.until { it.selected.size == 2 }.marks
            assertEquals(setOf(ReadingStatus.Reading, ReadingStatus.New), chosen.statuses)
            assertTrue(chosen.changes(ReadingStatus.Finished))
            assertEquals(false to true, chosen.favourites to chosen.others)

            screen.marking.favourite(true)
            screen.until { it.selected.isEmpty() }
            screen.toggle(books.getValue("Kokoro"))
            val starred = screen.until { it.selected.size == 1 && it.marks.favourites }.marks
            assertFalse(starred.others)
            assertFalse(starred.changes(ReadingStatus.New))
        }

    /** The [words] [through] a book, as a highlight or a bookmark keeps them. */
    private fun words(words: String, through: Double) =
        Locator(
            href = Url("c.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(totalProgression = through),
            text = Locator.Text(highlight = words),
        )

    @Test
    fun `clearing reading data makes the books chosen new everywhere, keeping their stars`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.books()
            val moby = books.getValue("Moby-Dick")
            val kokoro = books.getValue("Kokoro")
            read(moby, page = 3, progression = 0.25, at = 2)
            read(kokoro, page = 3, progression = 0.5, at = 5)
            val marks = Marks(database.marks(), io = StandardTestDispatcher(testScheduler))
            marks.highlight(moby.fingerprint, words("Call me Ishmael.", 0.01), Ochre, "Famous")
            marks.highlight(moby.fingerprint, words("Some years ago", 0.02), Sage)
            marks.bookmark(kokoro.fingerprint, words("", 0.5))
            screen.toggle(moby)
            screen.until { it.selected.isNotEmpty() }
            screen.marking.favourite(true)
            screen.until { it.selected.isEmpty() }
            screen.toggle(kokoro)
            screen.until { it.selected.isNotEmpty() }
            screen.marking.status(ReadingStatus.Finished)
            screen.until { it.selected.isEmpty() && it.readingTitles() == listOf("Moby-Dick") }

            screen.toggle(moby)
            screen.toggle(kokoro)
            val chosen = screen.until { it.selected.size == 2 && it.chosenReading.placed == 2 }
            assertEquals(
                ChosenReading(
                    2,
                    notes = 1,
                    bookmarks = 1,
                    placed = 2,
                    chosen.chosenReading.exported,
                ),
                chosen.chosenReading,
            )
            assertEquals(listOf("Moby-Dick"), chosen.chosenReading.exported.map { it.title })
            screen.reading.clear()

            val cleared = screen.until { state ->
                state.selected.isEmpty() && state.recent.orEmpty().all { it.progress == null }
            }
            assertEquals(emptyList<String>(), cleared.readingTitles())
            screen.toggle(moby)
            screen.toggle(kokoro)
            val again = screen.until { it.selected.size == 2 && it.marks.statuses.size == 1 }
            assertEquals(setOf(ReadingStatus.New), again.marks.statuses)
            assertTrue(again.marks.favourites)
            assertEquals(ChosenReading(), again.chosenReading)
            assertEquals(emptyList<Highlight>(), marks.highlights(moby.fingerprint).first())
        }

    @Test
    fun `the highlights exported are the books chosen's that have any, in the view's order`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.books()
            val marks = Marks(database.marks(), io = StandardTestDispatcher(testScheduler))
            val moby = books.getValue("Moby-Dick")
            val kokoro = books.getValue("Kokoro")
            marks.highlight(moby.fingerprint, words("Some years ago", 0.02), Sage)
            marks.highlight(moby.fingerprint, words("Call me Ishmael.", 0.01), Ochre, "Famous")
            marks.highlight(kokoro.fingerprint, words("Sensei", 0.1), Ochre)

            books.values.forEach(screen::toggle)
            val chosen = screen.until { it.selected.size == 3 && it.chosenReading.highlights == 3 }
            val exported = screen.reading.exported()

            val order = chosen.chosen.map { it.title }.filter { it != "Botchan" }
            assertEquals(order, exported.map { it.book.title })
            assertEquals(order, chosen.chosenReading.exported.map { it.title })
            assertEquals(
                listOf("Call me Ishmael." to "Famous", "Some years ago" to ""),
                exported
                    .single { it.book.title == "Moby-Dick" }
                    .highlights
                    .map { it.words to it.note },
            )
        }

    @Test
    fun `a group counts its books being read and finished`() = runTest {
        val screen = libraryScreen()
        val books = screen.books()
        read(books.getValue("Moby-Dick"), page = 3, progression = 0.25, at = 2)
        read(books.getValue("Botchan"), page = 9, progression = 1.0, at = 3)
        screen.makeGroup("Shelf", parent = null)
        screen.until { it.groups.size == 1 }
        books.values.forEach(screen::toggle)
        screen.until { it.selected.size == 3 }
        screen.setChosenIn("group-1", inside = true)

        val shelf = screen.until { it.groups.single().group.count.books == 3 }.groups.single()
        assertEquals(1 to 1, shelf.group.reading to shelf.group.finished)
    }

    @Test
    fun `hidden books and folders leave every view, and come back unhidden`() = runTest {
        val screen = libraryScreen()
        val books = screen.books()
        read(books.getValue("Kokoro"), page = 3, progression = 0.5, at = 5)
        screen.makeGroup("Japan", parent = null)
        screen.until { it.groups.size == 1 }
        screen.toggle(books.getValue("Kokoro"))
        screen.toggle(books.getValue("Botchan"))
        screen.until { it.selected.size == 2 }
        screen.setChosenIn("group-1", inside = true)
        screen.until { it.groups.single().group.count.books == 2 }
        screen.clearSelection()

        screen.toggle(books.getValue("Kokoro"))
        screen.until { it.selected.size == 1 }
        screen.marking.hide()

        val hidden = screen.until { it.recent?.size == 2 }
        assertEquals(emptyList<String>(), hidden.readingTitles())
        assertEquals(1, hidden.groups.single().group.count.books)

        // A folder hidden from the folder view takes the books in it from every view too.
        screen.show(LibraryView.Folders)
        screen.open("$root/Books")
        val classics = "$root/Books/Classics"
        screen.until { state -> state.shelf?.folders?.any { it.path == classics } == true }
        screen.marking.hideFolder(classics)
        val left = screen.until { it.shelf?.folders?.isEmpty() == true && it.recent?.size == 1 }
        assertEquals(listOf("Moby-Dick"), left.shelf?.books?.map { it.title })
        assertEquals(0, left.groups.single().group.count.books)

        val states = BookStates(database.states(), io = StandardTestDispatcher(testScheduler))
        states.unhideFolder(classics)
        states.unhide(books.getValue("Kokoro").fingerprint)
        screen.until { it.recent?.size == 3 && it.readingTitles() == listOf("Kokoro") }
    }

    /** The names of the rows of the view by author, series or kind showing. */
    private fun LibraryUiState.rowNames(): List<String> =
        categories?.rows.orEmpty().map { (it.name as CategoryName.Named).text }

    @Test
    fun `the views by author, series and kind each keep a page open, which up leaves`() = runTest {
        val saved = SavedStateHandle()
        val screen = libraryScreen(saved)
        screen.books()

        screen.show(LibraryView.Authors)
        val authors = screen.until { it.categories?.rows?.size == 2 }
        assertEquals(listOf("Herman Melville", "Natsume Sōseki"), authors.rowNames())
        screen.categories.open(LibraryView.Authors, authors.categories?.rows?.last()?.key)
        val soseki = screen.until { it.category != null }
        assertEquals(listOf("Botchan", "Kokoro"), soseki.books.map { it.title })
        assertTrue(soseki.canGoUp)
        screen.selectAll()
        assertEquals(2, screen.until { it.selected.isNotEmpty() }.chosen.size)

        // Each view keeps its own page, the series' books in reading order, then by title.
        screen.show(LibraryView.Series)
        val series = screen.until { it.view == LibraryView.Series && it.categories != null }
        assertEquals(listOf("Sea stories"), series.rowNames())
        assertTrue(series.selected.isEmpty())
        screen.categories.open(LibraryView.Series, series.categories?.rows?.single()?.key)
        val sea = screen.until { it.view == LibraryView.Series && it.category != null }
        assertEquals(listOf("Botchan", "Kokoro", "Moby-Dick"), sea.books.map { it.title })
        // And they outlive kendai being closed behind its back.
        val again = libraryScreen(SavedStateHandle(saved.keys().associateWith { saved[it] }))
        again.show(LibraryView.Authors)
        assertEquals(
            listOf("Botchan", "Kokoro"),
            again.until { it.category != null }.books.map { it.title },
        )

        again.up()

        val top = again.until { it.view == LibraryView.Authors && it.categories?.rows?.size == 2 }
        assertFalse(top.canGoUp)
        assertEquals(emptyList<BookItem>(), top.books)
        again.show(LibraryView.Kinds)
        val kinds = again.until { it.view == LibraryView.Kinds && it.categories != null }
        assertEquals(listOf(3), kinds.categories?.rows.orEmpty().map { it.count.books })
    }

    @Test
    fun `a page asked for in a view not showing, as from a row gone, opens nothing`() = runTest {
        val screen = libraryScreen()
        screen.books()
        screen.show(LibraryView.Series)
        screen.until { it.view == LibraryView.Series && it.categories != null }

        screen.categories.open(LibraryView.Authors, "herman melville")
        screen.categories.open(LibraryView.Groups, "herman melville")
        screen.show(LibraryView.Authors)

        val authors = screen.until { it.view == LibraryView.Authors && it.categories != null }
        assertNull(authors.category)
        assertEquals(2, authors.categories?.rows?.size)
    }

    @Test
    fun `a page whose books are all hidden closes, so it doesn't open again when they're back`() =
        runTest {
            val screen = libraryScreen()
            val moby = screen.books().getValue("Moby-Dick").fingerprint
            screen.show(LibraryView.Authors)
            screen.until { it.categories?.rows?.size == 2 }
            screen.categories.open(LibraryView.Authors, "herman melville")
            screen.until { it.category != null }
            val states = BookStates(database.states(), io = StandardTestDispatcher(testScheduler))

            states.hide(listOf(moby))
            screen.until { it.categories?.rows?.size == 1 && it.category == null }
            states.unhide(moby)

            val back = screen.until { it.categories?.rows?.size == 2 || it.category != null }
            assertNull(back.category)
        }

    @Test
    fun `hidden books leave the views by author, series and kind, and their counts`() = runTest {
        val screen = libraryScreen()
        val books = screen.books()
        screen.show(LibraryView.Series)
        screen.until { it.categories?.rows?.singleOrNull()?.count?.books == 3 }

        BookStates(database.states(), io = StandardTestDispatcher(testScheduler))
            .hide(listOf(books.getValue("Moby-Dick").fingerprint))

        screen.until { it.categories?.rows?.singleOrNull()?.count?.books == 2 }
        screen.show(LibraryView.Authors)
        val authors = screen.until { it.view == LibraryView.Authors && it.categories != null }
        assertEquals(listOf("Natsume Sōseki"), authors.rowNames())
    }

    @Test
    fun `a folder the folder view no longer shows isn't hidden`() = runTest {
        val screen = libraryScreen()
        screen.books()
        screen.show(LibraryView.Folders)
        screen.until { it.shelf != null }

        screen.marking.hideFolder("$root/Elsewhere")

        assertEquals(emptyList<Any>(), BookStates(database.states()).hiddenFolders.first())
    }
}
