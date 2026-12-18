package io.github.frankgrobbelaar.kendai.ui.library

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.ui.kit.BookRow
import io.github.frankgrobbelaar.kendai.ui.kit.BookTile
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.bookCountLabel
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlin.math.roundToInt

/**
 * The search's bar, as on the design's search board: Back, then the field what's [typed] goes in,
 * which comes with the keyboard up while it's empty and has Clear once it isn't. The words are
 * searched for as they're typed ([onType]). The keyboard comes up as the search opens, as the
 * field's tapped and with Clear; a filter's or Sort and view's sheet takes the field's focus away
 * first, so closing it doesn't bring the keyboard back.
 */
@Composable
internal fun SearchBar(
    typed: String,
    onType: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val text = rememberTextFieldState(typed)
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var keyboardOnFocus by rememberKeyboardOnFocus(typed)
    val type by rememberUpdatedState(onType)
    LaunchedEffect(text) { snapshotFlow { text.text.toString() }.collect { type(it) } }
    LaunchedEffect(focus) { focus.requestFocus() }
    val label = stringResource(R.string.library_search_field)
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onClose) {
            Icon(KendaiIcons.Back, contentDescription = stringResource(R.string.back))
        }
        BasicTextField(
            state = text,
            // Words enough for any search, and few enough to keep in the saved state.
            inputTransformation = InputTransformation.maxLengthTrim(MOST_TYPED),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions =
                KeyboardOptions(
                    imeAction = ImeAction.Search,
                    showKeyboardOnFocus = keyboardOnFocus,
                ),
            // The books are found as the words are typed: the key only puts the keyboard away.
            onKeyboardAction = { keyboard?.hide() },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier =
                Modifier.weight(1f)
                    .focusRequester(focus)
                    .background(colors.surfaceContainer, WashiCorners.Button)
                    .border(Washi.ruleWidth, colors.primary, WashiCorners.Button)
                    .semantics { contentDescription = label },
            decorator = { field ->
                Row(
                    Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { field() }
                    if (text.text.isNotEmpty()) {
                        ClearButton {
                            text.clearText()
                            keyboardOnFocus = true
                            focus.requestFocus()
                            keyboard?.show()
                        }
                    }
                }
            },
        )
    }
}

/**
 * Whether the keyboard comes up with the search's field: while it's empty, and again as the screen
 * turns if it was up. Back from a book to what was found shows the books, until the field is
 * touched or cleared, so only a turn keeps whether the keyboard was up.
 */
@Composable
private fun rememberKeyboardOnFocus(typed: String): MutableState<Boolean> {
    val activity = LocalActivity.current
    // Read as it moves, not in composition, which its motion would recompose at each step.
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    // Kept as the keyboard moves, in a holder nothing reads in composition: a turn saves after the
    // screen's paused, when its insets may already be gone.
    val up = remember { BooleanArray(1) }
    LaunchedEffect(keyboard, density) {
        snapshotFlow { keyboard.getBottom(density) > 0 }.collect { up[0] = it }
    }
    return rememberSaveable(
        stateSaver =
            Saver<Boolean, Boolean>(
                save = { up[0] && activity?.isChangingConfigurations == true },
                restore = { it },
            )
    ) {
        mutableStateOf(typed.isEmpty())
    }
}

/** The most characters the search's field takes. */
private const val MOST_TYPED = 100

/** Clears what's typed in the search's field. */
@Composable
private fun ClearButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            KendaiIcons.Close,
            contentDescription = stringResource(R.string.library_search_clear),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * What the search found, as on the design's search board: its filters, set as [onFilter] says, then
 * how many books match, and how they're sorted, which opens their Sort and view ([onSortAndView]),
 * over their rows or covers, each tapped as [taps] says; or, before anything's typed or a filter's
 * set, and when nothing matches, an empty state. TalkBack says each as it changes, politely, after
 * what's typed.
 */
@Composable
internal fun SearchResults(
    state: LibraryUiState,
    search: SearchShelf,
    taps: BookTaps,
    onSortAndView: () -> Unit,
    onFilter: (SearchFilters) -> Unit,
    modifier: Modifier = Modifier,
) {
    val showing = showingOf(search)
    val said = saidOf(showing, search)
    // The library isn't laid out above the keyboard, which comes up over its bar too: as much of
    // the search as it covers is kept clear, so what it found and its empty states stay in sight.
    // Read as it's laid out, not in composition, which the keyboard's motion would recompose at
    // each step.
    var below by remember { mutableIntStateOf(0) }
    val keyboard = WindowInsets.ime
    Column(
        modifier
            .fillMaxSize()
            .onPlaced {
                below = it.findRootCoordinates().size.height - it.boundsInRoot().bottom.roundToInt()
            }
            .layout { measurable, constraints ->
                val covered = (keyboard.getBottom(this) - below).coerceAtLeast(0)
                val placeable = measurable.measure(constraints.offset(vertical = -covered))
                layout(
                    constraints.constrainWidth(placeable.width),
                    constraints.constrainHeight(placeable.height + covered),
                ) {
                    placeable.place(0, 0)
                }
            }
    ) {
        FilterRow(search, state.places, onFilter)
        Row(
            Modifier.fillMaxWidth().then(if (showing.fills) Modifier.weight(1f) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // One node says them all, so TalkBack hears each change, as it doesn't hear a node
            // come.
            Box(
                Modifier.weight(1f).clearAndSetSemantics {
                    contentDescription = said
                    liveRegion = LiveRegionMode.Polite
                }
            ) {
                when (showing) {
                    Showing.Start ->
                        EmptyState(
                            icon = KendaiIcons.Search,
                            title = stringResource(R.string.library_search_start_title),
                            body = stringResource(R.string.library_search_start_body),
                        )
                    Showing.None -> NoneState(search)
                    Showing.Books -> MatchLine(search)
                    Showing.Finding -> Unit
                }
            }
            if (showing == Showing.Books) SortLink(state.sortAndView.sort, onSortAndView)
        }
        if (showing == Showing.Books) {
            // The same set while the same books are chosen, as a look's progress makes a new state.
            val selected = remember(state.selected) { state.selected }
            FoundBooks(selected, state.sortAndView.layout, search, taps, Modifier.weight(1f))
        }
    }
}

/** How the books found are sorted, "Sorted by title ▾", which opens their Sort and view. */
@Composable
private fun SortLink(sort: SortBy, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    Row(
        modifier =
            modifier
                .padding(end = 12.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.sort_and_view),
                ) {
                    // The field lets go first, so the sheet doesn't bring its keyboard back.
                    focus.clearFocus()
                    onClick()
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = sortedBy(sort),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Icon(
            KendaiIcons.Dropdown,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
    }
}

/**
 * The books [search] found, laid out as [layout] says, tapped as [taps] says, those in [selected]
 * chosen. They're what it takes of the library's state, so it's laid out again only as they change,
 * not as the rest of the state does.
 */
@Composable
private fun FoundBooks(
    selected: Set<String>,
    layout: Layout,
    search: SearchShelf,
    taps: BookTaps,
    modifier: Modifier = Modifier,
) {
    val select = stringResource(R.string.select)
    val tapsOn = { book: BookItem ->
        Modifier.taps(taps, book, selectionOf(selected, book), select)
    }
    // Other words, or other filters, start at the top.
    val grid =
        rememberSaveable(search.words, search.filters, saver = LazyGridState.Saver) {
            LazyGridState()
        }
    BookGrid(modifier, sortedBy = search.sortedBy, state = grid) {
        bookItems(
            books = search.books,
            layout = layout,
            cover = { BookTile(it, tapsOn(it), selectionOf(selected, it)) },
            row = { BookRow(it, tapsOn(it), selectionOf(selected, it)) },
        )
    }
}

/** What the search shows under its bar, which [fills] the room left or sits over the books. */
private enum class Showing(val fills: Boolean) {
    /** Nothing's typed yet. */
    Start(fills = true),
    /** Nothing matches. */
    None(fills = true),
    Books(fills = false),
    /** The books for what's typed are still being found. */
    Finding(fills = false),
}

/**
 * What TalkBack says of what [search] shows: its [showing] as the screen says it, but how many
 * match alone, and that none do without the words, so a change says only what changed.
 */
@Composable
private fun saidOf(showing: Showing, search: SearchShelf): String =
    when (showing) {
        Showing.Start ->
            stringResource(R.string.library_search_start_title) +
                ". " +
                stringResource(R.string.library_search_start_body)
        // Said once as nothing matches, not again for each word typed after.
        Showing.None -> stringResource(R.string.library_search_none) + ". " + noneBodyOf(search)
        Showing.Books -> matchesOf(search)
        Showing.Finding -> ""
    }

/**
 * What [search] shows under its bar: what it found, or that nothing matches; or, until words are
 * typed or a filter's set, the start; or nothing yet, while what's asked for is being found.
 */
private fun showingOf(search: SearchShelf): Showing =
    when {
        search.words == null ->
            if (search.typed.isBlank() && !search.filters.set) Showing.Start else Showing.Finding
        !search.looked -> Showing.Start
        search.books.isEmpty() -> Showing.None
        else -> Showing.Books
    }

/** That no books match [search]'s words, or its filters with none typed, and what to try. */
@Composable
private fun NoneState(search: SearchShelf, modifier: Modifier = Modifier) {
    val words = search.words
    EmptyState(
        icon = KendaiIcons.Search,
        title =
            if (words.isNullOrBlank()) stringResource(R.string.library_search_none)
            else stringResource(R.string.library_search_none_title, words),
        body = noneBodyOf(search),
        modifier = modifier,
    )
}

/** What to try when nothing matches: other words, or with filters set, fewer of them. */
@Composable
private fun noneBodyOf(search: SearchShelf): String =
    stringResource(
        if (search.filters.set) R.string.library_search_none_filtered_body
        else R.string.library_search_none_body
    )

/** "5 books match", the count in bold, as the search board says it. */
@Composable
private fun MatchLine(search: SearchShelf, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val count = bookCountLabel(search.count)
    val line = matchesOf(search)
    val at = line.indexOf(count)
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 6.dp)) {
        Text(
            text =
                buildAnnotatedString {
                    if (at < 0) {
                        append(line)
                    } else {
                        append(line.take(at))
                        withStyle(
                            SpanStyle(fontWeight = FontWeight.Bold, color = colors.onSurface)
                        ) {
                            append(count)
                        }
                        append(line.drop(at + count.length))
                    }
                },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

/** "5 books match", or "1 comic matches". */
@Composable
private fun matchesOf(search: SearchShelf): String =
    pluralStringResource(
        R.plurals.library_search_match,
        search.count.books,
        bookCountLabel(search.count),
    )
