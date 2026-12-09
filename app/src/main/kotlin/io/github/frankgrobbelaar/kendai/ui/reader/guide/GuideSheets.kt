package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.GuideFound
import io.github.frankgrobbelaar.kendai.books.GuideSection
import io.github.frankgrobbelaar.kendai.books.SectionsFrom
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkRow
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarksList
import io.github.frankgrobbelaar.kendai.ui.reader.ContentsSheet
import io.github.frankgrobbelaar.kendai.ui.reader.FoundRow
import io.github.frankgrobbelaar.kendai.ui.reader.foundMark
import io.github.frankgrobbelaar.kendai.ui.theme.PlexMono
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.collectLatest

/**
 * The guide's sections and bookmarks, as on the design's sections board: each section with its code
 * and the line it starts on, the one you're in marked, and a field to find one by its name.
 * [onSection] and [onBookmark] go there.
 */
@Composable
internal fun GuideContents(
    state: GuideUiState.Reading,
    bookmarks: BookmarkActions,
    onSection: (GuideSection) -> Unit,
    onBookmark: (BookmarkRow) -> Unit,
    onDismiss: () -> Unit,
) {
    val detail =
        when (state.sectionsFrom) {
            SectionsFrom.Codes,
            SectionsFrom.Contents -> stringResource(R.string.reader_sections_from_contents)
            SectionsFrom.Headings -> stringResource(R.string.reader_sections_from_headings)
            SectionsFrom.None ->
                pluralStringResource(R.plurals.reader_lines, state.total, state.total)
        }
    ContentsSheet(
        title = state.title,
        detail = detail,
        tabs =
            listOf(
                stringResource(R.string.reader_sections),
                stringResource(R.string.reader_bookmarks_tab),
            ),
        onDismiss = onDismiss,
    ) { tab ->
        if (tab == 0) {
            SectionsList(
                sections = state.sections,
                coded = state.sectionsFrom == SectionsFrom.Codes,
                current = state.section,
                onGo = onSection,
            )
        } else {
            BookmarksList(bookmarks = state.bookmarks, actions = bookmarks, onGo = onBookmark)
        }
    }
}

/**
 * The guide's sections, opening on the one you're in, [current], with a couple before it, under a
 * field that finds them by their names or codes as they're typed.
 */
@Composable
private fun SectionsList(
    sections: ImmutableList<GuideSection>,
    coded: Boolean,
    current: GuideSection?,
    onGo: (GuideSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sections.isEmpty()) {
        Text(
            text = stringResource(R.string.reader_no_sections),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(20.dp),
        )
        return
    }
    val typed = rememberTextFieldState()
    var shown by remember(sections) { mutableStateOf(sections) }
    val list =
        rememberLazyListState(
            initialFirstVisibleItemIndex =
                remember(sections, current) {
                    val at = current?.let { sections.binarySearchBy(it.line) { it.line } } ?: 0
                    (at - 2).coerceAtLeast(0)
                }
        )
    // Found as the words change, rather than as the list is drawn.
    LaunchedEffect(typed, sections) {
        snapshotFlow { typed.text.toString() }
            .collectLatest { words ->
                val before = shown
                shown = matching(sections, words)
                if (shown != before) list.scrollToItem(0)
            }
    }
    Column(modifier) {
        FindSection(typed, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp))
        if (shown.isEmpty()) {
            Text(
                text = stringResource(R.string.reader_no_section_found),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(20.dp),
            )
        }
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
        ) {
            items(shown, key = { it.line }) { section ->
                SectionRow(
                    section = section,
                    coded = coded,
                    here = section == current,
                    onClick = { onGo(section) },
                )
            }
        }
    }
}

/** The field a section is found with, by its name or code. */
@Composable
private fun FindSection(
    typed: TextFieldState,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.reader_find_section)
    BasicTextField(
        state = typed,
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.background, WashiCorners.Button)
                .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button)
                .semantics { contentDescription = label },
        decorator = { field ->
            Row(
                Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    KendaiIcons.Search,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Box(Modifier.weight(1f)) {
                    if (typed.text.isEmpty()) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    field()
                }
            }
        },
    )
}

/**
 * A section: its code, if the guide gives them, its title, and the line it starts on; the one
 * you're in is marked [here], with a seal rule at its side.
 */
@Composable
private fun SectionRow(
    section: GuideSection,
    coded: Boolean,
    here: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val seal = colors.primary
    val small = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .ruleUnder()
                .clickable(onClick = onClick)
                .heightIn(min = if (here) 56.dp else 48.dp)
                .drawBehind {
                    if (here) drawLine(seal, Offset.Zero, Offset(0f, size.height), 2.dp.toPx())
                }
                .padding(start = if (here) 10.dp else 0.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (coded) {
            Text(
                text = "[${section.code.orEmpty()}]",
                style = CODE,
                fontWeight = if (here) FontWeight.SemiBold else null,
                color = seal,
                maxLines = 1,
                modifier = Modifier.width(62.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = section.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (here) FontWeight.Bold else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (here) {
                Text(
                    text = stringResource(R.string.reader_section_here),
                    style = small,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Text(
            text = stringResource(R.string.reader_line_short, section.line + 1),
            style = small,
            fontWeight = if (here) FontWeight.SemiBold else null,
            color = if (here) seal else colors.onSurfaceVariant,
        )
    }
}

/**
 * A find in the guide, as on the design's search board: its section's code and title, and its line,
 * over the line it's on and the next as the guide has them, in its own fixed-width letters, with
 * the words found marked. Lines too long for the screen start a little before the words.
 */
@Composable
internal fun GuideFoundItem(
    found: FoundRow<GuideFound>,
    onGo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val section = found.at.section
    val mark = foundMark()
    Column(
        modifier =
            modifier.fillMaxWidth().ruleUnder().clickable(onClick = onGo).padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text =
                    buildAnnotatedString {
                        section?.code?.let { code ->
                            withStyle(CODE_IN_TITLE.copy(color = colors.primary)) {
                                append("[$code]")
                            }
                            append(' ')
                        }
                        append(section?.title.orEmpty())
                    },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.reader_line_short, found.page),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val column = with(LocalDensity.current) { (SNIPPET_SIZE * ADVANCE).sp.toPx() }
            val fits = (constraints.maxWidth / column).toInt()
            Text(
                text = remember(found, fits, mark) { linesOf(found.at, fits, mark) },
                style = SNIPPET,
                softWrap = false,
                maxLines = 2,
            )
        }
    }
}

/**
 * The line [found] is on and the next, with the words found marked; if they end past the [fits]
 * columns the screen shows, both lines start a little before them, after an ellipsis.
 */
private fun linesOf(found: GuideFound, fits: Int, mark: SpanStyle): AnnotatedString {
    val snippet = found.snippet
    val lines = buildAnnotatedString {
        append(snippet.before)
        withStyle(mark) { append(snippet.words) }
        append(snippet.after)
    }
    val oneLine = found.endLine == found.line
    if (!oneLine || found.endColumn <= fits || found.column <= LEAD) return lines
    val skip = found.column - LEAD
    return buildAnnotatedString {
        var start = 0
        while (start <= lines.length) {
            val end = lines.indexOf('\n', start).takeIf { it >= 0 } ?: lines.length
            if (start > 0) append('\n')
            if (end - start > skip) {
                append('…')
                append(lines.subSequence(start + skip + 1, end))
            }
            start = end + 1
        }
    }
}

/** The sections that match [words], by their titles or codes; all of them for no words. */
private fun matching(
    sections: ImmutableList<GuideSection>,
    words: String,
): ImmutableList<GuideSection> {
    val wanted = words.trim()
    if (wanted.isEmpty()) return sections
    return sections
        .filter {
            it.title.contains(wanted, ignoreCase = true) ||
                it.code?.contains(wanted, ignoreCase = true) == true
        }
        .toImmutableList()
}

/** A section's code in the list, in IBM Plex Mono. */
private val CODE = TextStyle(fontFamily = PlexMono, fontSize = 13.sp)
private val CODE_IN_TITLE = SpanStyle(fontFamily = PlexMono, fontWeight = FontWeight.SemiBold)

/** A find's lines, in the guide's own fixed-width letters, as on the design's search board. */
private const val SNIPPET_SIZE = 11.5f
private val SNIPPET =
    TextStyle(fontFamily = PlexMono, fontSize = SNIPPET_SIZE.sp, lineHeight = 17.8.sp)

/** How wide IBM Plex Mono's letters are, for their size. */
private const val ADVANCE = 0.6f

/** How many letters of a long line are shown before the words found. */
private const val LEAD = 12
