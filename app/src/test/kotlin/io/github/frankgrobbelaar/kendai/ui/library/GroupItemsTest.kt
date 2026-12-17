package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.GroupBookEntity
import io.github.frankgrobbelaar.kendai.library.GroupEntity
import io.github.frankgrobbelaar.kendai.library.ReadingStatus.Finished
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroupItemsTest {
    private fun book(title: String, kind: BookKind = BookKind.Guide) =
        BookItem(
            fingerprint = title,
            path = "/storage/emulated/0/Books/$title.txt",
            title = title,
            author = "",
            format = BookFormat.Txt,
            meta = "",
            cover = null,
            kind = kind,
            excerpt = "",
            addedAt = 0,
        )

    private val books =
        listOf(
                book("Starfall walkthrough"),
                book("Starfall maps"),
                book("Crown walkthrough"),
                book("Retro manual", BookKind.Document),
                book("Kokoro", BookKind.Book),
            )
            .associateBy { it.fingerprint }

    private val groups =
        listOf(
            GroupEntity("games", "Games", parent = null, pinned = true),
            GroupEntity("starfall", "Starfall Tactics", parent = "games", pinned = true),
            GroupEntity("crown", "Hollow Crown", parent = "games"),
            GroupEntity("classics", "Japanese classics", parent = null),
            GroupEntity("to-read", "To read", parent = null),
        )

    private val members =
        listOf(
            GroupBookEntity("games", "Retro manual"),
            GroupBookEntity("starfall", "Starfall walkthrough"),
            GroupBookEntity("starfall", "Starfall maps"),
            GroupBookEntity("crown", "Crown walkthrough"),
            // In two of Games' groups, but one book in Games.
            GroupBookEntity("crown", "Starfall maps"),
            GroupBookEntity("classics", "Kokoro"),
            // No longer in the library.
            GroupBookEntity("classics", "Botchan"),
            GroupBookEntity("to-read", "Kokoro"),
        )

    private val tree = groupTreeOf(groups, members, books)

    private fun item(id: String) = tree.lines.single { it.group.id == id }.group

    @Test
    fun `groups are listed each after the group it's in, those in one group by name`() {
        assertEquals(
            listOf(
                "Games" to 0,
                "Hollow Crown" to 1,
                "Starfall Tactics" to 1,
                "Japanese classics" to 0,
                "To read" to 0,
            ),
            tree.lines.map { it.group.name to it.depth },
        )
    }

    @Test
    fun `a group counts the books in it and in its groups once each, only those in the library`() {
        val games = item("games")
        assertEquals(2, games.groups)
        assertEquals(BookCount(4), games.count)
        assertEquals(BookCount(2, BookKind.Guide), item("starfall").count)
        assertEquals(BookCount(1, BookKind.Book), item("classics").count)
        assertEquals(0, item("classics").groups)
    }

    @Test
    fun `a group's tile shows its first four books by title, from the groups in it too`() {
        assertEquals(
            listOf("Crown walkthrough", "Retro manual", "Starfall maps", "Starfall walkthrough"),
            item("games").covers.map { it.title },
        )
    }

    @Test
    fun `the top shows the groups pinned to Home, however deep, and the others at the top`() {
        val top = tree.shelfOf(open = null)

        assertNull(top.group)
        assertEquals(listOf("Games", "Starfall Tactics"), top.pinned.map { it.name })
        assertEquals(listOf("Japanese classics", "To read"), top.groups.map { it.name })
        assertEquals(top.pinned, tree.pinned)
    }

    @Test
    fun `a group shows the way down to it, the groups in it and its own books by title`() {
        val games = tree.shelfOf("games")
        assertEquals(listOf("Games"), games.crumbs.map { it.name })
        assertEquals(listOf("Hollow Crown", "Starfall Tactics"), games.groups.map { it.name })
        assertEquals(listOf("Retro manual"), games.books.map { it.title })

        val starfall = tree.shelfOf("starfall")
        assertEquals(listOf("Games", "Starfall Tactics"), starfall.crumbs.map { it.name })
        assertEquals(
            listOf("Starfall maps", "Starfall walkthrough"),
            starfall.books.map { it.title },
        )
    }

    @Test
    fun `a group counts its own books, though its sort and view hides those finished`() {
        val read = books + ("Retro manual" to book("Retro manual").copy(status = Finished))
        val games = groupTreeOf(groups, members, read).shelfOf("games")
        // As the groups view arranges them.
        val shown = games.copy(books = games.books.arranged(SortAndView(finished = false)))

        assertEquals(emptyList<BookItem>(), shown.books)
        assertEquals(1, shown.ownCount)
    }

    @Test
    fun `a group that's gone shows the top, and one whose group is gone is at the top`() {
        assertNull(tree.shelfOf("gone").group)

        val orphan =
            groupTreeOf(listOf(GroupEntity("lost", "Lost", parent = "gone")), emptyList(), books)
        assertEquals(listOf("Lost" to 0), orphan.lines.map { it.group.name to it.depth })
        assertNull(orphan.lines.single().group.parent)
    }

    @Test
    fun `a group holds the books chosen only if it holds every one of them`() {
        assertEquals(setOf("classics", "to-read"), tree.holdingAll(listOf("Kokoro")))
        assertEquals(
            setOf("starfall"),
            tree.holdingAll(listOf("Starfall maps", "Starfall walkthrough")),
        )
        assertEquals(emptySet<String>(), tree.holdingAll(listOf("Kokoro", "Starfall maps")))
        assertEquals(emptySet<String>(), tree.holdingAll(emptyList()))
    }
}
