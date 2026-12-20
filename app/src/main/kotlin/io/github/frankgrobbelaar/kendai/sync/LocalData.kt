package io.github.frankgrobbelaar.kendai.sync

import androidx.room.withTransaction
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.FavouriteEntity
import io.github.frankgrobbelaar.kendai.library.GroupBookEntity
import io.github.frankgrobbelaar.kendai.library.GroupEntity
import io.github.frankgrobbelaar.kendai.library.HiddenBookEntity
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.RemovalEntity
import io.github.frankgrobbelaar.kendai.library.Removed
import io.github.frankgrobbelaar.kendai.library.StatusEntity
import io.github.frankgrobbelaar.kendai.library.memberKey
import io.github.frankgrobbelaar.kendai.library.stampAfter
import io.github.frankgrobbelaar.kendai.places.BookmarkEntity
import io.github.frankgrobbelaar.kendai.places.DevicePlaceEntity
import io.github.frankgrobbelaar.kendai.places.HighlightEntity
import io.github.frankgrobbelaar.kendai.places.PlaceEntity

/**
 * What this device holds that sync keeps, said as sync files say it, and what sync brings kept
 * here, [takenAt] that moment by its clock. Rows leave the device empty for a change made here;
 * sync files say it was made on [me], this device's sync id. What the devices that sync through
 * [folder] last said of themselves is kept with sync's [settings], this one, as it is [here], among
 * them.
 */
internal class LocalData(
    private val database: LibraryDatabase,
    private val me: String,
    private val settings: SyncSettings,
    private val folder: String,
    private val here: UserDevice,
    private val takenAt: Long,
) {
    private val books = database.syncedBooks()
    private val groups = database.syncedGroups()

    /** Every book with anything sync keeps, by its fingerprint. */
    suspend fun books(): List<String> = books.books()

    /**
     * What this device holds of those of the books with these [fingerprints] that it holds anything
     * of, by fingerprint, as [mergedBook] makes it of that alone.
     */
    suspend fun booksOf(fingerprints: List<String>): Map<String, BookFile> {
        val removals = books.removals(fingerprints).groupBy { it.kind }
        fun removed(kind: Removed) = removals[kind].orEmpty()
        val places =
            (books.places(fingerprints).map { it.fingerprint to it.synced() } +
                    books.devicePlaces(fingerprints).map { it.fingerprint to it.synced() })
                .byBook()
        val bookmarks =
            (books.bookmarks(fingerprints).map { it.fingerprint to it.synced() } +
                    removed(Removed.Bookmark).map { it.fingerprint to it.bookmark() })
                .byBook()
        val highlights =
            books.highlights(fingerprints).map { it.fingerprint to it.synced() }.byBook()
        val statuses =
            (books.statuses(fingerprints).map { it.fingerprint to it.synced() } +
                    removed(Removed.Status).map { it.fingerprint to it.status() })
                .byBook()
        val favourites =
            (books.favourites(fingerprints).map { it.fingerprint to it.synced() } +
                    removed(Removed.Favourite).map { it.fingerprint to it.flag(removed = true) })
                .byBook()
        val hidden =
            (books.hidden(fingerprints).map { it.fingerprint to it.synced() } +
                    removed(Removed.Hidden).map { it.fingerprint to it.flag(removed = true) })
                .byBook()
        val edits =
            (books.edits(fingerprints).mapNotNull { edit ->
                    edit.synced()?.let { edit.fingerprint to it }
                } + removed(Removed.Edits).map { it.fingerprint to it.edits() })
                .byBook()
        val cleared =
            removed(Removed.ReadingData).map { it.fingerprint to it.flag(removed = false) }.byBook()
        return fingerprints
            .associateWith { book ->
                val file =
                    BookFile(
                        version = SYNC_VERSION,
                        book = book,
                        places = places[book].orEmpty(),
                        bookmarks = bookmarks[book].orEmpty(),
                        highlights = highlights[book].orEmpty(),
                        status = statuses[book].orEmpty().newest(),
                        favourite = favourites[book].orEmpty().newest(),
                        hidden = hidden[book].orEmpty().newest(),
                        edits = edits[book].orEmpty().newest(),
                        cleared = cleared[book].orEmpty().newest(),
                    )
                mergedBook(book, listOf(file))
            }
            .filterValues { it.holdsAnything }
    }

    /** What this device holds of the groups, as [mergedGroups] makes it of that alone. */
    suspend fun groups(): GroupsFile {
        val removals = groups.removals().groupBy { it.kind }
        val file =
            GroupsFile(
                version = SYNC_VERSION,
                groups =
                    groups.groups().map { it.synced() } +
                        removals[Removed.Group].orEmpty().map {
                            SyncedGroup(it.key, it.at, it.device.said(), removed = true)
                        },
                members =
                    groups.members().map { it.synced() } +
                        removals[Removed.Member].orEmpty().map {
                            val group = it.key.removeSuffix("/${it.fingerprint}")
                            SyncedMember(group, it.fingerprint, it.at, it.device.said(), true)
                        },
            )
        return mergedGroups(listOf(file))
    }

    /**
     * The devices that sync through the folder, as the last sync left them, with this one said
     * again as it is [now] once a day has gone by on its clock, so the others see it still syncs,
     * or as soon as it's called something else or is another kind of device, or another device
     * forgot it. A clock put back leaves what it said last as it is till the clock catches up,
     * rather than said again each sync.
     */
    suspend fun devices(now: Long): DevicesFile {
        val kept = settings.devices() ?: DevicesFile(SYNC_VERSION)
        val said = kept.devices.find { it.device == me }
        val kind = here.kind?.word.orEmpty()
        val same = said?.name == here.name && said.kind == kind
        if (said != null && same && now < said.at + DAY) return kept
        val again = SyncedDevice(me, stampAfter(now, said?.at), here.name, kind)
        return mergedDevices(listOf(kept, DevicesFile(SYNC_VERSION, listOf(again))))
    }

    /** Keeps [file], what a sync made of the devices' file. */
    suspend fun keep(file: DevicesFile) = settings.keep(folder, file)

    /**
     * Keeps what [file] says of its book here, all at once, but what's newer here: a change made
     * while sync ran stays, for the next sync to take.
     */
    suspend fun keep(file: BookFile) = database.withTransaction {
        val here = booksOf(listOf(file.book))[file.book] ?: BookFile(SYNC_VERSION, file.book)
        val kept = mergedBook(file.book, listOf(here, file))
        if (kept != here) put(kept)
    }

    /** Keeps what [file] says of the groups here, all at once, but what's newer here. */
    suspend fun keep(file: GroupsFile) = database.withTransaction {
        val here = groups()
        val kept = mergedGroups(listOf(here, file))
        if (kept != here) put(kept)
    }

    /**
     * Puts what [file] says of its book in place of what the rows held of it, but for where this
     * device left it, which only this device changes: it stays, unless the book's reading data was
     * cleared since. A place or mark sync brings is seen as it's [takenAt], or as it was made, if
     * that's sooner; one the rows held already stays as it was seen.
     */
    private suspend fun put(file: BookFile) {
        val book = file.book
        val cover = books.edits(listOf(book)).singleOrNull()?.cover
        val seen = books.devicePlaces(listOf(book)).associate { (it.device to it.savedAt) to it }
        val marked = books.statuses(listOf(book)).singleOrNull()
        forget(book)
        val (own, others) = file.places.partition { it.device == me }
        if (own.isEmpty()) books.forgetPlace(book)
        books.putDevicePlaces(
            others.map {
                val seenAt = seen[it.device to it.at]?.seenAt ?: minOf(it.at, takenAt)
                DevicePlaceEntity(book, it.device, it.locator, it.progression, it.at, seenAt)
            }
        )
        books.putBookmarks(file.bookmarks.filterNot { it.removed }.map { it.row(book) })
        books.putHighlights(file.highlights.map { it.row(book) })
        file.status
            ?.takeUnless { it.removed }
            ?.let { status ->
                val now = status.status ?: return@let
                val seenAt =
                    marked?.takeIf { it.setAt == status.at }?.seenAt ?: minOf(status.at, takenAt)
                books.put(
                    StatusEntity(
                        book,
                        now,
                        status.at,
                        status.retiredFor,
                        status.device.kept(),
                        seenAt,
                    )
                )
            }
        file.favourite
            ?.takeUnless { it.removed }
            ?.let {
                books.put(FavouriteEntity(book, it.at, it.device.kept()))
            }
        file.hidden
            ?.takeUnless { it.removed }
            ?.let {
                books.put(HiddenBookEntity(book, it.at, it.device.kept()))
            }
        val edits = file.edits?.takeUnless { it.removed }
        // A cover chosen here stays here: sync doesn't take covers yet.
        if (edits != null || cover != null) books.put(editOf(book, edits, cover))
        books.putRemovals(removalsIn(file))
    }

    /** Forgets everything sync keeps of the book with fingerprint [book], but its place here. */
    private suspend fun forget(book: String) {
        books.forgetDevicePlaces(book)
        books.forgetBookmarks(book)
        books.forgetHighlights(book)
        books.forgetStatus(book)
        books.forgetFavourite(book)
        books.forgetHidden(book)
        books.forgetEdit(book)
        books.forgetRemovals(book)
    }

    /** What [file] says was taken away from its book, or when its reading data was cleared. */
    private fun removalsIn(file: BookFile): List<RemovalEntity> {
        val book = file.book
        fun removal(kind: Removed, key: String, item: Stamped) =
            RemovalEntity(kind, key, book, item.at, item.device.kept())
        return file.bookmarks.filter { it.removed }.map { removal(Removed.Bookmark, it.id, it) } +
            listOfNotNull(
                file.status?.takeIf { it.removed }?.let { removal(Removed.Status, book, it) },
                file.favourite?.takeIf { it.removed }?.let { removal(Removed.Favourite, book, it) },
                file.hidden?.takeIf { it.removed }?.let { removal(Removed.Hidden, book, it) },
                file.edits?.takeIf { it.removed }?.let { removal(Removed.Edits, book, it) },
                file.cleared?.let { removal(Removed.ReadingData, book, it) },
            )
    }

    /** Puts what [file] says of the groups in place of what the rows held of them. */
    private suspend fun put(file: GroupsFile) {
        groups.forgetGroups()
        groups.forgetMembers()
        groups.forgetRemovals()
        val (deleted, live) = file.groups.partition { it.removed }
        groups.putGroups(
            live.map { GroupEntity(it.id, it.name, it.parent, it.pinned, it.at, it.device.kept()) }
        )
        val (left, members) = file.members.partition { it.removed }
        groups.putMembers(
            members.map { GroupBookEntity(it.group, it.book, it.at, it.device.kept()) }
        )
        groups.putRemovals(
            deleted.map { RemovalEntity(Removed.Group, it.id, "", it.at, it.device.kept()) } +
                left.map {
                    val key = memberKey(it.group, it.book)
                    RemovalEntity(Removed.Member, key, it.book, it.at, it.device.kept())
                }
        )
    }

    /** A row's device as sync files say it: this one's id, where rows leave it empty. */
    private fun String.said() = ifEmpty { me }

    /** A sync file's device as rows keep it: empty for this one. */
    private fun String.kept() = if (this == me) "" else this

    private fun PlaceEntity.synced() = SyncedPlace(me, savedAt, locator, progression)

    private fun DevicePlaceEntity.synced() = SyncedPlace(device, savedAt, locator, progression)

    private fun BookmarkEntity.synced() =
        SyncedBookmark(
            id = id,
            at = changedAt,
            device = device.said(),
            locator = locator,
            progression = progression,
            excerpt = excerpt,
            name = name,
            madeAt = madeAt,
        )

    private fun SyncedBookmark.row(book: String) =
        BookmarkEntity(id, book, locator, progression, excerpt, name, madeAt, at, device.kept())

    private fun HighlightEntity.synced() =
        SyncedHighlight(
            id = id,
            at = changedAt,
            device = device.said(),
            removed = removed,
            locator = locator,
            chapter = chapter,
            startsAt = startsAt,
            endsAt = endsAt,
            progression = progression,
            colour = colour,
            note = note,
            madeAt = madeAt,
        )

    private fun SyncedHighlight.row(book: String) =
        HighlightEntity(
            id = id,
            fingerprint = book,
            locator = locator,
            chapter = chapter,
            startsAt = startsAt,
            endsAt = endsAt,
            progression = progression,
            colour = colour,
            note = note,
            madeAt = madeAt,
            changedAt = at,
            removed = removed,
            device = device.kept(),
        )

    private fun StatusEntity.synced() =
        SyncedStatus(setAt, device.said(), status = status, retiredFor = retiredFor)

    private fun FavouriteEntity.synced() = SyncedFlag(changedAt, device.said())

    private fun HiddenBookEntity.synced() = SyncedFlag(changedAt, device.said())

    /** The details edited, or null if only the cover is, which stays on this device. */
    private fun EditEntity.synced(): SyncedEdits? = shared?.let {
        SyncedEdits(
            at = changedAt,
            device = device.said(),
            title = it.title,
            author = it.author,
            series = it.series,
            seriesNumber = it.seriesNumber,
            language = it.language,
            kind = it.kind,
            description = it.description,
        )
    }

    private fun editOf(book: String, edits: SyncedEdits?, cover: String?) =
        EditEntity(
            fingerprint = book,
            title = edits?.title,
            author = edits?.author,
            series = edits?.series,
            seriesNumber = edits?.seriesNumber,
            language = edits?.language,
            kind = edits?.kind,
            description = edits?.description,
            cover = cover,
            changedAt = edits?.at ?: 0,
            device = edits?.device?.kept().orEmpty(),
        )

    private fun GroupEntity.synced() =
        SyncedGroup(id, changedAt, device.said(), false, name, parent, pinned)

    private fun GroupBookEntity.synced() =
        SyncedMember(groupId, fingerprint, changedAt, device.said())

    private fun RemovalEntity.bookmark() = SyncedBookmark(key, at, device.said(), removed = true)

    private fun RemovalEntity.status() = SyncedStatus(at, device.said(), removed = true)

    private fun RemovalEntity.flag(removed: Boolean) = SyncedFlag(at, device.said(), removed)

    private fun RemovalEntity.edits() = SyncedEdits(at, device.said(), removed = true)

    private companion object {
        /** How often this device says again what it is, in ms. */
        const val DAY = 24L * 60 * 60 * 1000
    }
}

/** What's said of each book, by its fingerprint. */
private fun <T> List<Pair<String, T>>.byBook(): Map<String, List<T>> =
    groupBy({ it.first }, { it.second })
