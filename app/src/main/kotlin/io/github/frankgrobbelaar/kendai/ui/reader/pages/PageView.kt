package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PageLink
import io.github.frankgrobbelaar.kendai.speech.PdfSentence
import io.github.frankgrobbelaar.kendai.ui.reader.WhitePageMark
import io.github.frankgrobbelaar.kendai.ui.reader.WhitePageNoteLine
import io.github.frankgrobbelaar.kendai.ui.reader.onWhitePage
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiLight
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce

/**
 * Page [page]'s picture, as big as fits in [box], once it's drawn. A new page or size starts
 * afresh, so a slot never shows the page that was in it before, as when a spread's pages swap
 * sides.
 */
@Composable
internal fun rememberPicture(pictures: PagePictures, page: Int, box: IntSize): State<Picture?> {
    val picture =
        remember(pictures, page, box) {
            mutableStateOf<Picture?>(pictures.kept(page, box)?.let(Picture::Ready))
        }
    LaunchedEffect(picture) { picture.value = pictures.page(page, box) }
    return picture
}

/**
 * Runs [layOut] once a new layout, made for [state] and [layout], is part of the screen: before the
 * frame that shows it is laid out, so the pages don't show a frame at the old place, and not at all
 * for a composition that's thrown away.
 */
@Composable
internal fun LayOutOnApply(state: Any, layout: Any, layOut: () -> Unit) {
    remember(state, layout) { OnRemembered(layOut) }
}

private class OnRemembered(private val run: () -> Unit) : RememberObserver {
    override fun onRemembered() = run()

    override fun onForgotten() = Unit

    override fun onAbandoned() = Unit
}

/**
 * A page on the screen: its [picture], drawn whole at [base] size and stretched to however big the
 * page is shown, which is [zoom] times that. Once it's zoomed in and has been still a moment, the
 * part of it on the screen is drawn again at the size it's shown, so it's sharp. A PDF's page is
 * white [paper] while it's drawn, and can be drawn sharp at any size, so it's drawn again whenever
 * it's shown bigger than its picture, as a very tall one is; a comic's picture is only as sharp as
 * its scan. What's over the page is drawn and touched as its [overlay] has it: what's marked on it,
 * a PDF's links, and its words, which can be selected.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun PageView(
    page: Int,
    picture: Picture?,
    base: IntSize,
    zoom: () -> Float,
    pictures: PagePictures,
    paper: Boolean,
    description: String,
    overlay: PageOverlay,
    modifier: Modifier = Modifier,
) {
    val eink = Washi.eink
    var inView by remember { mutableStateOf<InView?>(null) }
    var sharp by remember(page, base) { mutableStateOf<SharpPart?>(null) }
    val zoomed by rememberUpdatedState(zoom)
    val drawnWidth by rememberUpdatedState((picture as? Picture.Ready)?.image?.width)
    LaunchedEffect(pictures, page, base) {
        snapshotFlow { Triple(zoomed(), inView, drawnWidth) }
            .debounce(STILL_MILLIS)
            .collectLatest { (now, view, drawn) ->
                val stretched = if (paper && drawn != null) base.width * now / drawn else now
                // A part drawn before stays until the next is ready, scaled to fit meanwhile.
                sharp =
                    if (stretched < SHARP_FROM || view == null) null
                    else sharpPart(pictures, page, base, now, view) ?: sharp
            }
    }
    val marks = overlay.marks.on(page)
    val links by rememberLinks(overlay.links, page)
    // Read as the page's words are touched, rather than starting their touches again.
    val marked by rememberUpdatedState(marks)
    val onHighlight by rememberUpdatedState(overlay.onHighlight)
    // How many times its laid-out size the page is shown: a zoomed spread is laid out at its own.
    val layer by rememberUpdatedState { width: Int -> zoomed() * base.width / width }
    val choosing = choosingLabels()
    Box(
        modifier =
            modifier
                .semantics { contentDescription = description }
                .wordsByStep(page, overlay.selection, overlay.marks.selected, choosing)
                .onGloballyPositioned { inView = it.inView() }
                .selectableWords(page, overlay.selection, { marked }, { layer(it) }) {
                    onHighlight(it)
                }
                .drawBehind {
                    if (paper) drawRect(Color.White)
                    val whole = (picture as? Picture.Ready)?.image
                    if (whole != null) {
                        drawImage(
                            whole,
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                            filterQuality = FilterQuality.Medium,
                        )
                    }
                    sharp?.let { drawSharp(it) }
                    drawMarks(marks, eink) { layer(size.width.roundToInt()) }
                }
    ) {
        if (picture == Picture.Broken) {
            Text(
                text = stringResource(R.string.reader_broken_page),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(16.dp),
            )
        }
        for (link in links) LinkArea(link) { overlay.onLink(page, it) }
    }
}

/**
 * Where [link] is drawn on its page, for a tap there to follow it, and for TalkBack to name it: a
 * link to a page of the PDF goes there with [onLink]. A link out of the PDF goes nowhere, as in a
 * book, as kendai never goes online; a tap on it is still the link's, and doesn't turn the page or
 * bring the bars.
 */
@Composable
private fun LinkArea(link: PageLink, onLink: (PageLink.ToPage) -> Unit) {
    val placed = Modifier.placedOn(link.box)
    when (link) {
        is PageLink.ToPage -> {
            val name = stringResource(R.string.reader_link_to_page, link.page + 1)
            Spacer(
                placed
                    .semantics { contentDescription = name }
                    .clickable(interactionSource = null, indication = null) { onLink(link) }
            )
        }
        is PageLink.Out -> {
            val name = stringResource(R.string.reader_link_out, addressOf(link.uri))
            Spacer(
                placed
                    .semantics { contentDescription = name }
                    .pointerInput(Unit) { detectTapGestures() }
            )
        }
    }
}

/** What a link out of the PDF is known by: the site it's on, or the address it writes to. */
private fun addressOf(uri: String): String =
    uri.toUri().let { it.host ?: it.schemeSpecificPart } ?: uri

/** Exactly where [box] is on a page as big as the room given. */
private fun Modifier.placedOn(box: PageBox): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val left = (box.left * width).roundToInt()
    val top = (box.top * height).roundToInt()
    val right = (box.right * width).roundToInt()
    val bottom = (box.bottom * height).roundToInt()
    val placeable =
        measurable.measure(Constraints.fixed(maxOf(right - left, 1), maxOf(bottom - top, 1)))
    layout(width, height) { placeable.place(left, top) }
}

/** The [part] of the page drawn sharp, over its picture. */
private fun DrawScope.drawSharp(part: SharpPart) {
    val scale = size.width / part.full.width
    drawImage(
        part.image,
        dstOffset =
            IntOffset((part.rect.left * scale).roundToInt(), (part.rect.top * scale).roundToInt()),
        dstSize =
            IntSize(
                (part.rect.width * scale).roundToInt(),
                (part.rect.height * scale).roundToInt(),
            ),
        filterQuality = FilterQuality.Medium,
    )
}

/**
 * Draws what's [marks]ed on the page, as the EPUB reader marks words on a light page, or in [eink]:
 * its highlights, then the words found and the sentence read aloud, then the words selected and
 * their handles, which are as big whatever the zoom, the page being shown [layer] times its size.
 */
private fun DrawScope.drawMarks(marks: MarksOnPage, eink: Boolean, layer: () -> Float) {
    for (highlight in marks.highlights) {
        val noted = WhitePageNoteLine.takeIf { highlight.noted }
        for (box in highlight.boxes) drawMark(box, highlight.colour.onWhitePage, eink, noted)
    }
    for (box in marks.found) drawMark(box, WhitePageMark, eink)
    if (marks.selected.isNotEmpty()) drawSelection(marks.selected, eink, layer())
}

/**
 * Marks the words in [box] in [colour], multiplied into the page so the words stay as crisp as the
 * rest, and [underlined] if it's given; in e-ink, which has no colours, underlined in black.
 */
private fun DrawScope.drawMark(
    box: PageBox,
    colour: Color,
    eink: Boolean,
    underlined: Color? = null,
) {
    val topLeft = Offset(box.left * size.width, box.top * size.height)
    val bottomRight = Offset(box.right * size.width, box.bottom * size.height)
    if (!eink) {
        drawRoundRect(
            colour,
            topLeft = topLeft,
            size = Size(bottomRight.x - topLeft.x, bottomRight.y - topLeft.y),
            cornerRadius = CornerRadius(MARK_CORNER.toPx()),
            blendMode = BlendMode.Multiply,
        )
    }
    val line = if (eink) Color.Black else underlined ?: return
    drawLine(
        line,
        start = Offset(topLeft.x, bottomRight.y),
        end = bottomRight,
        strokeWidth = MARK_LINE.toPx(),
        blendMode = BlendMode.Multiply,
    )
}

/**
 * The words selected on the page, drawn in [lines], as on the design's reading-tools board: seal
 * soft behind them, multiplied into the page, with a seal handle hanging under each end; in e-ink,
 * outlined in black, with black handles. The page is shown [layer] times its size, so the outline
 * and handles are drawn that much smaller, to come out as big whatever the zoom.
 */
private fun DrawScope.drawSelection(lines: List<PageBox>, eink: Boolean, layer: Float) {
    for (box in lines) {
        val topLeft = Offset(box.left * size.width, box.top * size.height)
        val boxSize =
            Size((box.right - box.left) * size.width, (box.bottom - box.top) * size.height)
        if (eink) {
            drawRect(Color.Black, topLeft, boxSize, style = Stroke(MARK_LINE.toPx() / layer))
        } else {
            drawRect(WashiLight.primaryContainer, topLeft, boxSize, blendMode = BlendMode.Multiply)
        }
    }
    val handle = HANDLE.toPx() / layer
    val round = CornerRadius(handle / 2)
    for (end in SelectionEnd.entries) {
        val box = handleBox(lines, end, size, handle)
        // Square at the corner that points at the words.
        val drop =
            if (end == SelectionEnd.Start) {
                RoundRect(box, round, CornerRadius.Zero, round, round)
            } else {
                RoundRect(box, CornerRadius.Zero, round, round, round)
            }
        drawPath(
            Path().apply { addRoundRect(drop) },
            if (eink) Color.Black else WashiLight.primary,
        )
    }
}

/** How much of a page is on the screen: its own size, and the part of it in view, in its pixels. */
@Immutable private data class InView(val size: IntSize, val part: Rect)

/** A zoomed page's part drawn sharp: [rect] of the page as if it were [full] in size. */
@Immutable private class SharpPart(val image: ImageBitmap, val full: IntSize, val rect: IntRect)

/** The part of this page that's on the screen, or null if none of it is. */
private fun LayoutCoordinates.inView(): InView? {
    val window = boundsInWindow()
    if (window.width <= 0f || window.height <= 0f || size.width == 0) return null
    return InView(size, Rect(windowToLocal(window.topLeft), windowToLocal(window.bottomRight)))
}

/** The part of the page in [view] drawn at [zoom] times its [base] size. */
private suspend fun sharpPart(
    pictures: PagePictures,
    page: Int,
    base: IntSize,
    zoom: Float,
    view: InView,
): SharpPart? {
    val full = IntSize((base.width * zoom).roundToInt(), (base.height * zoom).roundToInt())
    val scale = full.width.toFloat() / view.size.width
    val rect =
        IntRect(
                floor(view.part.left * scale).toInt(),
                floor(view.part.top * scale).toInt(),
                ceil(view.part.right * scale).toInt(),
                ceil(view.part.bottom * scale).toInt(),
            )
            .intersect(IntRect(0, 0, full.width, full.height))
    if (rect.width <= 0 || rect.height <= 0) return null
    return pictures.part(page, full, rect)?.let { SharpPart(it, full, rect) }
}

/**
 * Words a search found that the reader went to: on [page], counting from 0, drawn in [boxes], one
 * for each line they're on.
 */
@Immutable internal data class FoundWords(val page: Int, val boxes: List<PageBox>)

/**
 * What's marked on a PDF's pages: the words [found] that the reader went to, the [sentence] being
 * read aloud, the reader's [highlights], by page, and the words [selected].
 */
@Immutable
internal data class PageMarks(
    val found: FoundWords? = null,
    val sentence: PdfSentence? = null,
    val highlights: ImmutableMap<Int, ImmutableList<PageHighlight>> = persistentMapOf(),
    val selected: SelectedWords? = null,
) {
    /** What's marked on [page]. */
    fun on(page: Int): MarksOnPage =
        MarksOnPage(
            found =
                listOfNotNull(
                        found?.takeIf { it.page == page }?.boxes,
                        sentence?.takeIf { it.page == page }?.boxes,
                    )
                    .flatten(),
            highlights = highlights[page].orEmpty(),
            selected = selected?.takeIf { it.page == page }?.lines.orEmpty(),
        )
}

/**
 * What's over a book's pages, besides their pictures: what's [marks]ed on them; a PDF's [links], a
 * tap on one to a page going to [onLink], with the page it's on; and a PDF's words, as [selection]
 * has them, a tap on a highlight going to [onHighlight]. A comic has no links, and no [selection].
 */
@Stable
internal data class PageOverlay(
    val marks: PageMarks,
    val links: PageLinks,
    val selection: PageSelection?,
    val onLink: (from: Int, link: PageLink.ToPage) -> Unit,
    val onHighlight: (id: String) -> Unit,
)

/**
 * What's marked on a page: where the words found and the sentence read aloud are drawn, in [found];
 * its [highlights]; and the lines of the words [selected] on it.
 */
@Immutable
internal data class MarksOnPage(
    val found: List<PageBox> = emptyList(),
    val highlights: List<PageHighlight> = emptyList(),
    val selected: List<PageBox> = emptyList(),
)

/** Exactly [size] in pixels. */
internal fun Modifier.sized(size: IntSize): Modifier = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixed(size.width, size.height))
    layout(size.width, size.height) { placeable.place(0, 0) }
}

/** The underline under marked words, as in e-ink, and the corners of their mark elsewhere. */
private val MARK_LINE = 2.dp
private val MARK_CORNER = 3.dp

/** How long a zoomed page stays still before its part on the screen is drawn sharp. */
private const val STILL_MILLIS = 150L

/** Stretched this far, a page's picture is too soft, and its part in view is drawn again. */
private const val SHARP_FROM = 1.15f
