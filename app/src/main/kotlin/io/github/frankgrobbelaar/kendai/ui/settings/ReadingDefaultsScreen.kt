package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.Menu
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

@Composable
fun ReadingDefaultsRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReadingDefaultsViewModel = viewModel(factory = ReadingDefaultsViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ReadingDefaultsScreen(
        state = state,
        onBack = onBack,
        onScrolling = viewModel::setScrolling,
        onVolumeTurnsPages = viewModel::setVolumeTurnsPages,
        onScreenOn = viewModel::setScreenOn,
        modifier = modifier,
    )
}

/**
 * Settings › Reading defaults, as on the design's settings board: pages or scrolling for books and
 * PDFs, which a book can still change on its own; the volume keys turning pages; and the kinds of
 * book that keep the screen on. In e-ink mode every book turns pages, so there's no scrolling to
 * choose.
 */
@Composable
fun ReadingDefaultsScreen(
    state: ReadingDefaultsUiState,
    onBack: () -> Unit,
    onScrolling: (ReadingKind, Boolean) -> Unit,
    onVolumeTurnsPages: (Boolean) -> Unit,
    onScreenOn: (ReadingKind, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaults = state.defaults
    var choosingScreenOn by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.defaults_title),
            subtitle = stringResource(R.string.nav_settings),
            onBack = onBack,
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            if (!state.einkOn) {
                Overline(
                    stringResource(R.string.defaults_pages_or_scrolling),
                    Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp),
                )
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Comics turn a page at a time, so only books and PDFs have the choice.
                    for (kind in listOf(ReadingKind.Books, ReadingKind.Pdfs)) {
                        LayoutTile(
                            kind = nameOf(kind),
                            scroll = kind in defaults.scrolling,
                            onScroll = { onScrolling(kind, it) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Overline(
                stringResource(R.string.defaults_turning_pages),
                Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 2.dp),
            )
            SwitchSetting(
                label = stringResource(R.string.defaults_volume_keys),
                checked = defaults.volumeTurnsPages,
                onChange = onVolumeTurnsPages,
            )
            LinkSetting(
                label = stringResource(R.string.defaults_screen_on),
                value = screenOnOf(defaults.screenOn),
                onClick = { choosingScreenOn = true },
            )
        }
    }
    if (choosingScreenOn) {
        ScreenOnSheet(
            screenOn = defaults.screenOn,
            onScreenOn = onScreenOn,
            onDismiss = { choosingScreenOn = false },
        )
    }
}

/**
 * A kind of book's tile, as on the design's Reading defaults board: the kind, and pages or
 * scrolling, which a menu under it changes.
 */
@Composable
private fun LayoutTile(
    kind: String,
    scroll: Boolean,
    onScroll: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(WashiCorners.Button)
                    .background(colors.surfaceContainer)
                    .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button)
                    .clickable(role = Role.DropdownList) { open = true }
                    .padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = kind,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = colors.onSurfaceVariant,
                )
                Text(
                    text =
                        stringResource(
                            if (scroll) R.string.reader_scrolling else R.string.reader_pages_layout
                        ),
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                    fontWeight = FontWeight.Bold,
                )
            }
            Icon(
                KendaiIcons.Dropdown,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        Menu(expanded = open, onDismissRequest = { open = false }) {
            for (scrolls in listOf(false, true)) {
                LayoutChoice(
                    scroll = scrolls,
                    chosen = scrolls == scroll,
                    onClick = {
                        open = false
                        onScroll(scrolls)
                    },
                )
            }
        }
    }
}

/** Pages or scrolling in a tile's menu, ticked if it's the one [chosen]. */
@Composable
private fun LayoutChoice(scroll: Boolean, chosen: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(
                stringResource(
                    if (scroll) R.string.reader_scrolling else R.string.reader_pages_layout
                )
            )
        },
        onClick = onClick,
        trailingIcon = {
            if (chosen) {
                Icon(KendaiIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        },
        modifier = Modifier.semantics { selected = chosen },
    )
}

/** A switch for each kind of book, to keep the screen on while one is open. */
@Composable
private fun ScreenOnSheet(
    screenOn: Set<ReadingKind>,
    onScreenOn: (ReadingKind, Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 24.dp)) {
            Column(
                Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.defaults_screen_on),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.defaults_screen_on_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (kind in ReadingKind.entries) {
                SwitchSetting(
                    label = nameOf(kind),
                    checked = kind in screenOn,
                    onChange = { onScreenOn(kind, it) },
                )
            }
        }
    }
}

/** "Off", "PDFs only", or the kinds that keep the screen on: "Books · Comics". */
@Composable
private fun screenOnOf(kinds: Set<ReadingKind>): String {
    val names = ReadingKind.entries.filter { it in kinds }.map { nameOf(it) }
    return when (names.size) {
        0 -> stringResource(R.string.defaults_screen_on_off)
        1 -> stringResource(R.string.defaults_screen_on_only, names.single())
        else -> names.joinToString(" · ")
    }
}

@Composable
private fun nameOf(kind: ReadingKind): String =
    stringResource(
        when (kind) {
            ReadingKind.Books -> R.string.defaults_books
            ReadingKind.Comics -> R.string.defaults_comics
            ReadingKind.Guides -> R.string.defaults_guides
            ReadingKind.Pdfs -> R.string.defaults_pdfs
        }
    )
