package io.github.frankgrobbelaar.kendai.places

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.frankgrobbelaar.kendai.library.RemovalEntity
import io.github.frankgrobbelaar.kendai.library.Removed
import io.github.frankgrobbelaar.kendai.library.StampsDao
import io.github.frankgrobbelaar.kendai.library.stampAfter
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Locator

/** A place in a book the reader marked, with a name if they gave it one. */
@Entity(tableName = "bookmarks", indices = [Index("fingerprint")])
data class BookmarkEntity(
    /** Its own, so it stays the same on every device it's synced to. */
    @PrimaryKey val id: String,
    val fingerprint: String,
    /** Readium's locator, as JSON. */
    val locator: String,
    /** How far through the whole book, from 0 to 1, to list bookmarks in reading order. */
    val progression: Double,
    /** The first words on the page, to know it by. */
    val excerpt: String,
    val name: String,
    /** When it was made, in milliseconds since the epoch. */
    val madeAt: Long,
    /** When it last changed: made, named or given its first words. Sync keeps the latest change. */
    @ColumnInfo(defaultValue = "0") val changedAt: Long = madeAt,
    /** The device that made that change, by its sync id; empty for this one. */
    @ColumnInfo(defaultValue = "") val device: String = "",
)

/** The colours a highlight can be, as docs/design.md names them. */
enum class HighlightColour {
    Seal,
    Ochre,
    Sage,
    Slate,
}

/**
 * Words in a book the reader highlighted, with a note if they wrote one. One taken away stays,
 * marked [removed], so that sync can take it away on the reader's other devices too; but without
 * its words or note, which sync doesn't need, only which highlight it was and when it went.
 */
@Entity(tableName = "highlights", indices = [Index("fingerprint")])
data class HighlightEntity(
    /** Its own, so it stays the same on every device it's synced to. */
    @PrimaryKey val id: String,
    val fingerprint: String,
    /**
     * Readium's locator, as JSON: the chapter, and the words with the text either side; an empty
     * object, [FORGOTTEN], once it's taken away.
     */
    val locator: String,
    /**
     * The chapter the words are in, as the locator has it, without a fragment; or the page of a
     * PDF, whose pages share an address, as "pages#page=3".
     */
    val chapter: String,
    /**
     * Where the words start in their chapter's text, and where they end, after their last letter:
     * how many letters come before each, counting anything but spaces, or on a PDF's page, how many
     * of PDFium's characters. Null if that couldn't be told, as when a fixed-layout page's text
     * can't be read.
     */
    val startsAt: Int?,
    val endsAt: Int?,
    /**
     * How far through the whole book the words start, from 0 to 1, to list them in reading order.
     */
    val progression: Double,
    val colour: HighlightColour,
    val note: String,
    /** When it was made, in milliseconds since the epoch. */
    val madeAt: Long,
    /**
     * When it last changed: made, recoloured, noted or taken away. Sync keeps the latest change.
     */
    val changedAt: Long,
    val removed: Boolean,
    /** The device that made that change, by its sync id; empty for this one. */
    @ColumnInfo(defaultValue = "") val device: String = "",
)

@Dao
abstract class MarksDao : StampsDao() {
    @Query("SELECT * FROM bookmarks WHERE fingerprint = :fingerprint ORDER BY progression, madeAt")
    abstract fun bookmarks(fingerprint: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE fingerprint = :fingerprint")
    abstract suspend fun bookmarkList(fingerprint: String): List<BookmarkEntity>

    @Insert abstract suspend fun addBookmarks(bookmarks: List<BookmarkEntity>)

    @Query("SELECT * FROM bookmarks WHERE fingerprint = :fingerprint AND locator = :locator")
    abstract suspend fun bookmarksAt(fingerprint: String, locator: String): List<BookmarkEntity>

    /**
     * Adds [bookmark], unless its book has one at the same place already, after the book's reading
     * data was cleared ([stampAfter]).
     */
    @Transaction
    open suspend fun addBookmark(bookmark: BookmarkEntity) {
        if (bookmarksAt(bookmark.fingerprint, bookmark.locator).isEmpty()) {
            val at = stampAfter(bookmark.changedAt, clearedAt(bookmark.fingerprint))
            addBookmarks(listOf(bookmark.copy(changedAt = at)))
        }
    }

    // A change made here comes after the one it replaces, as sync keeps the latest (stampAfter).
    @Query(
        "UPDATE bookmarks SET excerpt = :excerpt, changedAt = MAX(:at, changedAt + 1), " +
            "device = '' " +
            "WHERE fingerprint = :fingerprint AND locator = :locator AND excerpt = ''"
    )
    abstract suspend fun describeBookmarks(
        fingerprint: String,
        locator: String,
        excerpt: String,
        at: Long,
    )

    @Query(
        "UPDATE bookmarks SET name = :name, changedAt = MAX(:at, changedAt + 1), device = '' " +
            "WHERE id = :id"
    )
    abstract suspend fun nameBookmark(id: String, name: String, at: Long)

    /** Takes the bookmarks with these [ids] away at [at], remembering they were, for sync. */
    @Transaction
    open suspend fun removeBookmarks(ids: List<String>, at: Long) {
        val gone = bookmarksWithIds(ids)
        deleteBookmarks(ids)
        putRemovals(
            gone.map {
                RemovalEntity(Removed.Bookmark, it.id, it.fingerprint, stampAfter(at, it.changedAt))
            }
        )
    }

    @Query("SELECT * FROM bookmarks WHERE id IN (:ids)")
    protected abstract suspend fun bookmarksWithIds(ids: List<String>): List<BookmarkEntity>

    @Query("DELETE FROM bookmarks WHERE id IN (:ids)")
    protected abstract suspend fun deleteBookmarks(ids: List<String>)

    @Upsert protected abstract suspend fun putRemovals(removals: List<RemovalEntity>)

    /**
     * Gives the book [to] copies of [from]'s bookmarks, made [at] then, each as [change] makes it
     * or left out if that gives null, unless it has some of its own. Those that land on one place,
     * as two on pages left out can, are one, a name kept if one has it.
     */
    @Transaction
    open suspend fun copyBookmarks(
        from: String,
        to: String,
        newId: () -> String,
        at: Long,
        change: (BookmarkEntity) -> BookmarkEntity?,
    ) {
        if (bookmarkList(to).isNotEmpty()) return
        val made = stampAfter(at, clearedAt(to))
        val copies =
            bookmarkList(from)
                .mapNotNull(change)
                .groupBy { it.locator }
                .values
                .map { same ->
                    same.firstOrNull { it.name.isNotBlank() } ?: same.first()
                }
        addBookmarks(
            copies.map { it.copy(id = newId(), fingerprint = to, changedAt = made, device = "") }
        )
    }

    @Query(
        "SELECT * FROM highlights WHERE fingerprint = :fingerprint AND NOT removed " +
            "ORDER BY progression, madeAt"
    )
    abstract fun highlights(fingerprint: String): Flow<List<HighlightEntity>>

    /** The book's highlights, those taken away too. */
    @Query("SELECT * FROM highlights WHERE fingerprint = :fingerprint")
    abstract suspend fun highlightList(fingerprint: String): List<HighlightEntity>

    @Insert abstract suspend fun addHighlights(highlights: List<HighlightEntity>)

    @Query(
        "SELECT * FROM highlights " +
            "WHERE fingerprint = :fingerprint AND locator = :locator AND NOT removed"
    )
    abstract suspend fun highlightsAt(fingerprint: String, locator: String): List<HighlightEntity>

    /**
     * The book's highlights in [chapter] that take in the letters from [startsAt] to [endsAt]: the
     * same words, or more around them. The closest fit comes first, then the latest made.
     */
    @Query(
        "SELECT * FROM highlights " +
            "WHERE fingerprint = :fingerprint AND chapter = :chapter AND NOT removed " +
            "AND startsAt <= :startsAt AND endsAt >= :endsAt " +
            "ORDER BY endsAt - startsAt, madeAt DESC"
    )
    abstract suspend fun highlightsAround(
        fingerprint: String,
        chapter: String,
        startsAt: Int,
        endsAt: Int,
    ): List<HighlightEntity>

    /**
     * The book's highlights the words at [locator] in [chapter] are, or lie within: by the letters
     * of the chapter's text they take, from [startsAt] to [endsAt], the closest fit first; or,
     * where those aren't known, those at the very same place.
     */
    suspend fun highlightsHolding(
        fingerprint: String,
        chapter: String,
        locator: String,
        startsAt: Int?,
        endsAt: Int?,
    ): List<HighlightEntity> =
        if (startsAt == null || endsAt == null) {
            highlightsAt(fingerprint, locator)
        } else {
            highlightsAround(fingerprint, chapter, startsAt, endsAt)
        }

    /**
     * Adds [highlight]; or, if its words are a highlight already, or lie within one, gives that
     * highlight its colour, and its note unless that's blank.
     */
    @Transaction
    open suspend fun addHighlight(highlight: HighlightEntity) {
        val same =
            with(highlight) { highlightsHolding(fingerprint, chapter, locator, startsAt, endsAt) }
                .firstOrNull()
        if (same == null) {
            val at = stampAfter(highlight.changedAt, clearedAt(highlight.fingerprint))
            addHighlights(listOf(highlight.copy(changedAt = at)))
        } else {
            val note = highlight.note.ifBlank { same.note }
            changeHighlight(same.id, highlight.colour, note, at = highlight.changedAt)
        }
    }

    /** Gives a highlight a colour and a note, unless it's been taken away. */
    @Query(
        "UPDATE highlights SET colour = :colour, note = :note, " +
            "changedAt = MAX(:at, changedAt + 1), device = '' WHERE id = :id AND NOT removed"
    )
    abstract suspend fun changeHighlight(
        id: String,
        colour: HighlightColour,
        note: String,
        at: Long,
    )

    /** Takes a highlight away at [at], forgetting its words and note. */
    @Query(
        "UPDATE highlights SET removed = 1, changedAt = MAX(:at, changedAt + 1), device = '', " +
            "note = '', locator = '$FORGOTTEN' WHERE id = :id AND NOT removed"
    )
    abstract suspend fun removeHighlight(id: String, at: Long)

    /**
     * Gives the book [to] copies of [from]'s highlights, changed [at] then, each as [change] makes
     * it or left out if that gives null, unless it has had some of its own; those taken away stay
     * behind.
     */
    @Transaction
    open suspend fun copyHighlights(
        from: String,
        to: String,
        newId: () -> String,
        at: Long,
        change: (HighlightEntity) -> HighlightEntity?,
    ) {
        if (highlightList(to).isNotEmpty()) return
        val made = stampAfter(at, clearedAt(to))
        val kept = highlightList(from).filterNot { it.removed }.mapNotNull(change)
        addHighlights(
            kept.map { it.copy(id = newId(), fingerprint = to, changedAt = made, device = "") }
        )
    }
}

/**
 * What a highlight taken away keeps of its locator, which holds its words and the text either side:
 * nothing, as an empty JSON object.
 */
internal const val FORGOTTEN = "{}"

/** A bookmark, as the reader sees it: where it is, the first words there, and its name. */
@Immutable
data class Bookmark(val id: String, val locator: Locator, val excerpt: String, val name: String)

/**
 * A highlight, as the reader sees it: where the words are, which its locator's text holds, their
 * colour and the reader's note. [letters] are the letters of the chapter's text they take, counting
 * anything but spaces, if that's known.
 */
@Immutable
data class Highlight(
    val id: String,
    val locator: Locator,
    val colour: HighlightColour,
    val note: String,
    val letters: IntRange? = null,
)

/**
 * The reader's marks in each book, by its fingerprint, so they stay with the book wherever its file
 * is: its bookmarks and highlights.
 */
class Marks(
    private val dao: MarksDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** The book's bookmarks in reading order, as they change. */
    fun bookmarks(fingerprint: String): Flow<List<Bookmark>> =
        dao.bookmarks(fingerprint).map { rows -> rows.mapNotNull { it.toBookmark() } }.flowOn(io)

    /**
     * Marks [locator] in the book, where the page starts with [excerpt], unless it's marked there
     * already: a second tap on the ribbon before the first shows doesn't mark it twice.
     */
    suspend fun bookmark(fingerprint: String, locator: Locator, excerpt: String = "") =
        withContext(io) {
            dao.addBookmark(
                BookmarkEntity(
                    id = newId(),
                    fingerprint = fingerprint,
                    locator = locator.toJSON().toString(),
                    progression = locator.locations.totalProgression ?: 0.0,
                    excerpt = excerpt,
                    name = "",
                    madeAt = clock(),
                )
            )
        }

    /**
     * Says that the page marked at [locator] starts with [excerpt], once the words have been read
     * off it, if it's still marked and that's not been said.
     */
    suspend fun describe(fingerprint: String, locator: Locator, excerpt: String) =
        withContext(io) {
            dao.describeBookmarks(fingerprint, locator.toJSON().toString(), excerpt, clock())
        }

    /** Names the bookmark, or takes its name away for a blank [name]. */
    suspend fun name(id: String, name: String) =
        withContext(io) { dao.nameBookmark(id, name.trim(), clock()) }

    /** Takes the bookmarks away, remembering that they were, for sync. */
    suspend fun remove(ids: List<String>) = withContext(io) { dao.removeBookmarks(ids, clock()) }

    /** The book's highlights in reading order, as they change. */
    fun highlights(fingerprint: String): Flow<List<Highlight>> =
        dao.highlights(fingerprint).map { rows -> rows.mapNotNull { it.toHighlight() } }.flowOn(io)

    /**
     * The highlight the words at [locator] in the book are, or lie within, if it has one, as
     * [highlight] finds it: by the [letters] of their chapter's text they take, the closest fit, as
     * one highlight can lie within another; or, where those aren't known, one at the very same
     * place.
     */
    suspend fun highlightAround(
        fingerprint: String,
        locator: Locator,
        letters: IntRange?,
    ): Highlight? =
        withContext(io) {
            dao.highlightsHolding(
                    fingerprint = fingerprint,
                    chapter = locator.chapter,
                    locator = locator.toJSON().toString(),
                    startsAt = letters?.first,
                    endsAt = letters?.let { it.last + 1 },
                )
                .firstNotNullOfOrNull { it.toHighlight() }
        }

    /**
     * Highlights the words at [locator] in the book, the [letters] of their chapter's text, if
     * they're known, in [colour], with [note]. Words that are a highlight already, or lie within
     * one, give it the new colour instead, and the note unless it's blank, so the same words chosen
     * again aren't highlighted twice. Words that only overlap a highlight are one of their own.
     */
    suspend fun highlight(
        fingerprint: String,
        locator: Locator,
        colour: HighlightColour,
        note: String = "",
        letters: IntRange? = null,
    ) =
        withContext(io) {
            val now = clock()
            dao.addHighlight(
                HighlightEntity(
                    id = newId(),
                    fingerprint = fingerprint,
                    locator = locator.toJSON().toString(),
                    chapter = locator.chapter,
                    startsAt = letters?.first,
                    endsAt = letters?.let { it.last + 1 },
                    progression = locator.locations.totalProgression ?: 0.0,
                    colour = colour,
                    note = note.trim(),
                    madeAt = now,
                    changedAt = now,
                    removed = false,
                )
            )
        }

    /** Gives the highlight [colour] and [note]; a blank note takes its note away. */
    suspend fun changeHighlight(id: String, colour: HighlightColour, note: String) =
        withContext(io) { dao.changeHighlight(id, colour, note.trim(), clock()) }

    /** Takes the highlight away, remembering that it was, for sync, but not its words or note. */
    suspend fun removeHighlight(id: String) = withContext(io) { dao.removeHighlight(id, clock()) }

    /**
     * Gives the book [to], converted or cleaned up from the book [from], its marks: the converters
     * write a book the same way each time, so they point into the same chapters, and Clean up says
     * where its pages went ([move]). A book with marks of its own keeps them.
     */
    suspend fun carryOver(from: String, to: String, move: PlaceMove? = null) =
        withContext(io) {
            val now = clock()
            dao.copyBookmarks(from, to, newId, now) { bookmark ->
                if (move == null) bookmark else moved(bookmark, move)
            }
            dao.copyHighlights(from, to, newId, now) { highlight ->
                if (move == null) highlight else moved(highlight, move)
            }
        }

    private fun moved(bookmark: BookmarkEntity, move: PlaceMove): BookmarkEntity? {
        val locator = locatorOf(bookmark.locator)?.let(move::place) ?: return null
        return bookmark.copy(
            locator = locator.toJSON().toString(),
            progression = locator.startProgression() ?: bookmark.progression,
        )
    }

    private fun moved(highlight: HighlightEntity, move: PlaceMove): HighlightEntity? {
        val locator = locatorOf(highlight.locator)?.let(move::highlight) ?: return null
        val letters = move.letters(locator, highlight.letters)
        return highlight.copy(
            locator = locator.toJSON().toString(),
            chapter = locator.chapter,
            startsAt = letters?.first,
            endsAt = letters?.let { it.last + 1 },
            progression = locator.locations.totalProgression ?: highlight.progression,
        )
    }
}

/** The bookmark this row holds, or null if its place can't be read back. */
private fun BookmarkEntity.toBookmark(): Bookmark? =
    locatorOf(locator)?.let { Bookmark(id, it, excerpt, name) }

/** The highlight this row holds, or null if its place can't be read back. */
private fun HighlightEntity.toHighlight(): Highlight? =
    locatorOf(locator)?.let { Highlight(id, it, colour, note, letters) }

/** The letters of its chapter's text the highlight takes, if they're known. */
private val HighlightEntity.letters: IntRange?
    get() = if (startsAt != null && endsAt != null) startsAt until endsAt else null

/**
 * The chapter the words at this place are in, as highlights are kept by: its address in the book,
 * without a fragment; or, as a PDF's pages share an address, its page's ([pageAddress]).
 */
private val Locator.chapter: String
    get() = pageAddress() ?: href.removeFragment().toString()
