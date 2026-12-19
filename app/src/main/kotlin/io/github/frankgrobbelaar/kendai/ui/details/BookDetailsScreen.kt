package io.github.frankgrobbelaar.kendai.ui.details

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.kit.BookCover
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.ProgressLine
import io.github.frankgrobbelaar.kendai.ui.kit.dayOf
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel

/**
 * Details for the book [page] names, as on the design's Details board, with Edit details in its bar
 * ([onEdit]), the reader a button away ([onRead]), and each of its files a tap from its folder
 * ([onShowInFolder]).
 */
@Composable
internal fun BookDetailsRoute(
    page: BookDetailsPage,
    onRead: (BookItem) -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    onShowInFolder: (path: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BookDetailsViewModel = viewModel(factory = BookDetailsViewModel.factory(page)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    BookDetailsScreen(state, onRead, onEdit, onBack, modifier, onShowInFolder)
}

/**
 * One book's details: its cover, title and author, and the button that opens it; then its series,
 * format, pages, where each of its files is, each a link to its folder ([onShowInFolder]), when it
 * was added and last read, how far it's read, its groups, kind and language, as rows; and its
 * description. A book that's left the library says so.
 */
@Composable
fun BookDetailsScreen(
    state: BookDetailsUiState,
    onRead: (BookItem) -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onShowInFolder: (path: String) -> Unit = {},
) {
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.details_heading),
            onBack = onBack,
            actions = {
                if (state.shown != null) {
                    IconButton(onClick = onEdit) {
                        Icon(
                            KendaiIcons.Rename,
                            contentDescription = stringResource(R.string.action_edit_details),
                        )
                    }
                }
            },
        )
        val shown = state.shown
        when {
            shown != null -> Shown(shown, onRead, onShowInFolder, Modifier.weight(1f))
            state.gone ->
                EmptyState(
                    icon = KendaiIcons.Library,
                    title = stringResource(R.string.details_gone_title),
                    body = stringResource(R.string.details_gone_body),
                )
        }
    }
}

@Composable
private fun Shown(
    shown: ShownDetails,
    onRead: (BookItem) -> Unit,
    onShowInFolder: (path: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val book = shown.book
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)
    ) {
        Heading(book, onRead)
        Spacer(Modifier.height(18.dp))
        Rows(shown, onShowInFolder)
        if (shown.description.isNotBlank()) {
            Overline(
                text = stringResource(R.string.details_description),
                modifier = Modifier.padding(top = 22.dp, bottom = 8.dp),
            )
            Text(text = shown.description, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** The cover, title and author, and the button that opens the book where it was left. */
@Composable
private fun Heading(book: BookItem, onRead: (BookItem) -> Unit, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        BookCover(book, Modifier.size(width = 112.dp, height = 168.dp))
        Column(
            Modifier.weight(1f).heightIn(min = 168.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            if (book.author.isNotBlank()) {
                Text(
                    text = book.author,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.weight(1f))
            InkButton(
                text =
                    stringResource(
                        if (book.progress != null) R.string.details_continue
                        else R.string.details_read
                    ),
                onClick = { onRead(book) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

/**
 * The rows of what's known of the book, each left out when there's nothing to say; where its files
 * are, each a link to its folder ([onShowInFolder]).
 */
@Composable
private fun Rows(shown: ShownDetails, onShowInFolder: (path: String) -> Unit) {
    val book = shown.book
    val context = LocalContext.current
    if (shown.series.isNotBlank()) {
        val series =
            if (shown.seriesNumber.isBlank()) shown.series
            else stringResource(R.string.details_dot, shown.series, shown.seriesNumber)
        DetailRow(stringResource(R.string.details_series), series)
    }
    DetailRow(
        stringResource(R.string.details_format),
        stringResource(R.string.details_dot, book.format.label, sizeLabel(book.size)),
    )
    shown.pages?.let { pages ->
        DetailRow(
            stringResource(R.string.details_pages),
            if (pages.exact) pages.count.toString()
            else stringResource(R.string.details_pages_about, pages.count),
        )
    }
    if (shown.copies.isNotEmpty()) WhereRow(shown.copies, onShowInFolder)
    DetailRow(
        stringResource(R.string.details_added),
        DateUtils.formatDateTime(context, book.addedAt, DATE),
    )
    // A place or mark is stamped ahead of this device's clock when a clock was far ahead, or it was
    // read on from one that was, but it wasn't read in days to come.
    val now = System.currentTimeMillis()
    DetailRow(
        stringResource(R.string.details_last_read),
        if (book.lastRead > 0)
            dayOf(minOf(book.lastRead, now), now).replaceFirstChar { it.uppercase() }
        else stringResource(R.string.details_never),
    )
    book.progress?.let { progress ->
        DetailRow(
            stringResource(R.string.details_progress),
            stringResource(R.string.details_percent, progress.percent),
        ) {
            ProgressLine(
                fraction = progress.fraction,
                track = MaterialTheme.colorScheme.outlineVariant,
                fill = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
    if (shown.groups.isNotEmpty()) {
        DetailRow(stringResource(R.string.details_groups), shown.groups.joinToString(" · "))
    }
    DetailRow(stringResource(R.string.details_kind), stringResource(kindLabel(shown.kind)))
    if (shown.language.isNotBlank()) {
        DetailRow(stringResource(R.string.details_language), languageName(shown.language))
    }
}

/**
 * One row of the details: its [label] on the left, in the second ink, and its [value], with what
 * else it shows [under] it, over a hairline. TalkBack reads the two together.
 */
@Composable
private fun DetailRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    under: @Composable () -> Unit = {},
) =
    Row(
        modifier.fillMaxWidth().ruleUnder().padding(vertical = 11.dp).semantics(
            mergeDescendants = true
        ) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(LABEL_WIDTH),
        )
        Column(Modifier.weight(1f)) {
            Text(text = value, style = MaterialTheme.typography.bodyMedium)
            under()
        }
    }

/**
 * Where each of the book's files is, as "NAS › Books › Holmes", each a link in the seal's colour
 * that shows the file in its folder in the library ([onShowInFolder]).
 */
@Composable
private fun WhereRow(
    copies: List<CopyPlace>,
    onShowInFolder: (path: String) -> Unit,
    modifier: Modifier = Modifier,
) =
    Row(
        modifier.fillMaxWidth().ruleUnder().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.details_where),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(LABEL_WIDTH).padding(vertical = 9.dp),
        )
        Column(Modifier.weight(1f)) {
            val device = stringResource(R.string.library_device)
            val show = stringResource(R.string.action_show_in_folder)
            copies.forEach { copy ->
                Text(
                    text = (listOf(copy.server ?: device) + copy.folders).joinToString(" › "),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(onClickLabel = show, role = Role.Button) {
                                onShowInFolder(copy.path)
                            }
                            .wrapContentHeight(Alignment.CenterVertically),
                )
            }
        }
    }

/** A book's kind, as one book is called: "Comic". */
internal fun kindLabel(kind: BookKind): Int =
    when (kind) {
        BookKind.Book -> R.string.book_kind_book
        BookKind.Comic -> R.string.book_kind_comic
        BookKind.Guide -> R.string.book_kind_guide
        BookKind.Document -> R.string.book_kind_document
    }

private val LABEL_WIDTH = 80.dp

/** "12 Nov 2026": a day, its month short, and its year. */
private const val DATE =
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH
