package io.github.frankgrobbelaar.kendai.ui.details

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.cleanup.CoverSource
import io.github.frankgrobbelaar.kendai.cleanup.DetailsOffer
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.cleanup.NewDetails
import io.github.frankgrobbelaar.kendai.cleanup.NewSeries
import io.github.frankgrobbelaar.kendai.cleanup.SeriesNumbers
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.About
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.library.authorLineOf
import io.github.frankgrobbelaar.kendai.library.authorSeparatorOf
import io.github.frankgrobbelaar.kendai.library.authorsOfLine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One of the books being edited: as its file has it ([own]), at the file it was chosen by, with
 * every one of its [authors] the file names, and as it's been [edit]ed in kendai so far, if it has,
 * with the picture its cover in kendai was [picked] as, kept to be written into its file, if it
 * was.
 */
@Immutable
data class EditedBook(
    val own: ShelvedBook,
    val edit: EditEntity? = null,
    val authors: List<String> = listOfNotNull(own.book.author.ifBlank { null }),
    val picked: String? = null,
) {
    val fingerprint: String
        get() = own.book.fingerprint

    val path: String
        get() = own.path

    val format: BookFormat
        get() = own.book.format

    val title: String
        get() = edit?.title ?: own.book.title

    /** Its authors, all of them, as an edit names them ([EditEntity.author]). */
    val author: String
        get() = edit?.author ?: ownAuthors

    /** Its file's own authors, as an edit names them. */
    val ownAuthors: String
        get() = authorLineOf(authors)

    val series: String
        get() = edit?.series ?: own.book.series

    val number: String
        get() = edit?.seriesNumber ?: own.book.seriesNumber

    val kind: BookKind
        get() = edit?.kind ?: own.book.kind

    /**
     * What kendai can write into its file, if it can: one on the device, in a format with room for
     * details.
     */
    val offer: DetailsOffer?
        get() = DetailsOffer.of(format).takeIf { serverIdOf(path) == null }
}

/** The cover the form gives one book. */
@Serializable
sealed interface CoverPick {
    /** As it is: the one kept in kendai for it, if it has one, or else its own. */
    @Serializable @SerialName("keep") data object Keep : CoverPick

    /** Its own, as its file has it, letting the one kept in kendai go. */
    @Serializable @SerialName("own") data object Own : CoverPick

    /** One of its pages, by its [index] among them, from 0. */
    @Serializable @SerialName("page") data class Page(val index: Int) : CoverPick

    /** A picture from the device, a JPEG or a PNG, kept in [file] until it's saved. */
    @Serializable @SerialName("picture") data class Picture(val file: String) : CoverPick
}

/**
 * The form's fields, as they start or as they're typed: kept as typed through kendai being closed
 * behind its back. A field is changed only if what's typed differs from how it started; emptied, it
 * goes back to the file's own. With several books, a field they differ in starts empty and stays as
 * each has it unless something's typed.
 */
@Immutable
@Serializable
data class EditFields(
    val title: String = "",
    val author: String = "",
    val series: String = "",
    val number: String = "",
    /** A language, as a BCP 47 tag. */
    val language: String = "",
    /** The kind, or null for each book's own, as several books may differ. */
    val kind: BookKind? = null,
    val description: String = "",
    /** Whether a series given to several books numbers them in [order], from 1. */
    val numbered: Boolean = false,
    /** The books, by their fingerprints, in the order a series numbers them. */
    val order: List<String> = emptyList(),
    val cover: CoverPick = CoverPick.Keep,
    /** Whether the details are written into the files that can take them, too. */
    val write: Boolean = false,
) {
    companion object {
        /**
         * The fields as they start for [books]: one book's, as it's edited so far, its description
         * and language as its file says ([about]) unless they're edited; or what several share,
         * else nothing.
         */
        fun of(books: List<EditedBook>, about: About?): EditFields {
            val one = books.singleOrNull()
            fun shared(value: (EditedBook) -> String) =
                books.map(value).distinct().singleOrNull().orEmpty()
            return EditFields(
                title = one?.title.orEmpty(),
                author = shared { it.author },
                series = shared { it.series },
                number = one?.number.orEmpty(),
                language =
                    if (one == null) shared { it.edit?.language.orEmpty() }
                    else one.edit?.language ?: about?.language.orEmpty(),
                kind = books.map { it.kind }.distinct().singleOrNull(),
                description = one?.let { it.edit?.description ?: about?.description }.orEmpty(),
                order = books.map { it.fingerprint },
            )
        }
    }
}

/** How one of the form's fields changes the books: to [To.value], or back to their files' own. */
sealed interface Change {
    data object Own : Change

    data class To(val value: String) : Change
}

/**
 * The form for the details of [books]: its fields as they [start]ed and as they're [typed] now. For
 * one book, the description and language its file has ([about]), once they're read.
 */
@Immutable
data class EditForm(
    val books: List<EditedBook>,
    val start: EditFields,
    val typed: EditFields = start,
    val about: About? = null,
) {
    /** Whether it's one book's, with the fields only one book can have. */
    val one: Boolean
        get() = books.size == 1

    val title: Change?
        get() = changeOf(start.title, typed.title).takeIf { one }

    /** The authors typed, all of them, parted by commas: one name is one author. */
    val author: Change?
        get() = changeOf(start.author, typed.author, tidy = ::tidyAuthors)

    val series: Change?
        get() = changeOf(start.series, typed.series)

    /** The number typed for one book. */
    val number: Change?
        get() = changeOf(start.number, typed.number).takeIf { one }

    val language: Change?
        get() = changeOf(start.language, typed.language)

    val description: Change?
        get() = changeOf(start.description, typed.description, tidy = String::trim).takeIf { one }

    /** The kind chosen for every book, if one's chosen that some book isn't. */
    val kind: BookKind?
        get() = typed.kind?.takeIf { it != start.kind }

    /** Whether several books can be numbered in their series: they're given one, or share it. */
    val numbering: Boolean
        get() = !one && typed.series.isNotBlank()

    /** Whether several books are numbered in their series, in the order shown. */
    val numbered: Boolean
        get() = numbering && typed.numbered

    /** The books, in the order their series numbers them, sorted once for each form. */
    val ordered: List<EditedBook> by lazy {
        val at = typed.order.withIndex().associate { (i, fingerprint) -> fingerprint to i }
        books.sortedBy { at[it.fingerprint] ?: Int.MAX_VALUE }
    }

    /**
     * Whether saving changes anything: a field, or, with writing into the files on, a file, as one
     * book's details may be edited in kendai already. Worked out once for each form.
     */
    val changed: Boolean by lazy {
        listOf(title, author, series, number, language, description).any { it != null } ||
            kind != null ||
            numbered ||
            typed.cover != CoverPick.Keep ||
            typed.write && written().isNotEmpty()
    }

    /** Whether one book's cover can be one of its pages: a PDF's or a comic's on the device. */
    val pagesOffered: Boolean
        get() {
            val book = books.singleOrNull() ?: return false
            return serverIdOf(book.path) == null &&
                (book.format == BookFormat.Pdf || book.format.kind == BookKind.Comic)
        }

    /** The books whose files the details can be written into. */
    val writable: List<EditedBook> by lazy { books.filter { it.offer != null } }

    /**
     * Each book's edits once the form's saved, with [cover], the name of a new cover kept for one
     * book, if one was picked. A field changed changes every book: to what's typed, or, emptied,
     * back to its file's own, but a series, which is taken away with its number; one typed as its
     * file has it needs no edit.
     */
    fun editsAfter(cover: String? = null): List<EditEntity> {
        val numbers = numbersOf()
        return books.map { book ->
            val own = book.own.book
            val edit = book.edit ?: EditEntity(book.fingerprint)
            val taken = edit.series.after(series, own.series, removes = true)
            edit.copy(
                title = edit.title.after(title, own.title),
                author = edit.author.after(author, book.ownAuthors),
                series = taken,
                // A series taken away takes its number with it.
                seriesNumber =
                    if (taken == "") "".takeIf { own.seriesNumber.isNotEmpty() }
                    else
                        edit.seriesNumber.after(
                            numbers[book.fingerprint]?.let { Change.To(it) } ?: number,
                            own.seriesNumber,
                        ),
                language = edit.language.after(language, own = fileOwn { it.language }),
                kind = if (kind == null) edit.kind else kind.takeIf { it != own.kind },
                description = edit.description.after(description, own = fileOwn { it.description }),
                cover =
                    when (typed.cover) {
                        CoverPick.Keep -> edit.cover
                        CoverPick.Own -> null
                        is CoverPick.Page,
                        is CoverPick.Picture -> cover ?: edit.cover
                    },
            )
        }
    }

    /**
     * What's written into each of the [writable] books' files, by fingerprint, for those whose
     * files it changes: the title, authors, series and number each will show once it's saved, where
     * they differ from what its file says, as far as the format has room for them and takes the
     * number, and a new cover, a picture for an EPUB or an FB2 and a page for a comic. Language,
     * kind and description stay in kendai.
     */
    fun written(): Map<String, NewDetails> {
        val after = editsAfter().associateBy { it.fingerprint }
        return writable
            .mapNotNull { book ->
                val offer = book.offer ?: return@mapNotNull null
                val own = book.own.book
                val edit = after.getValue(book.fingerprint)
                val authors =
                    edit.author
                        ?.let { line -> authorsOfLine(line).map { it.name } }
                        ?.takeIf { it != book.authors }
                val separator = authorSeparatorOf(book.format)
                val details =
                    NewDetails(
                        title = edit.title?.takeIf { it != own.title },
                        // A comic's or a PDF's line names them all, parted its way; an EPUB's or
                        // an FB2's first author is the one kendai shows, and the rest are others.
                        author =
                            authors?.let {
                                if (separator == null) it.firstOrNull().orEmpty()
                                else it.joinToString("$separator ")
                            },
                        series = if (offer.series) seriesOf(offer, edit, own) else null,
                        cover = coverFor(book, offer),
                        others = authors?.takeIf { separator == null }?.drop(1),
                    )
                (book.fingerprint to details).takeUnless { details.none }
            }
            .toMap()
    }

    /**
     * The series to write into a file with [offer], as [edit] has it where it differs from the
     * file's [own]: its name, and its number, if the format takes it.
     */
    private fun seriesOf(offer: DetailsOffer, edit: EditEntity, own: BookEntity): NewSeries? {
        // A series taken away stays in kendai: a file's can't be emptied, nor its number written.
        if (edit.series == "") return null
        val name = edit.series?.takeIf { it.isNotEmpty() && it != own.series }
        val number =
            edit.seriesNumber
                ?.takeIf { it != own.seriesNumber && offer.numbers.allow(it) }
                ?.let { if (offer.numbers == SeriesNumbers.Decimal) it.replace(',', '.') else it }
        return NewSeries(name, number).takeUnless { name == null && number == null }
    }

    /**
     * The cover to write into [book]'s file with [offer]: one picked now, as the format takes it,
     * or else the picture its cover in kendai was picked as, written with the rest at last.
     */
    private fun coverFor(book: EditedBook, offer: DetailsOffer): NewCover? =
        when (val cover = typed.cover) {
            is CoverPick.Page ->
                NewCover.Page(cover.index).takeIf { offer.cover == CoverSource.Page }
            is CoverPick.Picture ->
                NewCover.Picture(cover.file).takeIf { offer.cover == CoverSource.Picture }
            CoverPick.Keep ->
                book.picked?.let(NewCover::Picture)?.takeIf { offer.cover == CoverSource.Picture }
            CoverPick.Own -> null
        }

    /** What one book's file says, as [about] has it, read; nothing for several books. */
    private fun fileOwn(value: (About) -> String): String =
        about?.takeIf { one }?.let(value).orEmpty()

    /** Each book's number in its series as it's numbered, by fingerprint, if they're numbered. */
    private fun numbersOf(): Map<String, String> =
        if (!numbered) emptyMap()
        else ordered.withIndex().associate { (i, book) -> book.fingerprint to "${i + 1}" }
}

/** How a field typed as [typed] changes, having started as [started]; null if it doesn't. */
private fun changeOf(
    started: String,
    typed: String,
    tidy: (String) -> String = ::tidyField,
): Change? {
    val now = tidy(typed)
    return when {
        now == tidy(started) -> null
        now.isEmpty() -> Change.Own
        else -> Change.To(now)
    }
}

/** A field's value as it's kept: trimmed, with each run of spaces in it one space. */
private fun tidyField(value: String): String = value.trim().replace(SPACES, " ")

/** Authors typed as they're kept: each name tidied, and named once, parted by commas. */
private fun tidyAuthors(value: String): String = authorLineOf(authorsOfLine(value).map { it.name })

private val SPACES = Regex("\\s+")

/**
 * An edited field's value after [change]: as it was, if it isn't changed; the file's own, null, if
 * it goes back to it; or what's typed, unless that's the file's [own] anyway.
 */
private fun String?.after(change: Change?, own: String, removes: Boolean = false): String? =
    when (change) {
        null -> this
        // A field that [removes] what the file has, as a series, is kept empty, as an edit, in its
        // place.
        Change.Own -> "".takeIf { removes && own.isNotEmpty() }
        is Change.To -> change.value.takeIf { it != own }
    }
