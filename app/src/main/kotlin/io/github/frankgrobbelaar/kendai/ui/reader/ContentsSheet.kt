package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.theme.Washi

/**
 * A book's contents, as on the design's reading-tools board: the book and a [detail] such as its
 * length, with what [action] has for the open tab beside them, then [tabs] of ways into it, each
 * shown by [content]. [beside] the page, as on the Tablet guide board, they're in a panel that
 * stays open, the tabs at its top with the action, as the bar over the page names the book;
 * TalkBack calls the panel [paneTitle], and a keyboard comes into it at the tabs.
 */
@Composable
internal fun ContentsSheet(
    title: String,
    detail: String,
    tabs: List<String>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    beside: Boolean = false,
    paneTitle: String = stringResource(R.string.reader_contents),
    action: @Composable (tab: Int) -> Unit = {},
    content: @Composable ColumnScope.(tab: Int) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val keyboardIn = remember { FocusRequester() }
    val sheet: @Composable ColumnScope.() -> Unit = {
        Row(
            modifier =
                if (beside) {
                    Modifier.fillMaxWidth()
                        .padding(top = 16.dp)
                        .ruleUnder()
                        .focusRequester(keyboardIn)
                        .focusGroup()
                } else {
                    Modifier.padding(start = 20.dp, end = 8.dp, top = 14.dp)
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (beside) ContentsTabs(tabs, tab, onSelect = { tab = it }, Modifier.weight(1f))
            else ContentsHeading(title, detail, Modifier.weight(1f).padding(end = 12.dp))
            action(tab)
        }
        if (!beside) {
            ContentsTabs(tabs, tab, { tab = it }, Modifier.padding(top = 14.dp).ruleUnder())
        }
        content(tab)
    }
    if (beside) {
        SidePanel(paneTitle, onClose = onDismiss, modifier = modifier, content = sheet)
        // The tabs take a keyboard's focus, not a touch's, which leaves the keys to the page.
        LaunchedEffect(keyboardIn) { keyboardIn.requestFocus() }
    } else {
        KendaiSheet(onDismiss = onDismiss, modifier = modifier, content = sheet)
    }
}

/** The book the contents are of, and a [detail] such as its length. */
@Composable
private fun ContentsHeading(title: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The sheet's tabs, with a seal rule under the one that's open; scrolled across, in a panel too
 * narrow for them all.
 */
@Composable
private fun ContentsTabs(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        tabs.forEachIndexed { index, label ->
            val open = index == selected
            val underline = if (open) colors.primary else Color.Transparent
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                fontWeight = FontWeight.SemiBold,
                color = if (open) colors.onSurface else colors.onSurfaceVariant,
                modifier =
                    Modifier.heightIn(min = 44.dp)
                        .selectable(selected = open, role = Role.Tab, onClick = { onSelect(index) })
                        .drawBehind {
                            val y = size.height - 1.dp.toPx()
                            drawLine(underline, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                        }
                        .padding(top = 12.dp),
            )
        }
    }
}

/** A reflowed book's contents, from the book itself, with the chapter you're in marked. */
@Composable
internal fun ContentsList(
    contents: List<ContentsItem>,
    whereabouts: Whereabouts,
    onGo: (ContentsItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (contents.isEmpty()) {
        NoContents(modifier)
        return
    }
    // Opens on the chapter you're in, with a couple before it.
    val list =
        rememberLazyListState(
            initialFirstVisibleItemIndex = ((whereabouts.contentsIndex ?: 0) - 2).coerceAtLeast(0)
        )
    LazyColumn(
        state = list,
        modifier = modifier,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
    ) {
        itemsIndexed(contents) { index, item ->
            ContentsRow(
                title = item.title,
                depth = item.depth,
                page = item.page,
                herePage = whereabouts.page.takeIf { index == whereabouts.contentsIndex },
                onClick = { onGo(item) },
            )
        }
    }
}

/** What the sheet says for a book that doesn't list its contents. */
@Composable
internal fun NoContents(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.reader_no_contents),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(20.dp),
    )
}

/**
 * A line of the contents and the page it starts on, counting from 1; the one you're in, on
 * [herePage], says so.
 */
@Composable
internal fun ContentsRow(
    title: String,
    depth: Int,
    page: Int,
    herePage: Int?,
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
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 48.dp)
                .drawBehind {
                    val y = size.height - width.toPx() / 2
                    drawLine(rule, Offset(0f, y), Offset(size.width, y), width.toPx())
                    if (herePage != null) {
                        drawLine(seal, Offset(0f, 0f), Offset(0f, size.height), 2.dp.toPx())
                    }
                }
                .padding(start = 12.dp + DEPTH_INDENT * depth, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (herePage != null) FontWeight.Bold else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (herePage != null) {
                Text(
                    text = stringResource(R.string.reader_you_are_here, herePage),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Text(
            text = page.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

private val DEPTH_INDENT = 16.dp
