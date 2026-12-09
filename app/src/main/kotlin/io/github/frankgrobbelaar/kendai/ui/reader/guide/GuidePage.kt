package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.books.GuideIndex
import io.github.frankgrobbelaar.kendai.books.GuideSection
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import io.github.frankgrobbelaar.kendai.ui.reader.foundMark
import io.github.frankgrobbelaar.kendai.ui.theme.PlexMono
import io.github.frankgrobbelaar.kendai.ui.theme.WashiText
import kotlin.math.abs

/**
 * How a guide is set on the screen: in [style], its rows of text [rowHeight] pixels tall, starting
 * [margin] in from the left, so its usual lines sit in the middle; a longer one runs on to the
 * right before it wraps.
 */
@Immutable internal class GuideLayout(val style: TextStyle, val rowHeight: Int, val margin: Dp)

/**
 * The guide set to fit [width]: its [columns] fill it, in IBM Plex Mono as large as that allows, up
 * to the size the design's tablet board gives it, where a wide screen leaves room either side.
 */
@Composable
internal fun rememberGuideLayout(columns: Int, width: Dp): GuideLayout {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    return remember(columns, width, density, measurer) {
        val sample =
            measurer.measure(
                "0".repeat(SAMPLE),
                TextStyle(fontFamily = PlexMono, fontSize = SAMPLE_SIZE.sp),
                softWrap = false,
            )
        // How wide a column is for each sp of the type's size.
        val column = sample.size.width / (SAMPLE * SAMPLE_SIZE)
        val room = with(density) { width.toPx() }
        // A hair under the width, so a line of the guide's full width never wraps.
        val size = minOf(LARGEST_SIZE, room * FILL / (columns * column))
        val style =
            WashiText.Guide.copy(
                fontSize = size.sp,
                lineHeight = (size * SPACING).sp,
                // Every row as tall as the others, the first and last of a line too, so turning a
                // screen can count in rows.
                lineHeightStyle =
                    LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            )
        val rowHeight = measurer.measure(" ", style).size.height
        val block = (columns + 1) * column * size
        val margin = with(density) { ((room - block) / 2).coerceAtLeast(0f).toDp() }
        GuideLayout(style, rowHeight, margin)
    }
}

/**
 * Words found in a guide that the reader went to, marked from [column] of [line] until [endColumn]
 * of [endLine], counting from 0.
 */
@Immutable
internal data class FoundWords(
    val line: Int,
    val column: Int,
    val endLine: Int,
    val endColumn: Int,
) {
    /** The part of line [line], [length] letters long, that the words take up, if any. */
    fun on(line: Int, length: Int): IntRange? {
        if (line !in this.line..endLine) return null
        val from = if (line == this.line) column else 0
        val until = if (line == endLine) endColumn else length
        return (from.coerceAtMost(length) until until.coerceAtMost(length)).takeUnless {
            it.isEmpty()
        }
    }

    companion object {
        /** Keeps the words marked as the phone turns. */
        val saver =
            Saver<FoundWords?, List<Int>>(
                save = { words ->
                    words?.let { listOf(it.line, it.column, it.endLine, it.endColumn) }
                },
                restore = { (line, column, endLine, endColumn) ->
                    FoundWords(line, column, endLine, endColumn)
                },
            )
    }
}

/**
 * A guide's lines, as [scroll] scrolls them, set as [layout] says. Each is read from the guide as
 * it comes onto the screen. A section's code in the text is a link to it, which goes to [onLink];
 * [found] words are marked.
 */
@Composable
internal fun GuidePage(
    lines: GuideLines,
    scroll: GuideScroll,
    layout: GuideLayout,
    eink: Boolean,
    found: FoundWords?,
    onLink: (GuideSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    // E-ink turns a screen at a time instead of scrolling, which smears.
    LazyColumn(state = scroll.list, modifier = modifier, userScrollEnabled = !eink) {
        items(count = lines.count, key = { it }) { line ->
            GuideLine(
                line = line,
                lines = lines,
                layout = layout,
                found = found?.takeIf { line in it.line..it.endLine },
                onLink = onLink,
            )
        }
    }
}

/**
 * Line [line] of the guide: a section's first in the seal, other headings in bold, and the codes of
 * sections in the rest as links.
 */
@Composable
private fun GuideLine(
    line: Int,
    lines: GuideLines,
    layout: GuideLayout,
    found: FoundWords?,
    onLink: (GuideSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val text by
        produceState(lines.kept(line), lines, line) {
            value = lines.line(line)
            lines.readAround(line)
        }
    val seal = MaterialTheme.colorScheme.primary
    val mark = foundMark()
    val shown =
        remember(text, found, seal, mark, onLink) {
            shownLine(line, text.orEmpty(), lines.index, found, seal, mark, onLink)
        }
    Text(shown, style = layout.style, modifier = modifier.padding(start = layout.margin))
}

private fun shownLine(
    line: Int,
    text: String,
    index: GuideIndex,
    found: FoundWords?,
    seal: Color,
    mark: SpanStyle,
    onLink: (GuideSection) -> Unit,
): AnnotatedString = buildAnnotatedString {
    // A space, as an empty line still takes a row.
    append(text.ifEmpty { " " })
    when {
        index.sectionStartingAt(line) != null ->
            addStyle(SpanStyle(color = seal, fontWeight = FontWeight.SemiBold), 0, length)
        index.isHeading(line) -> addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), 0, length)
        else -> {
            val styles =
                TextLinkStyles(SpanStyle(color = seal, textDecoration = TextDecoration.Underline))
            for (link in index.linksIn(text)) {
                val section = link.section
                addLink(
                    LinkAnnotation.Clickable(tag = section.code.orEmpty(), styles = styles) {
                        onLink(section)
                    },
                    link.range.first,
                    link.range.last + 1,
                )
            }
        }
    }
    found?.on(line, text.length)?.let { words -> addStyle(mark, words.first, words.last + 1) }
}

/**
 * Taps on the guide: at the sides, the share nearest each edge, a tap turns a screen that way at
 * once; in the middle, it shows or hides the bar under the guide ([onTap] with no turn). A touch
 * that stops the [list] scrolling isn't a tap, nor is one a link takes, or one that scrolls. In
 * [eink], where the guide doesn't scroll, a swipe turns a screen: up or to the left goes on.
 */
internal fun Modifier.guideTaps(
    list: LazyListState,
    eink: Boolean,
    onTap: (PageTurn?) -> Unit,
): Modifier =
    pointerInput(list, eink, onTap) {
        awaitEachGesture {
            // Seen before the list sees it, which stops scrolling.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val stopping = list.isScrollInProgress
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            if (stopping) return@awaitEachGesture
            val moved = up.position - down.position
            if (moved.getDistance() > viewConfiguration.touchSlop) {
                if (eink) {
                    val on = if (abs(moved.y) > abs(moved.x)) moved.y < 0 else moved.x < 0
                    onTap(if (on) PageTurn.Forward else PageTurn.Backward)
                }
                return@awaitEachGesture
            }
            up.consume()
            val x = up.position.x / size.width
            onTap(
                when {
                    x < SIDE -> PageTurn.Backward
                    x > 1 - SIDE -> PageTurn.Forward
                    else -> null
                }
            )
        }
    }

/** How many letters, and how large, the width of IBM Plex Mono's letters is measured with. */
private const val SAMPLE = 10
private const val SAMPLE_SIZE = 100f

/** The largest the guide is set, in sp, as on the design's tablet board. */
private const val LARGEST_SIZE = 15f

/** How much of the width the guide's lines fill. */
private const val FILL = 0.99f

/** The rows' height, for the type's size: as the design's boards set a guide. */
private const val SPACING = 1.55f

/** The share of the width at each side where a tap turns a screen. */
private const val SIDE = 0.3f
