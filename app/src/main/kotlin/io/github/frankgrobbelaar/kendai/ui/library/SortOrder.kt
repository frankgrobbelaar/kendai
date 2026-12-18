package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.alphabetical

/**
 * These books as [choice] arranges them: in its order, without those finished while it hides them.
 */
internal fun List<BookItem>.arranged(choice: SortAndView): List<BookItem> {
    val shown = if (choice.finished) this else filterNot { it.status == ReadingStatus.Finished }
    return shown.sortedWith(orderOf(choice.sort))
}

/**
 * The order [sort] puts books in, those alike by title, then by file. Titles and authors are in the
 * order people look them up ([alphabetical]).
 */
internal fun orderOf(sort: SortBy): Comparator<BookItem> {
    val names = alphabetical()
    val byTitle = compareBy<BookItem, String>(names) { it.title }.thenBy { it.path }
    val first: Comparator<BookItem>? =
        when (sort) {
            SortBy.SeriesOrder -> compareBy { SeriesPlace.of(it.seriesNumber) }
            // When it was read: on Continue reading's page, read or marked. Those never read go
            // last.
            SortBy.LastRead -> compareByDescending { it.lastRead }
            SortBy.Title -> null
            // By the names authors are sorted by, those without one last.
            SortBy.Author ->
                compareBy<BookItem> { it.authorKey.isBlank() }.thenBy(names) { it.authorKey }
            SortBy.Added -> compareByDescending { it.addedAt }
            SortBy.Progress -> compareByDescending(::readOf)
        }
    return first?.then(byTitle) ?: byTitle
}

/** How much of [book] is read, as the progress order counts it: a book finished is read whole. */
private fun readOf(book: BookItem): Float =
    when (book.status) {
        ReadingStatus.Finished -> 1f
        ReadingStatus.Reading -> book.progress?.fraction ?: 0f
        ReadingStatus.New -> 0f
    }
