package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.BookCover
import io.github.frankgrobbelaar.kendai.ui.kit.BookRow
import io.github.frankgrobbelaar.kendai.ui.kit.BookTile
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.theme.Washi

/**
 * The open group's books that are [missing], after its others, as [layout] lays books out: each
 * dimmed, with the Missing badge, as on the design's board 10.5, and a tap asks what to do about it
 * ([onOpen]). They can't be chosen, as nothing can be done with their files.
 */
internal fun LazyGridScope.missingItems(
    missing: List<MissingBook>,
    layout: Layout,
    afterBooks: Boolean,
    onOpen: (MissingBook) -> Unit,
) {
    when (layout) {
        Layout.Covers -> {
            if (!afterBooks && missing.isNotEmpty()) {
                item(key = "missing-gap", span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(Modifier.height(14.dp))
                }
            }
            items(missing, key = { "missing/${it.book.fingerprint}" }) {
                MissingTile(it, onClick = { onOpen(it) }, Modifier.padding(bottom = 18.dp))
            }
        }
        Layout.List ->
            items(
                missing,
                key = { "missing/${it.book.fingerprint}" },
                span = { GridItemSpan(maxLineSpan) },
            ) {
                MissingRow(it, onClick = { onOpen(it) })
            }
    }
}

/**
 * A book missing in a list: its row dimmed, as on the design's board 10.5, but for the badge at its
 * end. The row keeps the badge's room, so a long title ends before it, while the badge itself is
 * drawn over the row, as the row's dimmed and it isn't.
 */
@Composable
private fun MissingRow(missing: MissingBook, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.missingClick(onClick)) {
        BookRow(
            missing.book,
            Modifier.dimmed(),
            trailing = { MissingBadge(Modifier.alpha(0f).clearAndSetSemantics {}) },
        )
        MissingBadge(Modifier.align(Alignment.CenterEnd))
    }
}

/** A book missing in a grid of covers: its tile dimmed, with the badge on its cover. */
@Composable
private fun MissingTile(missing: MissingBook, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.missingClick(onClick)) {
        BookTile(missing.book, Modifier.dimmed())
        MissingBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
}

/** A tap on a book missing, which asks what to do about it, as TalkBack says. */
@Composable
private fun Modifier.missingClick(onClick: () -> Unit): Modifier =
    clickable(
        onClickLabel = stringResource(R.string.missing_open),
        role = Role.Button,
        onClick = onClick,
    )

/**
 * Dimmed, as a book missing is on the design's board 10.5; not in e-ink, where a grey ghosts, and
 * the badge says it alone.
 */
@Composable private fun Modifier.dimmed(): Modifier = if (Washi.eink) this else alpha(DIMMED)

/** "Missing", in the seal on seal soft; in e-ink, ink on paper inside a rule. */
@Composable
private fun MissingBadge(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraSmall
    Text(
        text = stringResource(R.string.missing),
        style = MaterialTheme.typography.bodySmall,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = colors.primary,
        modifier =
            modifier
                .background(colors.primaryContainer, shape)
                .then(
                    if (Washi.eink) Modifier.border(Washi.ruleWidth, colors.outline, shape)
                    else Modifier
                )
                .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * The sheet of the book with [fingerprint] missing from the group open on [shelf], with what
 * [actions] does about it, saying how Find it went ([seeking]); it closes ([onClose]) once the
 * book's removed or found, or the sheet's dismissed.
 */
@Composable
internal fun MissingQuestion(
    fingerprint: String,
    shelf: GroupShelf,
    seeking: Seeking?,
    actions: MissingActions,
    onClose: () -> Unit,
) {
    MissingSheet(
        missing = shelf.missing.find { it.book.fingerprint == fingerprint },
        seeking = seeking?.takeIf { it.fingerprint == fingerprint },
        onFind = { actions.onFind(fingerprint) },
        onRemove = {
            onClose()
            actions.onRemove(fingerprint)
        },
        onDismiss = {
            actions.onForget()
            onClose()
        },
    )
}

/**
 * What to do about a book [missing], as on the design's board 10.5: where it was last seen, then
 * Find it, which looks through every folder of the library's for it ([onFind]), saying so as it
 * does and, once it's [seeking] done without finding it, that it isn't in the folders it could look
 * in, and those it couldn't; and Remove from library ([onRemove]), which stops showing it on this
 * device. A book found is no longer missing, and its sheet closes ([onDismiss]).
 */
@Composable
internal fun MissingSheet(
    missing: MissingBook?,
    seeking: Seeking?,
    onFind: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(missing == null) { if (missing == null) dismiss() }
    if (missing == null) return
    val colors = MaterialTheme.colorScheme
    val title = stringResource(R.string.missing_title, missing.book.title)
    KendaiSheet(onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth()
                .semantics { paneTitle = title }
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            MissingHeader(missing.book)
            Text(
                text = stringResource(R.string.missing_body, missing.book.title),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (missing.lastSeen.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.missing_last_seen, missing.lastSeen),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            val notFound = seeking?.outcome as? Sought.NotFound
            Column {
                // Always there, empty and of no height until there's something to say, as TalkBack
                // says what changes in a live region, not one that's just shown.
                Text(
                    text = notFound?.let { notFoundText(it.why) }.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier =
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            .then(
                                if (notFound == null) Modifier.height(0.dp)
                                else Modifier.padding(bottom = 14.dp)
                            ),
                )
                // Found, it's still looking until its group shows it found, closing the sheet.
                MissingButtons(looking = seeking != null && notFound == null, onFind, onRemove)
            }
        }
    }
}

/**
 * That Find it didn't find the book in the folders it looked in: all of them, or not those [why]
 * says it couldn't.
 */
@Composable
private fun notFoundText(why: LookFailed?): String =
    when (why) {
        null -> stringResource(R.string.missing_not_found)
        is LookFailed.Unfinished -> stringResource(R.string.missing_unfinished)
        is LookFailed.OutOfReach ->
            why.server?.let { stringResource(R.string.missing_out_of_reach_on, it) }
                ?: pluralStringResource(R.plurals.missing_out_of_reach, why.count, why.count)
    }

/** A book missing's dimmed cover, its title and line, then the badge, atop its sheet. */
@Composable
private fun MissingHeader(book: BookItem, modifier: Modifier = Modifier) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BookCover(book, Modifier.width(36.dp).height(54.dp).dimmed())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = book.meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        MissingBadge()
    }
}

/** Find it, which says it's [looking] while it is, and Remove from library. */
@Composable
private fun MissingButtons(
    looking: Boolean,
    onFind: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InkButton(
            text = stringResource(if (looking) R.string.missing_finding else R.string.missing_find),
            onClick = onFind,
            enabled = !looking,
            modifier = Modifier.fillMaxWidth(),
        )
        RuleButton(
            text = stringResource(R.string.missing_remove),
            onClick = onRemove,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** How faint a book missing is, as on the design's board 10.5. */
private const val DIMMED = 0.45f
