package io.github.frankgrobbelaar.kendai.library

import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * One of a book's authors, at its [position] among them: their [name] as the book writes it, and
 * the name it gives to sort them by, if it gives one, or else nothing.
 */
@Entity(tableName = "authors", primaryKeys = ["fingerprint", "position"])
data class AuthorEntity(
    val fingerprint: String,
    val position: Int,
    val name: String,
    val sortName: String,
)

/**
 * A book known from before kendai kept all its authors and its series number as it writes it: the
 * next look that finds one of its files unchanged reads its details again, once.
 */
@Entity(tableName = "rereads") data class RereadEntity(@PrimaryKey val fingerprint: String)

/**
 * What the library keeps of its books' details beside their own: each book's authors, and the books
 * whose details are to be read again. [LibraryDao] is one, so a book is added with its authors.
 */
abstract class DetailsDao {
    /** Every book's authors, each book's in their order, as they change. */
    @Query("SELECT * FROM authors ORDER BY fingerprint, position")
    abstract fun authors(): Flow<List<AuthorEntity>>

    /** The books whose authors the user edited in kendai, as the edits name them. */
    @Query("SELECT fingerprint, author FROM edits WHERE author IS NOT NULL")
    abstract fun editedAuthors(): Flow<List<EditedAuthor>>

    /** The authors of the books with [fingerprints], as their files name them, in their order. */
    @Query("SELECT * FROM authors WHERE fingerprint IN (:fingerprints) ORDER BY position")
    abstract suspend fun authorsOf(fingerprints: List<String>): List<AuthorEntity>

    /** The books whose details are to be read again ([RereadEntity]). */
    @Query("SELECT fingerprint FROM rereads") abstract suspend fun rereads(): List<String>

    /**
     * The book [fingerprint]'s details read again: its [author] as the library shows it, its
     * [seriesNumber] as it writes it, and its [authors], which take the place of those it had. It
     * isn't read again after this.
     */
    @Transaction
    open suspend fun readAgain(
        fingerprint: String,
        author: String,
        seriesNumber: String,
        authors: List<Author>,
    ) {
        setDetails(fingerprint, author, seriesNumber)
        setAuthors(fingerprint, authors)
        forgetReread(fingerprint)
    }

    /** Keeps what's known of the book [fingerprint], whose details aren't to be read again. */
    @Query("DELETE FROM rereads WHERE fingerprint = :fingerprint")
    abstract suspend fun forgetReread(fingerprint: String)

    /** The book [fingerprint]'s [authors], in place of those it had. */
    protected suspend fun setAuthors(fingerprint: String, authors: List<Author>) {
        removeAuthors(fingerprint)
        addAuthors(
            authors.mapIndexed { i, author ->
                AuthorEntity(fingerprint, i, author.name, author.sortName)
            }
        )
    }

    @Query(
        "UPDATE books SET author = :author, seriesNumber = :seriesNumber " +
            "WHERE fingerprint = :fingerprint"
    )
    protected abstract suspend fun setDetails(
        fingerprint: String,
        author: String,
        seriesNumber: String,
    )

    @Query("DELETE FROM authors WHERE fingerprint = :fingerprint")
    protected abstract suspend fun removeAuthors(fingerprint: String)

    @Insert protected abstract suspend fun addAuthors(authors: List<AuthorEntity>)
}
