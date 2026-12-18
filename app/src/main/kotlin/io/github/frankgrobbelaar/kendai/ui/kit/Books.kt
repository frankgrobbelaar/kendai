package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.PlexMono
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * A book's cover, at the size [modifier] gives it, as on the design's Kit · Book card: its own
 * picture, a plain-text guide's first lines, or one drawn from its title. It's a picture, which
 * TalkBack passes over, as what's around it names the book.
 */
@Composable
fun BookCover(book: BookItem, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val edge = Modifier.border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Cover)
    when {
        book.cover != null ->
            AsyncImage(
                model = book.cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // E-ink has no colour, even on a colour e-ink screen.
                colorFilter = if (Washi.eink) GREYS else null,
                modifier =
                    modifier
                        .clip(WashiCorners.Cover)
                        .background(colors.surfaceContainer)
                        .then(if (Washi.eink) edge else Modifier),
            )
        book.excerpt.isNotEmpty() ->
            GuideCover(book.excerpt, modifier.then(edge).clearAndSetSemantics {})
        else -> TitleCover(book.title, book.author, modifier.clearAndSetSemantics {})
    }
}

/** A plain-text guide's cover: its first lines in Plex Mono, on a sheet. */
@Composable
private fun GuideCover(excerpt: String, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier.clip(WashiCorners.Cover).background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        if (maxWidth >= SMALLEST_WITH_TEXT) {
            Text(
                text = excerpt,
                fontFamily = PlexMono,
                fontSize = (maxWidth.value / 13f).sp,
                lineHeight = (maxWidth.value / 9.3f).sp,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            )
        }
    }
}

/** A cover drawn from a book's title: cloth in a colour its title picks, and the title on it. */
@Composable
private fun TitleCover(title: String, author: String, modifier: Modifier = Modifier) {
    val eink = Washi.eink
    val cloth = if (eink) Color.White else CLOTHS[title.hashCode().mod(CLOTHS.size)]
    val ink = if (eink) Color.Black else if (cloth == OCHRE) INK else PAPER
    BoxWithConstraints(
        modifier
            .clip(WashiCorners.Cover)
            .background(cloth)
            .then(
                if (eink) Modifier.border(Washi.ruleWidth, Color.Black, WashiCorners.Cover)
                else Modifier
            )
    ) {
        // The title scales with the cover: 15 sp on the design's 96 dp covers.
        val width = maxWidth.value
        if (maxWidth >= SMALLEST_WITH_TEXT) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    color = ink,
                    fontFamily = Literata,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = (width / 6.4f).sp,
                    lineHeight = (width / 5.6f).sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                if (author.isNotBlank()) {
                    Text(
                        text = author,
                        color = ink.copy(alpha = 0.85f),
                        fontFamily = Literata,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * A book in a list, as on the design's Kit · Book row: a small cover, its [title] and its line,
 * then [trailing]. While books are being chosen, it ends with whether it's [selected]; null when
 * they aren't.
 */
@Composable
fun BookRow(
    book: BookItem,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    title: String = book.title,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    ListRow(modifier) {
        BookCover(book, Modifier.width(36.dp).height(54.dp))
        RowText(title = title, detail = book.meta, modifier = Modifier.weight(1f))
        if (selected != null) SelectionMark(selected)
        trailing()
    }
}

/**
 * A book in a grid of covers: the cover, then its [title], which TalkBack follows with the book's
 * line, as a row's. While books are being chosen, as on the design's Selecting board, its cover
 * shows whether it's [selected], with a seal outline when it is; null when they aren't.
 */
@Composable
fun BookTile(
    book: BookItem,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    title: String = book.title,
) {
    val seal = MaterialTheme.colorScheme.primary
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            BookCover(
                book,
                Modifier.fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .then(if (selected == true) Modifier.chosenOutline(seal) else Modifier),
            )
            if (selected != null) {
                SelectionMark(selected, Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
        }
        TileTitle(title, heard = book.meta)
    }
}

/**
 * A book in a row or a grid of covers, as on the design's Home board: the cover, the title, which
 * TalkBack follows with its author, a hairline with a seal rule as far through as it's been read,
 * and [label], such as how far that is. While books are being chosen, its cover shows whether it's
 * [selected]; null when they aren't.
 */
@Composable
fun BookCard(
    book: BookItem,
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            BookCover(
                book,
                Modifier.fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    // Outside the shadow, which clips what's drawn inside it to the cover.
                    .then(
                        if (selected == true) Modifier.chosenOutline(colors.primary) else Modifier
                    )
                    // A soft paper shadow; e-ink has none.
                    .shadow(if (Washi.eink) 0.dp else 4.dp, WashiCorners.Cover),
            )
            if (selected != null) {
                SelectionMark(selected, Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
        }
        TileTitle(book.title, heard = book.author)
        ReadRule(book.progress?.fraction ?: 0f)
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A book's [title] under its cover, which TalkBack follows with what else it says of the book,
 * [heard], such as its line, "Jane Austen · EPUB · 520 KB", as a row has it. Every cover is a
 * picture to TalkBack, so a book is read the same whether it has a cover of its own or one drawn.
 */
@Composable
private fun TileTitle(title: String, heard: String) {
    Text(
        text = title,
        // Said by the title, as Android's accessibility leaves out what takes no room.
        modifier =
            if (heard.isEmpty()) Modifier
            else Modifier.semantics { contentDescription = "$title, $heard" },
        style = MaterialTheme.typography.labelMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * How far a book's been read, as on a book card, or a series, as on the design's series board: a
 * hairline, with a seal rule over it as far as [fraction] goes, from 0 to 1. The words with it say
 * how far, so it says nothing itself.
 */
@Composable
fun ReadRule(fraction: Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val track = colors.outlineVariant
    val fill = colors.primary
    val hairline = Washi.ruleWidth
    // 3 dp over a 1 dp hairline, and as much thicker than the 2 dp hairline e-ink has.
    val read = hairline + 2.dp
    Canvas(modifier.fillMaxWidth().height(hairline)) {
        val y = size.height / 2
        drawLine(track, Offset(0f, y), Offset(size.width, y), size.height)
        if (fraction > 0f) {
            drawLine(
                fill,
                Offset(0f, y),
                Offset(size.width * fraction.coerceAtMost(1f), y),
                read.toPx(),
            )
        }
    }
}

/**
 * A group as Home's pinned groups show it, as on the design's Home board: four of its [covers], its
 * [name] and a [detail] such as what it holds. A tap opens it, and a long press asks what to do
 * with it, as [longPressLabel] tells TalkBack.
 */
@Composable
fun GroupTile(
    name: String,
    detail: String,
    covers: List<BookItem>,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    longPressLabel: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .clip(WashiCorners.Tile)
            .background(colors.surfaceContainer)
            .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Tile)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = longPressLabel,
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(TILE_COVERS) { index ->
                val slot = Modifier.weight(1f).height(42.dp)
                val book = covers.getOrNull(index)
                if (book != null) {
                    BookCover(book, slot)
                } else {
                    Box(slot.background(colors.surfaceContainerHighest, WashiCorners.Cover))
                }
            }
        }
        Column {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Whether a book is chosen, as on the design's Selecting board: a seal disc with a tick, or a faint
 * empty one, each with a paper edge. In e-ink, where a faint disc is a grey that ghosts, the empty
 * one is paper inside an ink rule.
 */
@Composable
fun SelectionMark(selected: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val empty = if (Washi.eink) colors.surface else colors.onSurface.copy(alpha = 0.25f)
    Box(
        modifier =
            modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(if (selected) colors.primary else empty)
                // A border draws over what's inside it, so in e-ink the empty mark's edge is the
                // ink
                // rule alone: a paper edge beside it would cover it.
                .then(
                    if (Washi.eink && !selected) {
                        Modifier.border(Washi.ruleWidth, colors.outline, CircleShape)
                    } else {
                        Modifier.border(2.dp, colors.surfaceContainer, CircleShape)
                    }
                ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                KendaiIcons.Check,
                contentDescription = null,
                tint = colors.onPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** The seal's 2 dp outline around a chosen book's cover, 2 dp out from it. */
private fun Modifier.chosenOutline(color: Color) = drawWithContent {
    drawContent()
    val out = 3.dp.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(-out, -out),
        size = Size(size.width + 2 * out, size.height + 2 * out),
        cornerRadius = CornerRadius(5.dp.toPx()),
        style = Stroke(width = 2.dp.toPx()),
    )
}

/**
 * A folder in a list: its tile, its [name] and a [detail] such as how many books it holds, if
 * there's one to give, then [trailing], such as a chevron or a tick.
 */
@Composable
fun FolderRow(
    name: String,
    detail: String?,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    ListRow(modifier) {
        Box(
            modifier =
                Modifier.size(36.dp)
                    .background(colors.surfaceContainer, WashiCorners.Button)
                    .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                KendaiIcons.Folder,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        RowText(title = name, detail = detail, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** A tick box that shows whether a row is chosen; the row itself is what you tap. */
@Composable
fun TickBox(ticked: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val box = modifier.size(24.dp).clip(TICK_CORNERS)
    if (ticked) {
        Box(box.background(colors.primary), contentAlignment = Alignment.Center) {
            Icon(
                KendaiIcons.Check,
                contentDescription = null,
                tint = colors.onPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
    } else {
        Box(box.border(1.5.dp, colors.onSurfaceVariant, TICK_CORNERS))
    }
}

/**
 * How many books there are, saying comics, guides or documents when they're all one kind, and that
 * there may be more when counting stopped short.
 */
@Composable
fun bookCountLabel(count: BookCount): String =
    when {
        count.books > 0 -> pluralStringResource(pluralsOf(count), count.books, count.books)
        count.atLeast -> stringResource(R.string.count_too_many_folders)
        else -> stringResource(R.string.no_books_here)
    }

private fun pluralsOf(count: BookCount): Int {
    val (exact, more) =
        when (count.kind) {
            BookKind.Comic -> R.plurals.count_comics to R.plurals.count_comics_more
            BookKind.Guide -> R.plurals.count_guides to R.plurals.count_guides_more
            BookKind.Document -> R.plurals.count_documents to R.plurals.count_documents_more
            BookKind.Book,
            null -> R.plurals.count_books to R.plurals.count_books_more
        }
    return if (count.atLeast) more else exact
}

/** A row in a list: at least 70 dp tall, above a hairline, as the design's rows are. */
@Composable
private fun ListRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier =
            modifier.fillMaxWidth().heightIn(min = 70.dp).ruleUnder().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** A row's title and the line under it, if it has one. */
@Composable
private fun RowText(title: String, detail: String?, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** How many covers a group's tile shows. */
private const val TILE_COVERS = 4

/** Below this, a drawn cover has no room for words, as in a list's thumbnail. */
private val SMALLEST_WITH_TEXT = 60.dp

private val TICK_CORNERS = RoundedCornerShape(5.dp)

private val GREYS = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

private val INK = Color(0xFF26211C)
private val PAPER = Color(0xFFF5EFE4)
private val OCHRE = Color(0xFFB5893C)

/** The cloths drawn covers come in: indigo, ochre, moss, madder, slate and umber. */
private val CLOTHS =
    listOf(
        Color(0xFF2F3E56),
        OCHRE,
        Color(0xFF5E6B4E),
        Color(0xFF8E2F22),
        Color(0xFF4F5D73),
        Color(0xFF6B4E3D),
    )
