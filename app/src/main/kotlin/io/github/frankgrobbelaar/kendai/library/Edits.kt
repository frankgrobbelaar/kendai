package io.github.frankgrobbelaar.kendai.library

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * A book's details as the user edited them in kendai, by its fingerprint, over those its file has:
 * each that's null is the file's own. They follow the book wherever its files are, and reading its
 * file again never changes them. Its [cover] is the name of a cover kendai keeps ([Covers]). They
 * changed last [changedAt] then, on the [device] with that sync id, empty for this one.
 */
@Entity(tableName = "edits")
data class EditEntity(
    @PrimaryKey val fingerprint: String,
    val title: String? = null,
    /**
     * Its authors, all of them, in place of all the file's: one line, their names parted by commas,
     * as a comic's line parts them ([authorLineOf]), "Boulet, Pénélope Bagieu".
     */
    val author: String? = null,
    val series: String? = null,
    /** Its number in its series, as it's written: 2, 2.5 or 1A. */
    val seriesNumber: String? = null,
    /** The language it's written in, as a BCP 47 tag: "en" or "pt-BR". */
    val language: String? = null,
    val kind: BookKind? = null,
    val description: String? = null,
    val cover: String? = null,
    @ColumnInfo(defaultValue = "0") val changedAt: Long = 0,
    @ColumnInfo(defaultValue = "") val device: String = "",
) {
    /** Whether it edits nothing, so there's nothing to keep. */
    val none: Boolean
        get() =
            listOf(title, author, series, seriesNumber, language, kind, description, cover).all {
                it == null
            }

    /** The details alone, without when they changed and where. */
    val details: EditEntity
        get() = copy(changedAt = 0, device = "")

    /**
     * What sync shares of it: the details but the cover, which stays on its device; or null if it
     * edits nothing else.
     */
    val shared: EditEntity?
        get() = copy(cover = null, changedAt = 0, device = "").takeUnless { it.none }
}

/** A book whose authors were edited to those [author] names ([EditEntity.author]). */
data class EditedAuthor(val fingerprint: String, val author: String)

/** The authors named in an edited [line] ([EditEntity.author]), each once. */
internal fun authorsOfLine(line: String): List<Author> = authorsIn(line, COMIC_AUTHORS)

/** [names] as an edited line names them ([EditEntity.author]): "Boulet, Pénélope Bagieu". */
internal fun authorLineOf(names: List<String>): String = names.joinToString("$COMIC_AUTHORS ")

@Dao
abstract class EditsDao : StampsDao() {
    /** The book [fingerprint]'s edits, as they change; null while it has none. */
    @Query("SELECT * FROM edits WHERE fingerprint = :fingerprint")
    abstract fun edit(fingerprint: String): Flow<EditEntity?>

    @Query("SELECT * FROM edits WHERE fingerprint IN (:fingerprints)")
    abstract suspend fun editsOf(fingerprints: List<String>): List<EditEntity>

    /**
     * Keeps [edits] in place of what their books had, changed [at] then on this device. What sync
     * shares of each ([EditEntity.shared]) is stamped after what it replaces ([stampAfter]) if it
     * changed, but left as it was, with when it changed and where, if only the cover did, so the
     * cover doesn't make older details beat newer ones from another device. Details taken away are
     * remembered, for sync, and edits that edit nothing are forgotten.
     */
    @Transaction
    open suspend fun change(edits: List<EditEntity>, at: Long) {
        val had = editsOf(edits.map { it.fingerprint }).associateBy { it.fingerprint }
        for (edit in edits) {
            val book = edit.fingerprint
            val before = had[book]
            val shared = edit.shared
            when {
                shared == before?.shared ->
                    keep(
                        edit.copy(changedAt = before?.changedAt ?: 0, device = before?.device ?: "")
                    )
                shared == null -> {
                    val removal = stampAfter(at, before?.changedAt)
                    putRemovals(listOf(RemovalEntity(Removed.Edits, book, book, removal)))
                    keep(edit.copy(changedAt = 0, device = ""))
                }
                else -> {
                    val changed = stampAfter(at, before?.changedAt, removedAt(Removed.Edits, book))
                    keep(edit.copy(changedAt = changed, device = ""))
                }
            }
        }
    }

    /** Puts [edit] in place of its book's edits, or forgets them if it edits nothing. */
    private suspend fun keep(edit: EditEntity) {
        if (edit.none) delete(listOf(edit.fingerprint)) else put(listOf(edit))
    }

    /** Whether any book's edits name the cover called [name]. */
    @Query("SELECT EXISTS (SELECT 1 FROM edits WHERE cover = :name)")
    abstract suspend fun names(name: String): Boolean

    /**
     * Gives the book [to] the edits of the book [from], unless it has its own, naming the same
     * cover; then keeps those [left] of them, if any are, changed [at] then ([change]). With
     * [from]'s file at [replaced] written over, or gone for one of another name, [from]'s edits let
     * their cover go, unless another file of it is in the library: the cover let go, if one was.
     */
    @Transaction
    open suspend fun carryOver(
        from: String,
        to: String,
        at: Long,
        replaced: String?,
        left: (EditEntity) -> EditEntity,
    ): String? {
        val carried =
            editsOf(listOf(to)).singleOrNull()
                ?: editsOf(listOf(from)).singleOrNull()?.copy(fingerprint = to, device = "")
                ?: return null
        change(listOf(left(carried)), at)
        val had = editsOf(listOf(from)).singleOrNull()
        val cover = had?.cover
        if (replaced == null || cover == null || hasFileBesides(from, replaced)) return null
        change(listOf(had.copy(cover = null)), at)
        return cover
    }

    @Query(
        "SELECT EXISTS (SELECT 1 FROM copies WHERE fingerprint = :fingerprint AND path != :path)"
    )
    protected abstract suspend fun hasFileBesides(fingerprint: String, path: String): Boolean

    @Upsert protected abstract suspend fun put(edits: List<EditEntity>)

    @Query("DELETE FROM edits WHERE fingerprint IN (:fingerprints)")
    protected abstract suspend fun delete(fingerprints: List<String>)

    @Upsert protected abstract suspend fun putRemovals(removals: List<RemovalEntity>)
}

/**
 * The details the user edited in kendai, by the books' fingerprints, and the covers kept for them.
 * Nothing here touches a book's file: what's written into one is Clean up's to write.
 */
class Edits(
    private val dao: EditsDao,
    private val covers: Covers,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The book [fingerprint]'s edits, as they change; null while it has none. */
    fun of(fingerprint: String): Flow<EditEntity?> = dao.edit(fingerprint)

    /** The edits of those of the books with [fingerprints] that have any, by fingerprint. */
    suspend fun of(fingerprints: List<String>): Map<String, EditEntity> =
        withContext(io) {
            fingerprints.chunked(BATCH).flatMap { dao.editsOf(it) }.associateBy { it.fingerprint }
        }

    /**
     * Keeps [edits] in place of those their books had; a book's that edits nothing is forgotten.
     * Those that change nothing are left as they were, with when they changed, and those that
     * change only the cover keep when their details did ([EditsDao.change]). A cover kept for one
     * of them that no book's edits name any more is deleted.
     */
    suspend fun save(edits: List<EditEntity>) =
        withContext(io) {
            val had =
                edits
                    .chunked(BATCH)
                    .flatMap { some -> dao.editsOf(some.map { it.fingerprint }) }
                    .associateBy { it.fingerprint }
            val changed = edits.filterNot { it.details == had[it.fingerprint]?.details }
            val now = clock()
            changed.chunked(BATCH).forEach { dao.change(it, now) }
            had.values
                .mapNotNull { it.cover }
                .distinct()
                .filterNot { dao.names(it) }
                .forEach(covers::forget)
        }

    /**
     * Keeps [picture], in any format Android decodes, as a cover for the book [fingerprint], made
     * small, under a name of its own, as each new cover has one, with the picture [picked], if it
     * was one, as it'd be written into the book: the name, for its edits to give, or null if it
     * isn't a picture. Nothing of it stays if it can't all be kept.
     */
    suspend fun keepCover(fingerprint: String, picture: ByteArray, picked: ByteArray? = null) =
        withContext(io) {
            val name = "$fingerprint-${clock()}"
            var kept = false
            try {
                picked?.let { covers.keepPicked(name, it) }
                kept = covers.keep(name, picture)
            } finally {
                if (!kept) covers.forget(name)
            }
            name.takeIf { kept }
        }

    /**
     * The pictures the covers of [edits] were picked as, kept to be written into their books' files
     * later, by the books' fingerprints: none for a cover from a page, or kept before pictures
     * were, or one that doesn't decode ([Covers.hasWholePicked]).
     */
    suspend fun pickedCovers(edits: Collection<EditEntity>): Map<String, String> =
        withContext(io) {
            edits
                .mapNotNull { edit ->
                    edit.cover?.takeIf(covers::hasWholePicked)?.let {
                        edit.fingerprint to covers.pickedOf(it).path
                    }
                }
                .toMap()
        }

    /**
     * Deletes the cover called [name], kept for edits that couldn't be saved, unless a book's edits
     * name it after all.
     */
    suspend fun forgetUnnamed(name: String) =
        withContext(io) { if (!dao.names(name)) covers.forget(name) }

    /**
     * Gives the book [to], converted or cleaned up from the book [from], [from]'s edits, unless it
     * has its own, as [BookStates.carryOver] gives it its status: those [left] of them once its
     * file says the rest itself, as when they were written into it. Saved in place of [from]'s file
     * at [replaced], over it or by another name, [from]'s edits let their cover go, unless another
     * file of it is in the library, as there's no book of it left to show it: deleted, once no
     * book's edits name it.
     */
    suspend fun carryOver(
        from: String,
        to: String,
        replaced: String? = null,
        left: (EditEntity) -> EditEntity = { it },
    ) =
        withContext(io) {
            if (from == to) return@withContext
            val cover = dao.carryOver(from, to, clock(), replaced, left)
            if (cover != null && !dao.names(cover)) covers.forget(cover)
        }

    private companion object {
        /** Within the most values SQLite takes in one statement. */
        const val BATCH = 500
    }
}

/**
 * Every book's [authors], with those of the books whose authors were [edited] as the edits name
 * them instead, all of them: one name is one author. A name that's one it had keeps the name to
 * sort it by that the book gave.
 */
internal fun authorsWith(
    authors: List<AuthorEntity>,
    edited: List<EditedAuthor>,
): List<AuthorEntity> {
    if (edited.isEmpty()) return authors
    val lines = edited.associateBy { it.fingerprint }
    val had = authors.filter { it.fingerprint in lines }.groupBy { it.fingerprint }
    return authors.filter { it.fingerprint !in lines } +
        edited.flatMap { edit ->
            val own = had[edit.fingerprint].orEmpty()
            authorsOfLine(edit.author).mapIndexed { i, author ->
                val key = matchKeyOf(author.name)
                val sortName = own.find { matchKeyOf(it.name) == key }?.sortName.orEmpty()
                AuthorEntity(edit.fingerprint, i, author.name, sortName)
            }
        }
}
