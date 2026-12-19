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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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

/** A book missing in a list: its row dimmed, as on the design's board 10.5, then the badge. */
@Composable
private fun MissingRow(missing: MissingBook, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.clickable(role = Role.Button, onClick = onClick)) {
        BookRow(missing.book, Modifier.dimmed())
        MissingBadge(Modifier.align(Alignment.CenterEnd))
    }
}

/** A book missing in a grid of covers: its tile dimmed, with the badge on its cover. */
@Composable
private fun MissingTile(missing: MissingBook, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.clickable(role = Role.Button, onClick = onClick)) {
        BookTile(missing.book, Modifier.dimmed())
        MissingBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
}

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
 * does and, with the book still missing once it's [seeking] done, that it isn't there; and Remove
 * from library ([onRemove]), which takes it out of its groups. A book found is no longer missing,
 * and its sheet closes ([onDismiss]).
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
            if (seeking?.done == true) {
                Text(
                    text = stringResource(R.string.missing_not_found),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            MissingButtons(looking = seeking != null && !seeking.done, onFind, onRemove)
        }
    }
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
