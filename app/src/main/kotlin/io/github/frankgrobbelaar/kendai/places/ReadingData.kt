package io.github.frankgrobbelaar.kendai.places

import androidx.compose.runtime.Immutable
import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.library.LastChange
import io.github.frankgrobbelaar.kendai.library.RemovalEntity
import io.github.frankgrobbelaar.kendai.library.Removed
import io.github.frankgrobbelaar.kendai.library.stampAfter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * What reading has left of a book in kendai, by its fingerprint: its highlights, how many of them
 * have a note, its bookmarks, and whether it has a place, where it was left.
 */
data class ReadingTally(
    val fingerprint: String,
    val highlights: Int,
    val notes: Int,
    val bookmarks: Int,
    val placed: Boolean,
)

/**
 * A highlight as Export writes it: its [words], the reader's [note], and where it is: its [page] in
 * a PDF or a comic, or else how far through the book, from 0 to 1 ([progression]).
 */
@Immutable
data class ExportedHighlight(
    val words: String,
    val note: String,
    val page: Int?,
    val progression: Double,
)

@Dao
abstract class ReadingDataDao {
    /**
     * What reading has left of each book that has anything left: the bookmarks and highlights made
     * on any of the user's devices, as sync brought them, and the places any left it at.
     */
    @Query(
        "SELECT fingerprint, SUM(highlights) AS highlights, SUM(notes) AS notes, " +
            "SUM(bookmarks) AS bookmarks, MAX(placed) AS placed FROM (" +
            "SELECT fingerprint, COUNT(*) AS highlights, SUM(trim(note) != '') AS notes, " +
            "0 AS bookmarks, 0 AS placed FROM highlights WHERE NOT removed GROUP BY fingerprint " +
            "UNION ALL SELECT fingerprint, 0, 0, COUNT(*), 0 FROM bookmarks GROUP BY fingerprint " +
            "UNION ALL SELECT fingerprint, 0, 0, 0, 1 FROM places " +
            "UNION ALL SELECT fingerprint, 0, 0, 0, 1 FROM device_places) GROUP BY fingerprint"
    )
    abstract fun tallies(): Flow<List<ReadingTally>>

    /**
     * Forgets the places of the books with these [fingerprints], those other devices left them at
     * too, the statuses they were marked by hand, and their bookmarks, and takes their highlights
     * away at [now], with their words and notes, all at once. That it was done is remembered, so
     * sync forgets all of it on the other devices too: everything from before then, which is after
     * all it forgot here, however far ahead a clock that stamped some of it ran ([stampAfter]).
     */
    @Transaction
    open suspend fun clear(fingerprints: List<String>, now: Long) {
        fingerprints.chunked(BATCH).forEach { some ->
            val latest = lastChanged(some).associate { it.id to it.at }
            forgetPlaces(some)
            forgetDevicePlaces(some)
            unmark(some)
            removeBookmarks(some)
            removeHighlights(some, now)
            putRemovals(
                some.map { RemovalEntity(Removed.ReadingData, it, it, stampAfter(now, latest[it])) }
            )
        }
    }

    /**
     * When the reading data of each of the books with these [fingerprints] last changed, on any
     * device: its places, statuses, bookmarks and highlights, and when it was cleared before.
     */
    @Query(
        "SELECT fingerprint AS id, MAX(at) AS at FROM (" +
            "SELECT fingerprint, savedAt AS at FROM places UNION ALL " +
            "SELECT fingerprint, savedAt FROM device_places UNION ALL " +
            "SELECT fingerprint, setAt FROM statuses UNION ALL " +
            "SELECT fingerprint, changedAt FROM bookmarks UNION ALL " +
            "SELECT fingerprint, changedAt FROM highlights UNION ALL " +
            "SELECT fingerprint, at FROM removals WHERE kind = 'ReadingData') " +
            "WHERE fingerprint IN (:fingerprints) GROUP BY fingerprint"
    )
    protected abstract suspend fun lastChanged(fingerprints: List<String>): List<LastChange>

    @Query("DELETE FROM places WHERE fingerprint IN (:fingerprints)")
    protected abstract suspend fun forgetPlaces(fingerprints: List<String>)

    @Query("DELETE FROM device_places WHERE fingerprint IN (:fingerprints)")
    protected abstract suspend fun forgetDevicePlaces(fingerprints: List<String>)

    @Upsert protected abstract suspend fun putRemovals(removals: List<RemovalEntity>)

    @Query("DELETE FROM statuses WHERE fingerprint IN (:fingerprints)")
    protected abstract suspend fun unmark(fingerprints: List<String>)

    @Query("DELETE FROM bookmarks WHERE fingerprint IN (:fingerprints)")
    protected abstract suspend fun removeBookmarks(fingerprints: List<String>)

    @Query(
        "UPDATE highlights SET removed = 1, changedAt = MAX(:at, changedAt + 1), device = '', " +
            "note = '', locator = '$FORGOTTEN' WHERE fingerprint IN (:fingerprints) AND NOT removed"
    )
    protected abstract suspend fun removeHighlights(fingerprints: List<String>, at: Long)

    /**
     * The highlights of the books with these [fingerprints], each book's in reading order: on a
     * page of a PDF or a comic, whose highlights all start as far through the book, the page's.
     */
    @Transaction
    open suspend fun highlights(fingerprints: List<String>): List<HighlightEntity> =
        fingerprints.chunked(BATCH).flatMap { highlightsOf(it) }

    @Query(
        "SELECT * FROM highlights WHERE fingerprint IN (:fingerprints) AND NOT removed " +
            "ORDER BY progression, startsAt, madeAt"
    )
    protected abstract suspend fun highlightsOf(fingerprints: List<String>): List<HighlightEntity>

    private companion object {
        /** Within the most values SQLite takes in one statement. */
        const val BATCH = 500
    }
}

/**
 * What reading has left of each book in kendai, by its fingerprint, as the library's actions see
 * it: how much there is, the highlights Export writes, and all of it for Clear reading data to
 * forget.
 */
class ReadingData(
    private val dao: ReadingDataDao,
    private val openBooks: OpenBooks,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What reading has left of each book that has anything left, by its fingerprint. */
    val tallies: Flow<Map<String, ReadingTally>> =
        dao.tallies().map { all -> all.associateBy { it.fingerprint } }.flowOn(io)

    /**
     * Forgets where the books with these [fingerprints] were left, so they're new again, with the
     * statuses they were marked by hand, their bookmarks and their highlights, with the notes on
     * them. The highlights stay as taken away, as the reader's do, for sync to take away elsewhere,
     * but without their words or notes. A book still open in a reader is waited for, so the place
     * it keeps as it closes doesn't come back after.
     */
    suspend fun clear(fingerprints: List<String>) {
        openBooks.open.first { open -> fingerprints.none(open::containsKey) }
        withContext(io) { dao.clear(fingerprints, clock()) }
    }

    /**
     * The highlights of each of the books with these [fingerprints] that has any, in reading order,
     * by its fingerprint.
     */
    suspend fun highlights(fingerprints: List<String>): Map<String, List<ExportedHighlight>> =
        withContext(io) {
            dao.highlights(fingerprints)
                .groupBy { it.fingerprint }
                .mapValues { (_, highlights) -> highlights.mapNotNull(::exportedOf) }
                .filterValues { it.isNotEmpty() }
        }
}

/** [highlight] as Export writes it, or null if its place can't be read back. */
private fun exportedOf(highlight: HighlightEntity): ExportedHighlight? {
    val locator = locatorOf(highlight.locator) ?: return null
    return ExportedHighlight(
        words = locator.text.highlight.orEmpty().trim(),
        note = highlight.note,
        page = locator.pageNumber(),
        progression = highlight.progression,
    )
}
