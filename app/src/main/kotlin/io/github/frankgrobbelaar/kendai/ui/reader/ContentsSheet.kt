package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.theme.Washi

/**
 * The book's contents, as on the design's reading-tools board: from the book itself, with the
 * chapter you're in marked. Bookmarks and highlights join it with the reading tools.
 */
@Composable
internal fun ContentsSheet(
    title: String,
    contents: List<ContentsItem>,
    whereabouts: Whereabouts,
    onGo: (ContentsItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text =
                    pluralStringResource(
                        R.plurals.reader_pages,
                        whereabouts.pages,
                        whereabouts.pages,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Tab(stringResource(R.string.reader_contents), Modifier.padding(top = 14.dp))
        }
        if (contents.isEmpty()) {
            Text(
                text = stringResource(R.string.reader_no_contents),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(20.dp),
            )
        } else {
            // Opens on the chapter you're in, with a couple before it.
            val list =
                rememberLazyListState(
                    initialFirstVisibleItemIndex =
                        ((whereabouts.contentsIndex ?: 0) - 2).coerceAtLeast(0)
                )
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            ) {
                itemsIndexed(contents) { index, item ->
                    ContentsRow(
                        item = item,
                        here = if (index == whereabouts.contentsIndex) whereabouts else null,
                        onClick = { onGo(item) },
                    )
                }
            }
        }
    }
}

/** The sheet's one tab for now, with the seal rule under it that marks the current one. */
@Composable
private fun Tab(label: String, modifier: Modifier = Modifier) {
    val seal = MaterialTheme.colorScheme.primary
    Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        modifier =
            modifier
                .drawBehind {
                    val y = size.height - 1.dp.toPx()
                    drawLine(seal, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                }
                .padding(top = 8.dp, bottom = 10.dp),
    )
}

/** A chapter and the page it starts on; the one you're in says where in it you are. */
@Composable
private fun ContentsRow(
    item: ContentsItem,
    here: Whereabouts?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val seal = colors.primary
    val width = Washi.ruleWidth
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = 48.dp)
                .drawBehind {
                    val y = size.height - width.toPx() / 2
                    drawLine(rule, Offset(0f, y), Offset(size.width, y), width.toPx())
                    if (here != null) {
                        drawLine(seal, Offset(0f, 0f), Offset(0f, size.height), 2.dp.toPx())
                    }
                }
                .padding(start = 12.dp + DEPTH_INDENT * item.depth, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (here != null) FontWeight.Bold else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (here != null) {
                Text(
                    text = stringResource(R.string.reader_you_are_here, here.page),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Text(
            text = item.page.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

private val DEPTH_INDENT = 16.dp
