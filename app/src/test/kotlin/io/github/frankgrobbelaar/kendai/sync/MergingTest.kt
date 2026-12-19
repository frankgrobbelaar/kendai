package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How what devices say of a book, the groups or themselves is taken together. */
class MergingTest {
    private fun book(
        places: List<SyncedPlace> = emptyList(),
        bookmarks: List<SyncedBookmark> = emptyList(),
        status: SyncedStatus? = null,
        cleared: SyncedFlag? = null,
    ) = BookFile(SYNC_VERSION, BOOK, places, bookmarks, status = status, cleared = cleared)

    @Test
    fun `the newest of each thing wins, whatever order the files come in`() {
        val phone = book(bookmarks = listOf(mark("a", 5, "phone"), mark("b", 1, "phone")))
        val tablet = book(bookmarks = listOf(mark("a", 2, "tablet"), mark("c", 3, "tablet")))

        val merged = mergedBook(BOOK, listOf(phone, tablet))

        assertEquals(
            listOf(mark("a", 5, "phone"), mark("b", 1, "phone"), mark("c", 3, "tablet")),
            merged.bookmarks,
        )
        assertEquals(merged, mergedBook(BOOK, listOf(tablet, phone)))
    }

    @Test
    fun `two changes at once go to the device whose id comes later, then to what they hold`() {
        val phone = book(status = SyncedStatus(4, "phone", status = ReadingStatus.Finished))
        val tablet = book(status = SyncedStatus(4, "tablet", status = ReadingStatus.New))
        val again = book(status = SyncedStatus(4, "tablet", status = ReadingStatus.Reading))

        assertEquals(tablet.status, mergedBook(BOOK, listOf(phone, tablet)).status)
        assertEquals(
            mergedBook(BOOK, listOf(tablet, again)),
            mergedBook(BOOK, listOf(again, tablet)),
        )
    }

    @Test
    fun `a taking away is a change like any other, the newest winning`() {
        val made = book(bookmarks = listOf(mark("a", 1, "phone")))
        val gone = book(bookmarks = listOf(SyncedBookmark("a", 2, "tablet", removed = true)))
        val again = book(bookmarks = listOf(mark("a", 3, "phone")))

        assertEquals(gone.bookmarks, mergedBook(BOOK, listOf(made, gone)).bookmarks)
        assertEquals(again.bookmarks, mergedBook(BOOK, listOf(made, gone, again)).bookmarks)
    }

    @Test
    fun `clearing a book's reading data takes away what changed before it, not after`() {
        val phone = book(cleared = SyncedFlag(5, "phone"))
        val tablet =
            book(
                places = listOf(SyncedPlace("tablet", 4, "{}", 0.5)),
                bookmarks = listOf(mark("old", 4, "tablet"), mark("new", 6, "tablet")),
                status = SyncedStatus(4, "tablet", status = ReadingStatus.Finished),
            )

        val merged = mergedBook(BOOK, listOf(phone, tablet))

        assertEquals(emptyList<SyncedPlace>(), merged.places)
        assertEquals(listOf(mark("new", 6, "tablet")), merged.bookmarks)
        assertNull(merged.status)
        assertEquals(SyncedFlag(5, "phone"), merged.cleared)
    }

    @Test
    fun `a group deleted takes the books put in it before, not after`() {
        val phone =
            GroupsFile(
                SYNC_VERSION,
                groups = listOf(SyncedGroup("sea", 5, "phone", removed = true)),
            )
        val tablet =
            GroupsFile(
                SYNC_VERSION,
                groups = listOf(SyncedGroup("sea", 1, "tablet", name = "Sea")),
                members =
                    listOf(
                        SyncedMember("sea", "moby", 2, "tablet"),
                        SyncedMember("sea", "typee", 6, "tablet"),
                    ),
            )

        val merged = mergedGroups(listOf(phone, tablet))

        assertEquals(phone.groups, merged.groups)
        assertEquals(listOf(SyncedMember("sea", "typee", 6, "tablet")), merged.members)
    }

    @Test
    fun `groups in a loop lose it, the one moved last going to the top`() {
        val groups =
            listOf(
                SyncedGroup("a", 3, "phone", name = "A", parent = "c"),
                SyncedGroup("b", 7, "tablet", name = "B", parent = "a"),
                SyncedGroup("c", 5, "phone", name = "C", parent = "b"),
                SyncedGroup("d", 9, "phone", name = "D", parent = "d"),
                SyncedGroup("e", 1, "phone", name = "E", parent = "gone"),
            )

        val fixed = withoutLoops(groups)

        assertEquals(listOf("c", null, "b", null, "gone"), fixed.map { it.parent })
        // A moment after it was moved, so that wins over the move wherever the two meet.
        assertEquals(listOf(3L, 8, 5, 10, 1), fixed.map { it.at })
        assertEquals(fixed, withoutLoops(fixed))
    }

    @Test
    fun `a loop dated as late as can be loses it too, without wrapping round to the first moment`() {
        val groups =
            listOf(
                SyncedGroup("a", Long.MAX_VALUE, "phone", name = "A", parent = "b"),
                SyncedGroup("b", Long.MAX_VALUE, "tablet", name = "B", parent = "a"),
            )

        val fixed = withoutLoops(groups)

        assertEquals(listOf("b", null), fixed.map { it.parent })
        assertEquals(listOf(Long.MAX_VALUE, Long.MAX_VALUE), fixed.map { it.at })
    }

    @Test
    fun `what each device said of itself last wins, and none is ever dropped`() {
        val phone = SyncedDevice("phone", 1, "Galaxy S24", "phone")
        val renamed = SyncedDevice("phone", 3, "Frank's S24", "phone")
        val tablet = SyncedDevice("tablet", 2, "Galaxy Tab", "tablet")
        val one = DevicesFile(SYNC_VERSION, listOf(renamed))
        val other = DevicesFile(SYNC_VERSION, listOf(phone, tablet))

        val merged = mergedDevices(listOf(one, other))

        assertEquals(listOf(renamed, tablet), merged.devices)
        assertEquals(merged, mergedDevices(listOf(other, one)))
    }

    @Test
    fun `the same place bookmarked on two devices is one bookmark, the one made first`() {
        val page = """{"page":5}"""
        val phone = book(bookmarks = listOf(mark("b", 4, "phone").copy(locator = page, madeAt = 2)))
        val tablet =
            book(
                bookmarks =
                    listOf(
                        mark("a", 3, "tablet").copy(locator = page, madeAt = 3),
                        mark("c", 5, "tablet").copy(locator = page, madeAt = 5),
                        mark("d", 6, "tablet"),
                    )
            )

        val merged = mergedBook(BOOK, listOf(phone, tablet))

        assertEquals(
            listOf(
                SyncedBookmark("a", 4, "tablet", removed = true),
                mark("b", 4, "phone").copy(locator = page, madeAt = 2),
                SyncedBookmark("c", 6, "tablet", removed = true),
                mark("d", 6, "tablet"),
            ),
            merged.bookmarks,
        )
        // Taken together again, as the next sync does, it's as it was.
        assertEquals(merged, mergedBook(BOOK, listOf(merged, tablet, phone)))
    }

    @Test
    fun `twin bookmarks keep the name the one changed last was given, if either was`() {
        val page = """{"page":10}"""
        val unnamed = mark("a", 3, "phone").copy(locator = page, madeAt = 3)
        val named = mark("b", 4, "tablet").copy(locator = page, madeAt = 4, name = "Boss route")
        val phone = book(bookmarks = listOf(unnamed))
        val tablet = book(bookmarks = listOf(named))

        val merged = mergedBook(BOOK, listOf(phone, tablet))

        assertEquals(
            listOf(
                unnamed.copy(at = 5, name = "Boss route"),
                SyncedBookmark("b", 5, "tablet", removed = true),
            ),
            merged.bookmarks,
        )
        assertEquals(merged, mergedBook(BOOK, listOf(merged, tablet, phone)))
        // Renamed on the phone after the tablet named its own: the newer name stays.
        val renamed = book(bookmarks = listOf(unnamed.copy(at = 6, name = "Pier")))
        assertEquals(
            listOf("Pier"),
            mergedBook(BOOK, listOf(renamed, tablet))
                .bookmarks
                .filterNot { it.removed }
                .map {
                    it.name
                },
        )
    }

    /** A bookmark of its own place. */
    private fun mark(id: String, at: Long, device: String) =
        SyncedBookmark(id, at, device, locator = """{"mark":"$id"}""", excerpt = id)

    private companion object {
        const val BOOK = "0000000000000000000000000000000a"
    }
}
