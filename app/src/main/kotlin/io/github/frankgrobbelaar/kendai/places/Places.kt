package io.github.frankgrobbelaar.kendai.places

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.RemovalEntity
import io.github.frankgrobbelaar.kendai.library.Removed
import io.github.frankgrobbelaar.kendai.library.SeenStampsDao
import io.github.frankgrobbelaar.kendai.library.stampAfter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator

/** Where a book was left: Readium's locator for it, and how far through the book that is. */
@Entity(tableName = "places")
data class PlaceEntity(
    @PrimaryKey val fingerprint: String,
    /** Readium's locator, as JSON. */
    val locator: String,
    /** How far through the whole book, from 0 to 1. */
    val progression: Double,
    /** When it was saved, in milliseconds since the epoch. */
    val savedAt: Long,
    /**
     * Where on the place's page the reader was last, as Readium's locator, as JSON, if they moved
     * within the page after the place was kept: a big font's next screen of one of Readium's pages,
     * or further down a tall PDF page. It's this device's alone, so the book opens there again
     * here, while the place, and when it was kept, stay as the other devices have them.
     */
    val spot: String? = null,
    /**
     * When it was kept, by this device's clock, as the library orders books by when they were read:
     * [savedAt] comes after what it replaces whatever the clocks say, so it's as far ahead as
     * another device's clock was, should that have been.
     */
    @ColumnInfo(defaultValue = "0") val seenAt: Long = savedAt,
)

/**
 * Where another of the user's devices left a book, as sync brought it: its [device], by its sync
 * id, Readium's locator for the place, how far through the book that is, and when it was saved
 * there.
 */
@Entity(tableName = "device_places", primaryKeys = ["fingerprint", "device"])
data class DevicePlaceEntity(
    val fingerprint: String,
    val device: String,
    val locator: String,
    val progression: Double,
    val savedAt: Long,
    /**
     * When sync brought it, by this device's clock, or when it was saved, if that's sooner, as the
     * library orders books by when they were read: a place a clock far ahead saved comes first only
     * until a book's read after it came, not until real time passes it.
     */
    @ColumnInfo(defaultValue = "0") val seenAt: Long = savedAt,
)

/**
 * Where each book was left, as the library shows it: on this device, with where on its page the
 * reader was last, or while it has no place here, where another of the user's devices left it last,
 * as sync brought it. Once the book's read here, its own place counts alone.
 */
internal const val PLACES =
    "(SELECT fingerprint, locator, progression, savedAt, spot, seenAt FROM places UNION ALL " +
        "SELECT fingerprint, locator, progression, savedAt, NULL, seenAt FROM device_places d " +
        "WHERE fingerprint NOT IN (SELECT fingerprint FROM places) AND NOT EXISTS " +
        "(SELECT 1 FROM device_places n WHERE n.fingerprint = d.fingerprint AND " +
        "(n.savedAt > d.savedAt OR n.savedAt = d.savedAt AND n.device > d.device)))"

/** Pages or scrolling, for a book it's been chosen for. */
@Entity(tableName = "layouts")
data class LayoutEntity(@PrimaryKey val fingerprint: String, val scroll: Boolean)

/** How a PDF's or a comic's pages are shown, for a book it's been chosen for. */
@Entity(tableName = "page_layouts")
data class PageLayoutEntity(
    @PrimaryKey val fingerprint: String,
    @Embedded val layout: PageLayout,
)

@Dao
abstract class PlacesDao : SeenStampsDao() {
    @Query("SELECT * FROM places WHERE fingerprint = :fingerprint")
    abstract suspend fun place(fingerprint: String): PlaceEntity?

    /**
     * The newest of the places other devices left the book with [fingerprint] at, as sync brings
     * them, as it changes: the latest kept, then, of two kept at once, the higher device id's.
     */
    @Query(
        "SELECT * FROM device_places WHERE fingerprint = :fingerprint " +
            "ORDER BY savedAt DESC, device DESC LIMIT 1"
    )
    abstract fun newestPlaceElsewhere(fingerprint: String): Flow<DevicePlaceEntity?>

    /** Where the book with [fingerprint] was left, here or on another device ([PLACES]). */
    @Query("SELECT * FROM $PLACES WHERE fingerprint = :fingerprint")
    abstract suspend fun placeAnywhere(fingerprint: String): PlaceEntity?

    /**
     * Keeps [place] as where its reader left the book, if they've read on: true if it did. Where
     * the book is laid out as it opens ([opening]), which can be a page either side of it, isn't
     * reading on, nor is a move within the page this device left the book on, which is kept as
     * where on it the reader is ([PlaceEntity.spot]), and never synced: this device's place stays
     * as it was, and when, as the newest place, which another device offers to go to, is only ever
     * where a book was read last. The first place a book has here is kept, opening or not.
     *
     * A place kept comes after the place it replaces, after the newest place another device left
     * the book at, and after the book's reading data was cleared ([stampAfter]). A device with no
     * place of its own opens the book at the latest of the others' ([PLACES]), so this one, read on
     * from theirs, has to come after them whatever the clocks say. When it was kept by this
     * device's clock stays as it was given ([PlaceEntity.seenAt]), after every other book's
     * ([seenBefore]). On another page than the place kept before it, the reader has moved on, so a
     * status marked by hand gives way to reading's; unless the screen at [place] still [shows] that
     * place, as a book laid out anew, in another size, turned or shown as spreads, can start a page
     * from it.
     */
    @Transaction
    open suspend fun keep(
        place: PlaceEntity,
        opening: Boolean = false,
        shows: (PlaceEntity) -> Boolean = { false },
    ): Boolean {
        val before = place(place.fingerprint)
        val samePage = before?.let(place::samePageAs)
        if (before != null && opening) return false
        if (before != null && samePage == true) {
            val spot = place.locator.takeUnless { it == before.locator }
            if (spot != before.spot) upsert(before.copy(spot = spot))
            return false
        }
        val savedAt =
            stampAfter(
                place.savedAt,
                before?.savedAt,
                newestElsewhere(place.fingerprint),
                clearedAt(place.fingerprint),
            )
        seenBefore(place.seenAt)
        upsert(place.copy(savedAt = savedAt, spot = null))
        if (before != null && samePage == false && !shows(before)) {
            val marked = markedAt(place.fingerprint) ?: return true
            unmark(place.fingerprint)
            // Remembered as it goes, so sync takes the mark away on the other devices too.
            putRemoval(
                RemovalEntity(
                    Removed.Status,
                    place.fingerprint,
                    place.fingerprint,
                    stampAfter(savedAt, marked),
                )
            )
        }
        return true
    }

    /**
     * Puts [place] as it is, as one carried over to a saved book is, as nothing's been read, but
     * after the book's reading data was cleared, if it was.
     */
    @Transaction
    open suspend fun put(place: PlaceEntity) {
        upsert(place.copy(savedAt = stampAfter(place.savedAt, clearedAt(place.fingerprint))))
    }

    @Upsert protected abstract suspend fun upsert(place: PlaceEntity)

    /**
     * When the newest of the places other devices left the book at was kept, as sync brought it.
     */
    @Query("SELECT MAX(savedAt) FROM device_places WHERE fingerprint = :fingerprint")
    protected abstract suspend fun newestElsewhere(fingerprint: String): Long?

    @Query("SELECT setAt FROM statuses WHERE fingerprint = :fingerprint")
    protected abstract suspend fun markedAt(fingerprint: String): Long?

    /** Forgets the status the book was marked by hand. */
    @Query("DELETE FROM statuses WHERE fingerprint = :fingerprint")
    protected abstract suspend fun unmark(fingerprint: String)

    /**
     * The status the book was marked by hand, if it was, until the reader moved on in it: not the
     * mark Save leaves on a book's original, as the book saved from it carries its reading on
     * ([io.github.frankgrobbelaar.kendai.library.StatusEntity.retiredFor]).
     */
    @Query("SELECT status FROM statuses WHERE fingerprint = :fingerprint AND retiredFor IS NULL")
    abstract suspend fun marked(fingerprint: String): ReadingStatus?

    @Upsert protected abstract suspend fun putRemoval(removal: RemovalEntity)

    @Query("SELECT scroll FROM layouts WHERE fingerprint = :fingerprint")
    abstract suspend fun scroll(fingerprint: String): Boolean?

    @Upsert abstract suspend fun setLayout(layout: LayoutEntity)

    @Query("SELECT * FROM page_layouts WHERE fingerprint = :fingerprint")
    abstract suspend fun pageLayout(fingerprint: String): PageLayoutEntity?

    @Upsert abstract suspend fun setPageLayout(layout: PageLayoutEntity)
}

/**
 * Whether this place is on the same page of its book as [other], as the readers count pages: the
 * same of Readium's pages in an EPUB, the same page of a PDF or comic, or the same line at the top
 * of a guide; and both at the end of the book or neither, as a reflowed book's last screen can
 * start on the page before it. Places that don't say their page, as an EPUB's sentences read aloud
 * once didn't, are on the same page only when they're at the same place. A page and a place that
 * doesn't say its page, pages of two kinds, as a PDF's place is in the EPUB it became, or a place
 * that can't be read, can't be told apart: null.
 */
internal fun PlaceEntity.samePageAs(other: PlaceEntity): Boolean? {
    val here = locatorOf(locator) ?: return null
    val there = locatorOf(other.locator) ?: return null
    val page = here.locations.position
    val before = there.locations.position
    return when {
        page != null && before != null ->
            if (here.mediaType != there.mediaType) null
            else page == before && (progression >= 1.0) == (other.progression >= 1.0)
        page == null && before == null ->
            here.href == there.href &&
                here.locations.progression == there.locations.progression &&
                progression == other.progression
        else -> null
    }
}

/**
 * Where each book was left, by its fingerprint, so it opens there again wherever its file is; and
 * how it's laid out: a reflowed book in pages or scrolling, fixed pages fitted and paired.
 */
class Places(
    private val dao: PlacesDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val keeping =
        MutableSharedFlow<Unit>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /**
     * Each time a reader keeps a place, having read on, from now on, as sync sends it soon after.
     */
    val kept: Flow<Unit> = keeping.asSharedFlow()

    /**
     * Where the book was left: here, where on its page the reader was last, or while it has no
     * place here, where another of the user's devices left it last, as sync brought it; null if
     * it's never been opened.
     */
    suspend fun of(fingerprint: String): Locator? =
        withContext(io) {
            // A place that can't be read back opens the book at its start; a spot on its page,
            // at the place.
            dao.placeAnywhere(fingerprint)?.let {
                it.spot?.let(::locatorOf) ?: locatorOf(it.locator)
            }
        }

    /** Where this device left the book, and when, if it has: never another device's place. */
    suspend fun here(fingerprint: String): PlaceEntity? = withContext(io) { dao.place(fingerprint) }

    /**
     * Whether the book is marked finished, as it is by hand until the reader moves on in it, so it
     * offers to start again wherever it was left.
     */
    suspend fun markedFinished(fingerprint: String): Boolean =
        withContext(io) { dao.marked(fingerprint) == ReadingStatus.Finished }

    /**
     * Keeps [locator] as where the book was left, if the reader has read on, or else as where on
     * its page they are ([PlacesDao.keep]); [opening] for where the book is laid out as it opens,
     * or again as the phone turns, which only says where it is. While the screen at [locator] still
     * [shows] the place kept before, a status marked by hand holds.
     */
    suspend fun keep(
        fingerprint: String,
        locator: Locator,
        opening: Boolean = false,
        shows: (Locator) -> Boolean = { false },
    ) {
        val kept =
            withContext(io) {
                dao.keep(
                    PlaceEntity(
                        fingerprint = fingerprint,
                        locator = locator.toJSON().toString(),
                        progression = locator.locations.totalProgression ?: 0.0,
                        savedAt = clock(),
                    ),
                    opening,
                ) { before ->
                    locatorOf(before.locator)?.let(shows) == true
                }
            }
        if (kept) keeping.tryEmit(Unit)
    }

    /** Whether the book scrolls, if that's been chosen for it. */
    suspend fun scrollOf(fingerprint: String): Boolean? =
        withContext(io) { dao.scroll(fingerprint) }

    suspend fun setScroll(fingerprint: String, scroll: Boolean) =
        withContext(io) { dao.setLayout(LayoutEntity(fingerprint, scroll)) }

    /** How the book's pages are laid out, as chosen for it, or as they start out. */
    suspend fun pageLayoutOf(fingerprint: String): PageLayout =
        withContext(io) { dao.pageLayout(fingerprint)?.layout ?: PageLayout() }

    suspend fun setPageLayout(fingerprint: String, layout: PageLayout) =
        withContext(io) { dao.setPageLayout(PageLayoutEntity(fingerprint, layout)) }

    /**
     * Gives the book [to], converted or cleaned up from the book [from], its place and layout: the
     * converters write a book the same way each time, so the place points into the same chapters,
     * and Clean up says where its pages went ([move]). The pages' layout goes with them, and with
     * [samePages], as a book whose details alone were written has, or a comic converted to a CBZ. A
     * book with a place of its own keeps it.
     */
    suspend fun carryOver(
        from: String,
        to: String,
        move: PlaceMove? = null,
        samePages: Boolean = false,
    ) =
        withContext(io) {
            if (dao.place(to) == null) dao.place(from)?.let { carryPlace(it, to, move) }
            if (dao.scroll(to) == null)
                dao.scroll(from)?.let { dao.setLayout(LayoutEntity(to, it)) }
            if ((move != null || samePages) && dao.pageLayout(to) == null) {
                dao.pageLayout(from)?.let { dao.setPageLayout(it.copy(fingerprint = to)) }
            }
        }

    private suspend fun carryPlace(place: PlaceEntity, to: String, move: PlaceMove?) {
        if (move == null) return dao.put(place.copy(fingerprint = to))
        val moved = locatorOf(place.locator)?.let(move::place) ?: return
        dao.put(
            place.copy(
                fingerprint = to,
                locator = moved.toJSON().toString(),
                progression = moved.locations.totalProgression ?: place.progression,
                spot = place.spot?.let(::locatorOf)?.let(move::place)?.toJSON()?.toString(),
            )
        )
    }
}

/** The locator [json] says, as [Locator.toJSON] writes it, or null if it can't be read. */
fun locatorOf(json: String): Locator? =
    try {
        Locator.fromJSON(JSONObject(json))
    } catch (_: JSONException) {
        null
    }
