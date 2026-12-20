package io.github.frankgrobbelaar.kendai.ui.reader.guide

import android.text.TextDirectionHeuristics
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.books.GuideFound
import io.github.frankgrobbelaar.kendai.books.GuideIndex
import io.github.frankgrobbelaar.kendai.books.GuideSection
import io.github.frankgrobbelaar.kendai.books.hasWords
import io.github.frankgrobbelaar.kendai.books.isWide
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import io.github.frankgrobbelaar.kendai.ui.reader.foundMark
import io.github.frankgrobbelaar.kendai.ui.reader.isForward
import io.github.frankgrobbelaar.kendai.ui.reader.pages.Pinchable
import io.github.frankgrobbelaar.kendai.ui.reader.pages.pinchToZoom
import io.github.frankgrobbelaar.kendai.ui.reader.turnAt
import io.github.frankgrobbelaar.kendai.ui.theme.WashiText
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/**
 * How a guide is set on the screen: in [style], its rows of text [rowHeight] pixels tall, starting
 * [margin] in from the left of a block [width] pixels wide, so its usual lines sit in the middle; a
 * longer one runs on to the right before it wraps, [perRow] columns to a row. Zoomed in, the block
 * is wider than the [screen], and pans across it.
 */
@Immutable
internal class GuideLayout(
    val style: TextStyle,
    val rowHeight: Int,
    val margin: Dp,
    /** The [margin] in pixels. */
    val start: Float,
    /** How wide each of the guide's columns is, in pixels. */
    val column: Float,
    /** How wide the guide's columns are all together, in pixels, as its widest lines are drawn. */
    val line: Int,
    /**
     * How much wider a wide letter, as Chinese, Japanese and Korean are written, is drawn than the
     * font draws it, so it takes two columns.
     */
    val wideScale: Float,
    val width: Int,
    val perRow: Int,
    val screen: Int,
    /** The type's size, in pixels, as it's set. */
    val size: Float,
    /** The type's size, in pixels, that fits the guide's lines to the screen. */
    val fitted: Float,
    /** The largest the type is zoomed to, in pixels. */
    val largest: Float,
) {
    /**
     * [style] set left to right whatever its letters, for a line drawn in box drawing or ASCII's
     * rules, as a table's rows are.
     */
    val drawnStyle: TextStyle = style.copy(textDirection = TextDirection.Ltr)

    /** How far the block pans: how much wider than the screen it is, in pixels. */
    val reach: Float
        get() = (width - screen).coerceAtLeast(0).toFloat()

    /**
     * The row of its line the letter at [column] of it is on, as near as can be told before the
     * line is set: it wraps between words, which can take it a little further down.
     */
    fun rowOf(column: Int): Int = column / perRow

    /**
     * How far across the guide, in its columns, to pan to bring the letter at [column] of its line
     * [fromLeft] pixels across the screen, as near as [rowOf] can tell where it is in its row, as
     * far as the guide pans.
     */
    fun acrossTo(column: Int, fromLeft: Float): Float =
        acrossAt(start + column % perRow * this.column, fromLeft)

    /**
     * How far across the guide, in its columns, to pan to bring what's [x] pixels across it
     * [fromLeft] pixels across the screen, as far as the guide pans.
     */
    fun acrossAt(x: Float, fromLeft: Float): Float =
        ((x - fromLeft) / column).coerceIn(0f, reach / column)
}

/**
 * The guide set on a screen [width] wide: its [columns] fill it, in IBM Plex Mono as large as that
 * allows, up to the size the design's tablet board gives it, where a wide screen leaves room either
 * side; or, once the reader has [zoomed] it to a size in sp, at that size.
 */
@Composable
internal fun rememberGuideLayout(columns: Int, width: Dp, zoomed: Float?): GuideLayout {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    val fitted =
        remember(columns, width, density, measurer) {
            with(density) { fittedSize(measurer, columns, (width - GUTTER * 2).toPx()) }
        }
    return remember(fitted, zoomed, columns, width, density, measurer) {
        with(density) {
            val screen = width.toPx()
            val largest = maxOf(fitted, LARGEST_ZOOM.toPx())
            val size = zoomed?.sp?.toPx()?.coerceIn(fitted, largest) ?: fitted
            val style = guideStyle(size)
            val rowHeight = measurer.measure(" ", style).size.height
            val line = measurer.measure(ZERO.repeat(columns), style, softWrap = false).size.width
            val column = line / columns.toFloat()
            val wide = measurer.measure(WIDE_SAMPLE, style, softWrap = false)
            val wideLetter = (wide.getLineRight(0) - wide.getLineLeft(0)) / WIDE_SAMPLE.length
            // The guide's columns and one more, in the middle of the room.
            val start =
                GUTTER.toPx() + ((screen - GUTTER.toPx() * 2 - line - column) / 2).coerceAtLeast(0f)
            val block = maxOf(screen.roundToInt(), line + GUTTER.roundToPx() * 2)
            val margin = start.toDp()
            GuideLayout(
                style = style,
                rowHeight = rowHeight,
                margin = margin,
                start = start,
                column = column,
                line = line,
                wideScale = if (wideLetter > 0f) column * 2 / wideLetter else 1f,
                width = block,
                // The room the lines have, between the margin and the gutter, as they're padded.
                perRow =
                    lettersPerRow(block - margin.roundToPx() - GUTTER.roundToPx(), columns, line),
                screen = screen.roundToInt(),
                size = size,
                fitted = fitted,
                largest = largest,
            )
        }
    }
}

/**
 * How many of a guide's letters a row [room] pixels wide holds, [columns] of them taking [line]
 * pixels: counted in whole numbers, as a column's width in decimals can round up a hair, and a row
 * as wide as the columns would seem to hold one less.
 */
internal fun lettersPerRow(room: Int, columns: Int, line: Int): Int =
    (room.toLong() * columns / line.coerceAtLeast(1)).toInt().coerceAtLeast(1)

/**
 * The largest size of type, in pixels, up to the design's, at which the guide's [columns] fit in
 * [room] pixels. It's worked out in pixels, as the phone's font size scales small type more than
 * large, and checked at the size it's set at, so a line of the guide's full width never wraps.
 */
private fun Density.fittedSize(measurer: TextMeasurer, columns: Int, room: Float): Float {
    val sample = measurer.measure(ZERO.repeat(SAMPLE), guideStyle(SAMPLE_SIZE), softWrap = false)
    // How wide a column is for each pixel of the type's size.
    val column = sample.size.width / (SAMPLE * SAMPLE_SIZE)
    // A hair under the width, so rounding never wraps a line.
    var size = minOf(LARGEST_SIZE.toPx(), room * FILL / (columns * column))
    repeat(FIT_TRIES) {
        val line = measurer.measure(ZERO.repeat(columns), guideStyle(size), softWrap = false)
        if (line.size.width <= room) return size
        size *= room * FILL / line.size.width
    }
    return size
}

/**
 * A guide's type, [size] pixels large, in rows all as tall as each other, each set left to right
 * unless its letters run the other way.
 */
private fun Density.guideStyle(size: Float): TextStyle =
    WashiText.Guide.copy(
        fontSize = size.toSp(),
        lineHeight = (size * SPACING).toSp(),
        textDirection = TextDirection.ContentOrLtr,
        // Every row as tall as the others, the first and last of a line too, so turning a screen
        // can count in rows.
        lineHeightStyle =
            LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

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
 * Words a search [found] that a jump is bringing onto the screen, at [column] of line [line],
 * counting from 0, to come [fromTop] pixels down the screen and [fromLeft] across it, once the line
 * is set and where they are in it can be told. The jump is [jumped] already, or, to a line on the
 * screen, set already, it's made as they land.
 */
@Immutable
internal data class Landing(
    val line: Int,
    val column: Int,
    val fromTop: Int,
    val fromLeft: Float,
    val jumped: Boolean,
    val found: GuideFound,
)

/**
 * A guide's lines, as [scroll] scrolls them and [zoom] zooms and pans them, set as [layout] says.
 * Each is read from the guide as it comes onto the screen, and [set] keeps how it's set while it's
 * there. A section's code in the text is a link to it, which goes to [onLink]; [found] words, and
 * the sentence [spoken] aloud, are marked. Once the line words are [landing] on is set, [onLanding]
 * hears how. TalkBack reads the lines with words in them, and offers [actions] on each, and passes
 * over the rest, rules and pictures drawn in symbols.
 */
@Composable
internal fun GuidePage(
    lines: GuideLines,
    scroll: GuideScroll,
    zoom: GuideZoom,
    layout: GuideLayout,
    set: SetLines,
    eink: Boolean,
    found: FoundWords?,
    spoken: FoundWords?,
    landing: Landing?,
    onLink: (GuideSection) -> Unit,
    onLanding: (Landing, TextLayoutResult) -> Unit,
    actions: ImmutableList<CustomAccessibilityAction>,
    modifier: Modifier = Modifier,
) {
    // Zooming and panning start from the guide as it's set; rows of a new height keep the place.
    SideEffect {
        zoom.layout = layout
        scroll.layOut(layout.rowHeight)
    }
    val density = LocalDensity.current
    val pinch =
        remember(scroll, zoom, density) {
            object : Pinchable {
                override fun zoomBy(factor: Float, focus: Offset) {
                    // The line under the fingers stays there as the rows change height, if they do.
                    if (zoom.zoomBy(factor, focus.x, density)) scroll.keepAt(focus.y)
                }

                override fun pinchEnded() = zoom.pinchEnded(density)
            }
        }
    // A guide is set left to right, as it was drawn, whatever the language: its tables and
    // pictures keep their columns.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier
                .clipToBounds()
                .pinchToZoom(pinch)
                // E-ink pans a screen at a time instead, as a swipe does, as sliding smears.
                .scrollable(
                    zoom.panning,
                    Orientation.Horizontal,
                    enabled = !eink && layout.reach > 0f,
                    reverseDirection = true,
                )
        ) {
            // E-ink turns a screen at a time instead of scrolling.
            LazyColumn(
                state = scroll.list,
                modifier = Modifier.panned(zoom, layout.width),
                userScrollEnabled = !eink,
            ) {
                items(count = lines.count, key = { it }) { line ->
                    GuideLine(
                        line = line,
                        lines = lines,
                        layout = layout,
                        set = set,
                        found = found?.takeIf { line in it.line..it.endLine },
                        spoken = spoken?.takeIf { line in it.line..it.endLine },
                        landing = landing?.takeIf { it.line == line },
                        onLink = onLink,
                        onLanding = onLanding,
                        actions = actions,
                    )
                }
            }
        }
    }
}

/** The guide's lines laid out [width] pixels wide, however wide the screen, as [zoom] pans them. */
private fun Modifier.panned(zoom: GuideZoom, width: Int): Modifier = layout { lines, constraints ->
    val wide = maxOf(width, constraints.minWidth)
    val placeable = lines.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placeable.height) {
        val reach = (wide - constraints.maxWidth).coerceAtLeast(0)
        placeable.place(-zoom.pan.roundToInt().coerceIn(0, reach), 0)
    }
}

/**
 * Line [line] of the guide: a section's first in the seal, other headings in bold, and the codes of
 * sections in the rest as links, with words [found] and the sentence [spoken] aloud marked. A line
 * whose first strong letter runs right to left, as a Hebrew heading's does, is set against the
 * guide's right edge, where its columns end, as Android sets such a paragraph; the rest start at
 * its left. A line drawn in box drawing or ASCII's rules, as a table's rows are, runs left to right
 * from the guide's left, as the table's borders do, whatever its letters. TalkBack reads it,
 * offering [actions], if it has words in it. Words [landing] on it hear, through [onLanding], how
 * it's set once it's set with its text, as [set] does while it's on the screen.
 */
@Composable
private fun GuideLine(
    line: Int,
    lines: GuideLines,
    layout: GuideLayout,
    set: SetLines,
    found: FoundWords?,
    spoken: FoundWords?,
    landing: Landing?,
    onLink: (GuideSection) -> Unit,
    onLanding: (Landing, TextLayoutResult) -> Unit,
    actions: ImmutableList<CustomAccessibilityAction>,
    modifier: Modifier = Modifier,
) {
    val text by
        produceState(lines.kept(line), lines, line) {
            value = lines.line(line)
            lines.readAround(line)
        }
    val seal = MaterialTheme.colorScheme.primary
    val mark = foundMark()
    val wide =
        remember(layout) {
            SpanStyle(textGeometricTransform = TextGeometricTransform(scaleX = layout.wideScale))
        }
    val shown =
        remember(text, found, spoken, seal, mark, wide, onLink) {
            val marked = listOfNotNull(found, spoken)
            val styles = LineStyles(seal, mark, wide)
            shownLine(line, text.orEmpty(), lines.index, marked, styles, onLink)
        }
    val read = text?.let(::hasWords) == true
    val drawn = remember(text) { text?.let(::drawsLines) == true }
    val rightToLeft = remember(text) { !drawn && text?.let(::startsRightToLeft) == true }
    val density = LocalDensity.current
    // How the line was last set, for words found in it to land where wrapping put them.
    var laidOut by remember { mutableStateOf<TextLayoutResult?>(null) }
    if (landing != null && text != null) {
        LaunchedEffect(landing, shown, onLanding) {
            val set = snapshotFlow {
                laidOut?.takeIf { it.layoutInput.text.text == shown.text }
            }
                .filterNotNull()
                .first()
            onLanding(landing, set)
        }
    }
    DisposableEffect(set, line) { onDispose { set.remove(line) } }
    Text(
        shown,
        style = if (drawn) layout.drawnStyle else layout.style,
        onTextLayout = {
            laidOut = it
            if (text != null) set.put(line, it)
        },
        modifier =
            modifier
                .then(
                    if (rightToLeft) {
                        Modifier.padding(start = layout.margin)
                            .width(with(density) { layout.line.toDp() })
                    } else {
                        Modifier.padding(start = layout.margin, end = GUTTER)
                    }
                )
                .then(
                    if (read) Modifier.semantics { customActions = actions }
                    else Modifier.clearAndSetSemantics {}
                ),
    )
}

/** Whether [text]'s first strong letter, as Android finds it, runs right to left. */
private fun startsRightToLeft(text: String): Boolean =
    TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, 0, text.length)

/**
 * Whether [text] is drawn, as a table's rows and borders are: it holds box drawing, or two or more
 * "|", one each side of a cell; or it's mostly ASCII's rules, three or more of "=-~*#_" in a row,
 * as a rule with a title in it is, three quarters of what isn't space. Not a heading between short
 * rules, as "*** End ***", nor words with a "|" among them.
 */
private fun drawsLines(text: String): Boolean {
    val ruled = RULE.findAll(text).sumOf { it.value.length }
    return text.any { it in BOX_DRAWING } ||
        text.count { it == '|' } >= ROW_BARS ||
        ruled > 0 && ruled * MOSTLY_OF >= text.count { !it.isWhitespace() } * MOSTLY
}

/** Box drawing, and its shading and blocks. */
private val BOX_DRAWING = '\u2500'..'\u259F'

/** How many "|" a table's row has at the least: one each side of a cell. */
private const val ROW_BARS = 2

/** What ASCII draws rules with, three or more in a row. */
private val RULE = Regex("[=\\-~*#_]{3,}")

/** How much of a line that isn't space its rules make up for it to be drawn: three quarters. */
private const val MOSTLY = 3
private const val MOSTLY_OF = 4

/**
 * How a line's parts are marked: a section's first line in the [seal], words found or spoken with
 * the [mark], and each run of wide letters widened to their columns ([wide]).
 */
private class LineStyles(val seal: Color, val mark: SpanStyle, val wide: SpanStyle)

private fun shownLine(
    line: Int,
    text: String,
    index: GuideIndex,
    marked: List<FoundWords>,
    styles: LineStyles,
    onLink: (GuideSection) -> Unit,
): AnnotatedString = buildAnnotatedString {
    val seal = styles.seal
    // A space, as an empty line still takes a row.
    append(text.ifEmpty { " " })
    for (run in wideRuns(text)) addStyle(styles.wide, run.first, run.last + 1)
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
    for (words in marked) {
        words.on(line, text.length)?.let { addStyle(styles.mark, it.first, it.last + 1) }
    }
}

/** The runs of wide letters in [text], as Chinese, Japanese and Korean are written ([isWide]). */
private fun wideRuns(text: String): List<IntRange> {
    val runs = mutableListOf<IntRange>()
    var start = -1
    var at = 0
    while (at < text.length) {
        val letter = text.codePointAt(at)
        val wide = isWide(letter)
        if (wide && start < 0) start = at
        if (!wide && start >= 0) {
            runs += start until at
            start = -1
        }
        at += Character.charCount(letter)
    }
    if (start >= 0) runs += start until text.length
    return runs
}

/**
 * Taps on the guide: at the sides, the share nearest each edge, a tap turns a screen at once as
 * [sides] has it, a guide being read left to right; in the middle, or at a side that doesn't turn,
 * it shows or hides the bar under the guide ([onTap] with no turn). A touch that stops the [list]
 * scrolling isn't a tap, nor is one a link takes, or one that scrolls. In [eink], where the guide
 * doesn't scroll, a swipe turns a screen: up or to the left goes on; across a guide zoomed wider
 * than the screen, it pans most of a screen.
 */
internal fun Modifier.guideTaps(
    list: LazyListState,
    zoom: GuideZoom,
    eink: Boolean,
    sides: TapSides,
    onTap: (PageTurn?) -> Unit,
): Modifier =
    pointerInput(list, zoom, eink, sides, onTap) {
        awaitEachGesture {
            // Seen before the list sees it, which stops scrolling.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val stopping = list.isScrollInProgress
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            if (stopping) return@awaitEachGesture
            val moved = up.position - down.position
            if (moved.getDistance() > viewConfiguration.touchSlop) {
                val across = abs(moved.x) >= abs(moved.y)
                if (eink && !(across && zoom.panScreen(right = moved.x < 0))) {
                    val on = if (across) moved.x < 0 else moved.y < 0
                    onTap(if (on) PageTurn.Forward else PageTurn.Backward)
                }
                return@awaitEachGesture
            }
            up.consume()
            val turn = sides.turnAt(up.position.x / size.width)
            onTap(
                turn?.let {
                    if (it.isForward(rightToLeft = false)) PageTurn.Forward else PageTurn.Backward
                }
            )
        }
    }

/**
 * How many letters, and how large in pixels, the width of IBM Plex Mono's letters is measured with.
 */
private const val SAMPLE = 10
private const val SAMPLE_SIZE = 100f

/** The letter the guide's width is measured in: all of IBM Plex Mono's are as wide. */
private const val ZERO = "0"

/** How many times the size is checked, and made smaller if a full line doesn't fit. */
private const val FIT_TRIES = 3

/** The largest the guide is set to fit the width, as on the design's tablet board. */
private val LARGEST_SIZE = 15.sp

/** The largest a guide zooms in to. */
private val LARGEST_ZOOM = 20.sp

/** The room left at each side of the guide's lines. */
private val GUTTER = 16.dp

/**
 * Wide letters to measure, the first that Chinese and Japanese write, for how the font draws them.
 */
private const val WIDE_SAMPLE = "\u4E00\u4E00\u4E00\u4E00\u4E00\u4E00\u4E00\u4E00\u4E00\u4E00"

/** How much of the width the guide's lines fill. */
private const val FILL = 0.99f

/** The rows' height, for the type's size: as the design's boards set a guide. */
private const val SPACING = 1.55f
