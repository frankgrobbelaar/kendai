package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's Continue reading and pinned groups, See all, the groups view with its questions, and the
 * views by author, series and kind.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class OrganiseScreenTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private var stoppedChoosing = false
    private var asked = 0

    private val organise =
        OrganiseActions(
            onUp = { calls += "up" },
            onSeeAll = { calls += "see all $it" },
            onOpenGroup = { calls += "open $it" },
            onOpenPinned = { calls += "open pinned $it" },
            onMake = { name, parent, forChosen -> calls += "make $name in $parent for $forChosen" },
            onPin = { id, pinned -> calls += "pin $id $pinned" },
            onRename = { id, name -> calls += "rename $id $name" },
            onMove = { id, parent -> calls += "move $id into $parent" },
            onDelete = { id, deep -> calls += "delete $id, the groups inside too: $deep" },
            onSetChosenIn = { id, inside -> calls += "chosen in $id $inside" },
            onMoveChosenTo = { calls += "move chosen to $it" },
            onRemoveChosen = { calls += "remove chosen" },
            marking =
                MarkActions(
                    onMark = { calls += "mark $it" },
                    onFavour = { calls += "favourite $it" },
                    onHide = { calls += "hide" },
                ),
            onHideFolder = { calls += "hide folder $it" },
            onOpenCategory = { view, key -> calls += "open category $view $key" },
        )

    /** Shows Library as [state] has it, with [rail] taken from the window's width beside it. */
    private fun show(rail: Dp = 0.dp, state: () -> LibraryUiState) {
        compose.setContent { Library(state(), Modifier.padding(start = rail)) }
    }

    @Composable
    private fun Library(state: LibraryUiState, modifier: Modifier = Modifier) {
        KendaiTheme {
            LibraryScreen(
                modifier = modifier,
                state = state,
                onView = {},
                onOpenFolder = {},
                onPlace = {},
                onRefresh = {},
                onAllowAccess = {},
                onChooseFolders = {},
                onOpenBook = {},
                onToggle = {},
                onSelectAll = {},
                onClearSelection = { stoppedChoosing = true },
                onConvert = {},
                organise = organise,
                sheet = SheetActions(onAsking = { asked++ }),
            )
        }
    }

    private fun book(title: String, progress: Progress? = null) =
        BookItem(
            fingerprint = title,
            path = "/storage/emulated/0/Books/$title.epub",
            title = title,
            author = "",
            format = BookFormat.Epub,
            meta = "EPUB · Books",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
            where = "Books",
            progress = progress,
        )

    private val games =
        GroupItem("games", "Games", groups = 1, count = BookCount(22, BookKind.Guide))
    private val starfall =
        GroupItem("starfall", "Starfall Tactics", parent = "games", count = BookCount(9))
    private val toRead = GroupItem("to-read", "To read", count = BookCount(8))
    private val lines = listOf(GroupLine(games, 0), GroupLine(starfall, 1), GroupLine(toRead, 0))

    private val moby = book("Moby-Dick", Progress(0.01f, 1, page = 3))
    private val walkthrough = book("Starfall walkthrough", Progress(0.61f, 61))

    @Test
    fun `home says how far through the books being read are, with the groups pinned there`() {
        show {
            LibraryUiState(
                recent = listOf(moby, walkthrough, book("Kokoro")),
                reading = listOf(moby, walkthrough),
                pinned = listOf(games.copy(pinned = true, reading = 2)),
                groups = lines,
            )
        }

        compose.onNodeWithText("Page 3 · 1%").assertIsDisplayed()
        compose.onNodeWithText("61%").assertIsDisplayed()
        // A pinned group says what it holds, as on the board, but not how much of it is read.
        compose.onNodeWithText("1 group · 22 guides").assertIsDisplayed()
        compose.onNodeWithText("Games").performClick()
        // TalkBack hears which list See all is for.
        compose.onNodeWithContentDescription("See all in Continue reading").performClick()

        assertEquals(listOf("open pinned games", "see all ContinueReading"), calls)
    }

    @Test
    @Config(qualifiers = "w1040dp-h650dp")
    fun `on a tablet, home has the pinned groups beside Recently added, as on its board`() {
        show {
            LibraryUiState(
                recent = listOf(moby, book("Kokoro")),
                reading = listOf(moby),
                pinned = listOf(games.copy(pinned = true), toRead.copy(pinned = true)),
                groups = lines,
            )
        }

        val pinned = compose.onNodeWithText("Pinned groups").getUnclippedBoundsInRoot()
        val recent = compose.onNodeWithText("Recently added").getUnclippedBoundsInRoot()
        assertEquals(pinned.top, recent.top)
        assertTrue(recent.left > pinned.right)
        // Two groups to a row still, and the books listed beside them.
        val toRead = compose.onNodeWithText("To read").getUnclippedBoundsInRoot()
        val kokoro = compose.onNodeWithText("Kokoro").getUnclippedBoundsInRoot()
        assertTrue(kokoro.left > toRead.right)
        compose.onNodeWithText("Games").performClick()
        compose.onNodeWithContentDescription("See all in Recently added").performClick()
        assertEquals(listOf("open pinned games", "see all RecentlyAdded"), calls)
    }

    @Test
    @Config(qualifiers = "w640dp-h900dp")
    fun `a window a tablet's width has Home's columns, though the rail takes some of it`() {
        show(rail = 80.dp) {
            LibraryUiState(
                recent = listOf(moby, book("Kokoro")),
                reading = listOf(moby),
                pinned = listOf(games.copy(pinned = true), toRead.copy(pinned = true)),
                groups = lines,
            )
        }

        val pinned = compose.onNodeWithText("Pinned groups").getUnclippedBoundsInRoot()
        val recent = compose.onNodeWithText("Recently added").getUnclippedBoundsInRoot()
        assertEquals(pinned.top, recent.top)
    }

    @Test
    fun `a book that comes first in Continue reading shows, as the row was at its start`() {
        var reading by mutableStateOf((1..6).map { book("Book $it", Progress(0.1f, 10)) })
        show { LibraryUiState(recent = listOf(book("Dune")), reading = reading) }
        // The first card starts in line with the list, past the row's padding.
        compose.onNodeWithText("Book 1").assertLeftPositionInRootIsEqualTo(20.dp)

        reading = listOf(book("Kokoro", Progress(0.2f, 20))) + reading

        // All of it, not a sliver of it in the padding with the card that was first kept in line.
        compose.onNodeWithText("Kokoro").assertLeftPositionInRootIsEqualTo(20.dp)
        compose.onNodeWithText("Book 1").assertLeftPositionInRootIsEqualTo(130.dp)
    }

    @Test
    fun `a list's own page shows its books as covers, and Back goes home`() {
        show {
            LibraryUiState(
                recent = listOf(moby, book("Kokoro")),
                reading = listOf(moby),
                seeing = HomeList.RecentlyAdded,
            )
        }

        compose.onNodeWithText("Recently added").assertIsDisplayed()
        // How far through, if it's been opened, or else its format, then where it is.
        compose.onNodeWithText("1% · Books").assertIsDisplayed()
        compose.onNodeWithText("EPUB · Books").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf("up"), calls)
    }

    @Test
    fun `the groups view lists the pinned groups apart, and makes a group at the top`() {
        show {
            LibraryUiState(
                view = LibraryView.Groups,
                recent = emptyList(),
                groups = lines,
                groupShelf = GroupShelf(pinned = listOf(starfall), groups = listOf(games, toRead)),
            )
        }
        compose.onNodeWithText("PINNED TO HOME").assertIsDisplayed()
        compose.onNodeWithText("OTHER GROUPS").assertIsDisplayed()

        compose.onNodeWithText("New group").performClick()
        compose
            .onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
            .performTextInput("Tidewater")
        compose
            .onNodeWithContentDescription("Inside The top of Groups. Choose another group")
            .performClick()
        compose.onNode(hasText("Starfall Tactics") and hasAnyAncestor(isDialog())).performClick()
        // The keyboard's Done creates it, as the button does.
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performImeAction()

        assertEquals(listOf("make Tidewater in starfall for null"), calls)
    }

    @Test
    fun `a group's menu pins it at once, and deleting one that holds others asks about them`() {
        show {
            LibraryUiState(
                view = LibraryView.Groups,
                recent = emptyList(),
                groups = lines,
                groupShelf = GroupShelf(groups = listOf(games, toRead)),
            )
        }

        compose.onNodeWithText("Games").performTouchInput { longClick() }
        compose.onNodeWithText("Pin to home").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose
            .onNodeWithText(
                "Games holds 1 group. The 22 books in them stay in your library and on your devices."
            )
            .assertIsDisplayed()
        compose.onNodeWithText("Starfall Tactics stays.").assertIsDisplayed()
        compose.onNodeWithText("Delete Games and the 1 group in it").performClick()
        compose.onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()

        assertEquals(listOf("pin games true", "delete games, the groups inside too: true"), calls)
    }

    @Test
    fun `inside a group, its groups come first, then its books, and the way back up`() {
        show {
            LibraryUiState(
                view = LibraryView.Groups,
                recent = emptyList(),
                groups = lines,
                groupShelf =
                    GroupShelf(
                        group = games,
                        crumbs = listOf(games),
                        groups = listOf(starfall),
                        books = listOf(book("Retro manual")),
                    ),
            )
        }

        compose.onNodeWithText("GROUPS INSIDE").assertIsDisplayed()
        compose.onNodeWithText("IN GAMES").assertIsDisplayed()
        compose.onNodeWithText("Retro manual").assertIsDisplayed()
        compose.onNodeWithText("Starfall Tactics").performClick()
        compose.onNode(hasText("Groups") and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf("open starfall", "open null", "up"), calls)
    }

    @Test
    fun `the books chosen are ticked into groups at once, and Done stops choosing them`() {
        val kokoro = book("Kokoro")
        show {
            LibraryUiState(
                recent = listOf(kokoro),
                groups = lines,
                selected = setOf(kokoro.path),
                chosen = listOf(kokoro),
                ticked = setOf("to-read"),
            )
        }

        compose.onNodeWithContentDescription("Add to group").performClick()
        compose.onNodeWithText("Add 1 book to groups").assertIsDisplayed()
        compose.onNodeWithText("Starfall Tactics").performClick()
        compose.onNodeWithText("To read").performClick()
        compose.onNodeWithText("Done").performClick()

        assertEquals(listOf("chosen in starfall true", "chosen in to-read false"), calls)
        assertTrue(stoppedChoosing)
    }

    @Test
    fun `away from a group, the books chosen are only added to groups, from a named list`() {
        val kokoro = book("Kokoro")
        show {
            LibraryUiState(
                recent = listOf(kokoro),
                groups = lines,
                selected = setOf(kokoro.path),
                chosen = listOf(kokoro),
            )
        }
        compose.onNodeWithText("Recently added · 1 book").assertIsDisplayed()

        compose.onNodeWithContentDescription("More options").performClick()

        compose.onNodeWithText("Add to group").assertIsDisplayed()
        compose.onNodeWithText("Move to group").assertDoesNotExist()
    }

    @Test
    fun `the books chosen in a group move out of it into another, or come out of it`() {
        val retro = book("Retro manual")
        show {
            LibraryUiState(
                view = LibraryView.Groups,
                recent = emptyList(),
                groups = lines,
                groupShelf =
                    GroupShelf(group = games, crumbs = listOf(games), books = listOf(retro)),
                selected = setOf(retro.path),
                chosen = listOf(retro),
            )
        }

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Move to group").performClick()
        compose
            .onNodeWithText("Out of Games, into the group you choose. Files don't move.")
            .assertIsDisplayed()
        compose.onNodeWithText("To read").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Remove from Games").performClick()

        assertEquals(listOf("move chosen to to-read", "remove chosen"), calls)
    }

    @Test
    fun `a group says how many of its books are being read, and how many are finished`() {
        show {
            LibraryUiState(
                view = LibraryView.Groups,
                recent = emptyList(),
                groups = lines,
                groupShelf =
                    GroupShelf(
                        groups = listOf(starfall.copy(reading = 2), toRead.copy(finished = 1))
                    ),
            )
        }

        compose.onNodeWithText("9 books · 2 reading").assertIsDisplayed()
        compose.onNodeWithText("8 books · 1 finished").assertIsDisplayed()
    }

    @Test
    fun `the bar marks the books chosen finished, unless they all are, and the sheet marks more`() {
        val kokoro = book("Kokoro")
        var marks by mutableStateOf(ChosenMarks(setOf(ReadingStatus.Reading), others = true))
        show {
            LibraryUiState(
                recent = listOf(kokoro),
                groups = lines,
                selected = setOf(kokoro.path),
                chosen = listOf(kokoro),
                marks = marks,
            )
        }

        compose.onNodeWithContentDescription("Mark finished").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Mark reading").assertDoesNotExist()
        compose.onNodeWithText("Mark new").performScrollTo().performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Favourite").performScrollTo().performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Hide").performScrollTo().performClick()
        marks = ChosenMarks(setOf(ReadingStatus.Finished), favourites = true)
        compose.onNodeWithContentDescription("Mark finished").assertDoesNotExist()

        assertEquals(
            listOf("mark Finished", "mark New", "favourite true", "hide"),
            calls,
        )
    }

    @Test
    fun `the sheets for the books chosen come back with them, after kendai's closed behind its back`() {
        val kokoro = book("Kokoro")
        val closeAndComeBack = showClosing {
            LibraryUiState(
                recent = listOf(kokoro),
                groups = lines,
                selected = setOf(kokoro.path),
                chosen = listOf(kokoro),
                chosenFiles = listOf(listOf(kokoro)),
            )
        }

        compose.onNodeWithContentDescription("More options").performClick()
        closeAndComeBack()
        compose.onNodeWithText("Mark new").assertIsDisplayed()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        closeAndComeBack()
        compose.onNodeWithText("Delete Kokoro for good?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Add to group").performClick()
        closeAndComeBack()
        compose.onNodeWithText("Add 1 book to groups").assertIsDisplayed()
    }

    @Test
    fun `a question about the books chosen holds them as they are, as it's asked`() {
        val kokoro = book("Kokoro")
        show {
            LibraryUiState(
                recent = listOf(kokoro),
                groups = lines,
                selected = setOf(kokoro.path),
                chosen = listOf(kokoro),
                chosenFiles = listOf(listOf(kokoro)),
            )
        }

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        assertEquals(1, asked)
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Add to group").performClick()
        assertEquals(2, asked)
    }

    @Test
    fun `a question left open goes, if kendai comes back without the books it was about`() {
        val kokoro = book("Kokoro")
        val botchan = book("Botchan")
        // As when too many were chosen to keep, or they were on a server that's out of reach.
        var chosenThen by mutableStateOf(emptyList<BookItem>())
        val closeAndComeBack = showClosing { cameBack ->
            val chosen = if (cameBack) chosenThen else listOf(kokoro)
            LibraryUiState(
                recent = listOf(kokoro, botchan),
                selected = chosen.mapTo(mutableSetOf()) { it.path },
                chosen = chosen,
                chosenFiles = chosen.map { listOf(it) },
            )
        }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        compose.onNodeWithText("Delete Kokoro for good?").assertIsDisplayed()

        closeAndComeBack()
        compose.onNodeWithText("Delete Kokoro for good?").assertDoesNotExist()

        // Nor is it asked of the next book chosen.
        chosenThen = listOf(botchan)
        compose.onNodeWithContentDescription("More options").assertIsDisplayed()
        compose.onNodeWithText("Delete Botchan for good?").assertDoesNotExist()
    }

    @Test
    fun `the Sort and view sheet comes back too, after kendai's closed behind its back`() {
        val closeAndComeBack = showClosing {
            LibraryUiState(recent = listOf(moby), seeing = HomeList.RecentlyAdded)
        }

        compose.onNodeWithContentDescription("More options").performClick()
        closeAndComeBack()
        compose.onNodeWithText("SORT BY").assertIsDisplayed()
    }

    /**
     * Shows the library as [state] has it, to be closed behind its back and come back by what this
     * returns: Android closes kendai once it's saved what's open, and kendai comes back before the
     * library's loaded, with no books chosen and no list showing, until it has, as [state] has it
     * once it's come back.
     */
    private fun showClosing(state: (cameBack: Boolean) -> LibraryUiState): () -> Unit {
        var loaded by mutableStateOf(true)
        var cameBack by mutableStateOf(false)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            DisposableEffect(Unit) { onDispose { loaded = false } }
            Library(if (loaded) state(cameBack) else LibraryUiState(loaded = false))
        }
        return {
            restoration.emulateSavedInstanceStateRestore()
            compose.onNodeWithContentDescription("More options").assertDoesNotExist()
            cameBack = true
            loaded = true
        }
    }

    @Test
    fun `a long press on a folder offers to hide it from the library`() {
        val comics =
            FolderItem("/storage/emulated/0/Comics", "Comics", BookCount(31, BookKind.Comic))
        show {
            LibraryUiState(
                view = LibraryView.Folders,
                recent = emptyList(),
                places = listOf(Place.Device),
                shelf = Shelf(folders = listOf(comics)),
            )
        }

        compose.onNodeWithText("Comics").performTouchInput { longClick() }
        compose
            .onNodeWithText(
                "Its files stay where they are. Settings › Library folders brings it back."
            )
            .assertIsDisplayed()
        compose.onNodeWithText("Hide from the library").performClick()

        assertEquals(listOf("hide folder ${comics.path}"), calls)
    }

    private val hound = book("The Hound of the Baskervilles").copy(seriesNumber = "5")

    private val holmes =
        CategoryItem(
            key = "sherlock holmes",
            name = CategoryName.Named("Sherlock Holmes"),
            count = BookCount(9, BookKind.Book),
            by = "Arthur Conan Doyle",
            covers = listOf(book("A Study in Scarlet"), book("The Sign of the Four"), hound),
            finished = 4,
            fresh = 4,
            reading = hound,
            progress = 0.48f,
        )

    private val nemo =
        CategoryItem(
            key = "little nemo",
            name = CategoryName.Named("Little Nemo"),
            count = BookCount(3, BookKind.Comic),
            by = "Winsor McCay",
            covers = listOf(book("Little Nemo in Slumberland")),
            fresh = 2,
            reading = book("Little Nemo in Slumberland").copy(seriesNumber = "1"),
            progress = 0.13f,
        )

    private val tactics =
        CategoryItem(
            key = "starfall tactics",
            name = CategoryName.Named("Starfall Tactics"),
            count = BookCount(9, BookKind.Guide),
            finished = 2,
            fresh = 6,
            progress = 0.28f,
        )

    @Test
    fun `the series view says who wrote each series, how far through it you are, and what's next`() {
        show {
            LibraryUiState(
                view = LibraryView.Series,
                recent = emptyList(),
                categories = CategoryShelf(rows = listOf(holmes, nemo, tactics)),
            )
        }

        compose.onNodeWithText("Arthur Conan Doyle · 9 books").assertIsDisplayed()
        compose
            .onNodeWithText("4 finished · reading 5. The Hound of the Baskervilles")
            .assertIsDisplayed()
        compose.onNodeWithText("Winsor McCay · 3 volumes").assertIsDisplayed()
        compose.onNodeWithText("reading 1. Little Nemo in Slumberland").assertIsDisplayed()
        // A series with no author says what kind its books are.
        compose.onNodeWithText("Guides · 9 parts").assertIsDisplayed()
        compose.onNodeWithText("2 finished · not started 6").assertIsDisplayed()
        compose.onNodeWithText("Series").assertIsSelected()
        // Each name beside its covers, and each row below the last, at least as tall as its covers.
        val first = compose.onNodeWithText("Sherlock Holmes", useUnmergedTree = true)
        first.assertLeftPositionInRootIsEqualTo(102.dp)
        val firstEnd =
            compose
                .onNodeWithText(
                    "4 finished · reading 5. The Hound of the Baskervilles",
                    useUnmergedTree = true,
                )
                .getUnclippedBoundsInRoot()
                .bottom
        val second =
            compose.onNodeWithText("Little Nemo", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(second.top > firstEnd)
        assertTrue(second.top - first.getUnclippedBoundsInRoot().top >= 120.dp)

        compose.onNodeWithText("Little Nemo").performClick()

        assertEquals(listOf("open category Series little nemo"), calls)
    }

    @Test
    fun `a series' page numbers its books in reading order, under its name`() {
        val study = book("A Study in Scarlet").copy(seriesNumber = "1")
        val sign = book("The Sign of the Four").copy(seriesNumber = "2")
        show {
            LibraryUiState(
                view = LibraryView.Series,
                recent = emptyList(),
                categories =
                    CategoryShelf(open = holmes, books = listOf(study, sign, book("Annual"))),
            )
        }

        compose.onNodeWithText("Sherlock Holmes").assertIsDisplayed()
        compose.onNodeWithText("Series").assertIsDisplayed()
        // In their order, a row each.
        val one =
            compose
                .onNodeWithText("1. A Study in Scarlet", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
        val two =
            compose
                .onNodeWithText("2. The Sign of the Four", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
        assertTrue(two.top > one.bottom)
        assertTrue(two.top - one.top >= 70.dp)
        // A book without a number is named as it is.
        compose.onNodeWithText("Annual", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf("up"), calls)
    }

    @Test
    fun `choosing on an author's page names it`() {
        val emma = book("Emma")
        val austen = CategoryItem("jane austen", CategoryName.Named("Jane Austen"), BookCount(2))
        show {
            LibraryUiState(
                view = LibraryView.Authors,
                recent = emptyList(),
                categories = CategoryShelf(open = austen, books = listOf(emma, book("Persuasion"))),
                selected = setOf(emma.path),
                chosen = listOf(emma),
            )
        }

        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Jane Austen · 2 books").assertIsDisplayed()
    }

    @Test
    fun `choosing on a kind's page counts its books as its row does`() {
        val nemo = book("Little Nemo in Slumberland")
        val comics =
            CategoryItem(
                "Comic",
                CategoryName.OfKind(BookKind.Comic),
                BookCount(2, BookKind.Comic),
            )
        show {
            LibraryUiState(
                view = LibraryView.Kinds,
                recent = emptyList(),
                categories = CategoryShelf(open = comics, books = listOf(nemo, book("Watchmen"))),
                selected = setOf(nemo.path),
                chosen = listOf(nemo),
            )
        }

        compose.onNodeWithText("Comics · 2 comics").assertIsDisplayed()
    }

    @Test
    fun `the books with no author have a row of their own, kinds are named, and series can be none`() {
        var view by mutableStateOf(LibraryView.Authors)
        show {
            val row =
                when (view) {
                    LibraryView.Authors -> CategoryItem("", CategoryName.NoAuthor, BookCount(2))
                    else ->
                        CategoryItem(
                            "Comic",
                            CategoryName.OfKind(BookKind.Comic),
                            BookCount(3, BookKind.Comic),
                            fresh = 3,
                        )
                }
            LibraryUiState(
                view = view,
                recent = emptyList(),
                categories =
                    CategoryShelf(
                        rows = if (view == LibraryView.Series) emptyList() else listOf(row)
                    ),
            )
        }
        compose.onNodeWithText("No author").assertIsDisplayed()
        compose.onNodeWithText("2 books").assertIsDisplayed()

        view = LibraryView.Kinds
        compose.onNodeWithText("Comics").assertIsDisplayed()
        // The chip chosen, past the screen's edge at first, is brought into sight.
        compose.onNodeWithText("Kinds").assertIsSelected().assertIsDisplayed()
        compose.onNodeWithText("3 comics").assertIsDisplayed()
        compose.onNodeWithText("not started 3").assertIsDisplayed()

        view = LibraryView.Series
        compose.onNodeWithText("No series yet").assertIsDisplayed()
    }
}
