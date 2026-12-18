package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Each list of books' Sort and view, as on the design's Sort and view board. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class SortScreenTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private val sorting =
        SortActions(
            onSort = { list, sort -> calls += "sort $list by $sort" },
            onLayout = { list, layout -> calls += "lay $list out as $layout" },
            onShowFinished = { list, show -> calls += "show $list's finished books $show" },
        )

    private fun show(state: LibraryUiState) {
        showing(state)
    }

    /** Shows [state], which the test then changes, as the view model would. */
    private fun showing(state: LibraryUiState): MutableState<LibraryUiState> {
        val shown = mutableStateOf(state)
        compose.setContent {
            KendaiTheme {
                LibraryScreen(
                    state = shown.value,
                    onView = {},
                    onOpenFolder = {},
                    onPlace = {},
                    onRefresh = {},
                    onAllowAccess = {},
                    onChooseFolders = {},
                    onOpenBook = {},
                    onToggle = {},
                    onSelectAll = {},
                    onClearSelection = {},
                    onConvert = {},
                    organise = OrganiseActions(sorting = sorting),
                )
            }
        }
        return shown
    }

    private fun book(title: String) =
        BookItem(
            fingerprint = title,
            path = "/storage/emulated/0/Books/$title.epub",
            title = title,
            author = "Natsume Sōseki",
            format = BookFormat.Epub,
            meta = "Natsume Sōseki · EPUB · Device",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    private val books = listOf("Botchan", "Kokoro", "Sanshirō", "Mon").map(::book)

    private val shelf = GroupItem("shelf", "Shelf", count = BookCount(4))
    private val inside = GroupItem("inside", "Inside", parent = "shelf", count = BookCount(1))

    /** A group's page with [books], each group's books laid out as [layout]. */
    private fun groupPage(layout: Layout, books: List<BookItem> = this.books) =
        LibraryUiState(
            view = LibraryView.Groups,
            recent = emptyList(),
            groups = listOf(GroupLine(shelf, 0), GroupLine(inside, 1)),
            groupShelf =
                GroupShelf(
                    group = shelf,
                    crumbs = listOf(shelf),
                    groups = listOf(inside),
                    books = books,
                ),
            lists = choosing(BookList.Groups, SortAndView(layout = layout)),
        )

    /** Every list as it starts out, but [list], as [choice] sets it. */
    private fun choosing(list: BookList, choice: SortAndView) =
        BookList.entries.associateWith { if (it == list) choice else it.default }

    /**
     * Where the book's title is: under its cover, if it has one, as a cover kendai draws names it.
     */
    private fun boundsOf(title: String) =
        compose
            .onAllNodesWithText(title, useUnmergedTree = true)
            .onLast()
            .getUnclippedBoundsInRoot()

    /** That [title]'s book is the first the list of books shows, at its top. */
    private fun assertFirst(title: String) {
        val list = compose.onNode(hasScrollToIndexAction()).getUnclippedBoundsInRoot()
        val below = boundsOf(title).top - list.top
        assertTrue("$title is $below below the list's top", below >= 0.dp && below < 70.dp)
    }

    @Test
    fun `sorted again, a list shows from its top, though new books and covers keep its place`() {
        val folder = "/storage/emulated/0/Books"
        fun inFolder(books: List<BookItem>, sortedBy: SortBy, choice: SortAndView) =
            LibraryUiState(
                view = LibraryView.Folders,
                recent = emptyList(),
                shelf =
                    Shelf(
                        folder = folder,
                        crumbs = listOf(Crumb("Books", folder)),
                        books = books,
                        count = BookCount(books.size),
                        sortedBy = sortedBy,
                    ),
                lists = choosing(BookList.Folders, choice),
            )
        val byTitle = (1..40).map { book("Book %02d".format(it)) }
        val shown = showing(inFolder(byTitle, SortBy.Title, SortAndView()))
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        assertFirst("Book 21")

        // A book found ahead of it, in the same order, leaves the list where it was.
        val more = listOf(book("Book 00")) + byTitle
        shown.value = inFolder(more, SortBy.Title, SortAndView())
        assertFirst("Book 21")

        // Sorted by author, the list stays until its books come in their new order, a moment
        // later, then shows them from the top, not around the book that was first.
        shown.value = inFolder(more, SortBy.Title, SortAndView(SortBy.Author))
        assertFirst("Book 21")
        val byAuthor = more.reversed()
        shown.value = inFolder(byAuthor, SortBy.Author, SortAndView(SortBy.Author))
        assertFirst("Book 40")

        // Laid out as covers, it keeps its place, where from the top that book would be six lines
        // down, out of sight.
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(15)
        assertFirst("Book 25")
        shown.value = inFolder(byAuthor, SortBy.Author, SortAndView(SortBy.Author, Layout.Covers))
        compose.onAllNodesWithText("Book 25", useUnmergedTree = true).onLast().assertIsDisplayed()
    }

    @Test
    fun `a list at its top shows a folder or book a look finds that sorts first`() {
        val folder = "/storage/emulated/0/Books"
        fun inFolder(folders: List<FolderItem>, books: List<BookItem>) =
            LibraryUiState(
                view = LibraryView.Folders,
                recent = emptyList(),
                shelf =
                    Shelf(
                        folder = folder,
                        crumbs = listOf(Crumb("Books", folder)),
                        folders = folders,
                        books = books,
                        count = BookCount(books.size),
                        sortedBy = SortBy.Title,
                    ),
            )
        val byTitle = (1..40).map { book("Book %02d".format(it)) }
        val shown = showing(inFolder(emptyList(), byTitle))
        assertFirst("Book 01")

        // The grid keeps the book first in sight where it was, but a list at its top moves up.
        val more = listOf(book("Book 00")) + byTitle
        shown.value = inFolder(emptyList(), more)
        assertFirst("Book 00")
        shown.value = inFolder(listOf(FolderItem("$folder/Comics", "Comics", BookCount(3))), more)
        assertFirst("Comics")
    }

    @Test
    fun `covers lay a list's books out three to a line on a phone`() {
        show(groupPage(Layout.Covers))

        val (one, two, three, four) = books.map { boundsOf(it.title) }
        // Side by side, on one line, give or take a pixel's rounding.
        listOf(two, three).forEach { assertTrue(it.top < one.bottom && it.bottom > one.top) }
        assertTrue(one.right < two.left && two.right < three.left)
        assertTrue(four.top > one.bottom)
        assertEquals(one.left, four.left)
    }

    @Test
    fun `a list lays its books out a row each, one under another`() {
        show(groupPage(Layout.List))

        val (one, two) = books.take(2).map { boundsOf(it.title) }
        assertEquals(one.left, two.left)
        assertTrue(two.top - one.top >= 70.dp)
    }

    @Test
    fun `the open group's menu sorts its books, and sets them at once`() {
        show(groupPage(Layout.List))

        compose.onNodeWithContentDescription("Pin, rename, move or delete").performClick()
        compose.onNodeWithText("Sort and view").performClick()
        // The board's five orders, the one chosen marked; but not a series' own.
        compose.onNodeWithText("SORT BY").assertIsDisplayed()
        compose.onNodeWithText("Title").assertIsSelected()
        compose.onNodeWithText("Series order").assertDoesNotExist()
        compose.onNodeWithText("Last read").performClick()
        compose.onNodeWithText("Covers").performClick()
        compose.onNodeWithText("Show finished books").assertTouchHeightIsEqualTo(48.dp)
        compose.onNodeWithText("Show finished books").performClick()

        assertEquals(
            listOf(
                "sort Groups by LastRead",
                "lay Groups out as Covers",
                "show Groups's finished books false",
            ),
            calls,
        )
    }

    @Test
    fun `another group's menu has nothing to sort`() {
        show(groupPage(Layout.List))

        compose.onNodeWithText("Inside").performTouchInput { longClick() }

        compose.onNodeWithText("Pin to home").assertIsDisplayed()
        compose.onNodeWithText("Sort and view").assertDoesNotExist()
    }

    @Test
    fun `a series' page starts out in the series' own order, which only it offers`() {
        val holmes = CategoryItem("holmes", CategoryName.Named("Sherlock Holmes"), BookCount(4))
        show(
            LibraryUiState(
                view = LibraryView.Series,
                recent = emptyList(),
                categories = CategoryShelf(open = holmes, books = books),
            )
        )

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Series order").assertIsSelected()
        compose.onNodeWithText("Show finished books").assertIsDisplayed()
        compose.onNodeWithText("Progress").performClick()

        assertEquals(listOf("sort Series by Progress"), calls)
    }

    @Test
    fun `continue reading's page sorts by when each was read, and has no finished books`() {
        show(
            LibraryUiState(
                recent = books,
                reading = books,
                seeing = HomeList.ContinueReading,
            )
        )

        compose.onNodeWithContentDescription("More options").performClick()

        compose.onNodeWithText("Last read").assertIsSelected()
        compose.onNodeWithText("Show finished books").assertDoesNotExist()
        compose.onNodeWithText("List").performClick()
        assertEquals(listOf("lay ContinueReading out as List"), calls)
    }

    @Test
    fun `a list whose books are all finished and hidden says so, and shows them again`() {
        val folder = "/storage/emulated/0/Books/Read"
        show(
            LibraryUiState(
                view = LibraryView.Folders,
                recent = emptyList(),
                shelf =
                    Shelf(
                        folder = folder,
                        crumbs = listOf(Crumb("Read", folder)),
                        count = BookCount(2),
                    ),
                lists = choosing(BookList.Folders, SortAndView(finished = false)),
            )
        )

        compose.onNodeWithText("Every book here is finished").assertIsDisplayed()
        compose.onNodeWithText("Show finished books").performClick()

        assertEquals(listOf("show Folders's finished books true"), calls)
    }

    @Test
    fun `recently added's page, empty with nothing finished to hide, says the library is empty`() {
        show(recentlyAdded(finishedHidden = false))

        compose.onNodeWithText("No books in your folders yet").assertIsDisplayed()
        compose.onNodeWithText("Every book here is finished").assertDoesNotExist()
    }

    @Test
    fun `recently added's page, its books all finished and hidden, says so`() {
        show(recentlyAdded(finishedHidden = true))

        compose.onNodeWithText("Every book here is finished").assertIsDisplayed()
        compose.onNodeWithText("No books in your folders yet").assertDoesNotExist()
    }

    /** Recently added's page with nothing in it, hiding finished books. */
    private fun recentlyAdded(finishedHidden: Boolean) =
        LibraryUiState(
            recent = emptyList(),
            reading = emptyList(),
            seeing = HomeList.RecentlyAdded,
            finishedHidden = finishedHidden,
            lists =
                choosing(
                    BookList.RecentlyAdded,
                    SortAndView(SortBy.Added, Layout.Covers, finished = false),
                ),
        )

    @Test
    fun `the search says how its books are sorted, which opens their sort and view`() {
        show(
            LibraryUiState(
                recent = emptyList(),
                search =
                    SearchShelf(
                        typed = "so",
                        words = "so",
                        looked = true,
                        books = books,
                        count = BookCount(books.size),
                    ),
                lists = choosing(BookList.Search, SortAndView(SortBy.Author)),
            )
        )

        compose.onNodeWithText("Sorted by author").assertTouchHeightIsEqualTo(48.dp)
        compose.onNodeWithText("Sorted by author").performClick()

        compose.onNodeWithText("Author").assertIsSelected()
        // The search's status filter hides the finished books.
        compose.onNodeWithText("Show finished books").assertDoesNotExist()
        compose.onNodeWithText("Title").performClick()
        assertEquals(listOf("sort Search by Title"), calls)
    }

    @Test
    fun `show finished books says whether it's on`() {
        show(
            groupPage(Layout.Covers)
                .copy(lists = choosing(BookList.Groups, SortAndView(finished = false)))
        )

        compose.onNodeWithContentDescription("Pin, rename, move or delete").performClick()
        compose.onNodeWithText("Sort and view").performClick()

        compose.onNodeWithText("Show finished books").assertIsOff()
    }
}
