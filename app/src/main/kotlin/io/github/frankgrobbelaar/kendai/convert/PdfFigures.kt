package io.github.frankgrobbelaar.kendai.convert

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A box on a PDF's page, in points from its top left corner. */
internal data class PdfBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float
        get() = right - left

    val height: Float
        get() = bottom - top

    fun grown(by: Float) = PdfBox(left - by, top - by, right + by, bottom + by)

    fun and(other: PdfBox) =
        PdfBox(
            min(left, other.left),
            min(top, other.top),
            max(right, other.right),
            max(bottom, other.bottom),
        )

    /** This box, as much of it as is [in] the other. */
    fun within(other: PdfBox) =
        PdfBox(
            max(left, other.left),
            max(top, other.top),
            min(right, other.right),
            min(bottom, other.bottom),
        )

    fun meets(other: PdfBox): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    /** How much of [other] is in this box, from none, 0, to all of it, 1. */
    fun share(other: PdfBox): Float {
        val across = min(right, other.right) - max(left, other.left)
        val down = min(bottom, other.bottom) - max(top, other.top)
        val area = other.width * other.height
        return if (across <= 0 || down <= 0 || area <= 0) 0f else across * down / area
    }
}

internal val PdfLine.box: PdfBox
    get() = PdfBox(left, top, right, bottom)

/**
 * A page drawn small, as which of its cells, [scale] points square each, [width] across and
 * [height] down, are inked: darker than paper.
 */
internal class PdfInk(val width: Int, val height: Int, val scale: Float, val inked: BooleanArray)

/** A figure on a page, where it is, and the lines of text that are its [labels]. */
internal class PdfFigure(val box: PdfBox, val labels: List<PdfLine>)

/**
 * The figures on a page whose [ink] shows more than its [lines]' letters, as a chart, a diagram or
 * a photo does, each where that ink is, grown to take in the labels on and around it: the lines in
 * smaller print than the page's text, [size], or short beside the figure. Ink with more than labels
 * in it, as a frame around a paragraph, a ruled table or a tinted page has, isn't a figure, and nor
 * is a mark too small to be one, as a rule between paragraphs or an ornament is.
 */
internal fun figuresOn(ink: PdfInk, lines: List<PdfLine>, size: Float): List<PdfFigure> {
    val page = PdfBox(0f, 0f, ink.width * ink.scale, ink.height * ink.scale)
    // A figure's small parts, as a legend's swatches and an arrow's head are, go with it first.
    val drawn =
        merged(inkBoxes(ink, lines)).filter { it.width >= SMALLEST && it.height >= SMALLEST }
    return drawn.mapNotNull { box ->
        figureAt(box, lines, size)?.let { PdfFigure(it.box.within(page), it.labels) }
    }
}

/**
 * How big most of [lines]' letters are, by how much text there is in each size, as a page's text is
 * the size most of it is in.
 */
internal fun textSizeOf(lines: List<PdfLine>): Float =
    lines
        .groupBy { (it.size * 2).roundToInt() / 2f }
        .maxBy { (_, sized) ->
            sized.sumOf { it.text.length }
        }
        .key

/**
 * Whether [text] is mathematics, as a displayed equation is: a relation such as "=" or "≤", or a
 * sign such as "∑" or "√", among letters that are names, as "x" and "sin" are, more than words, and
 * letters or numbers for it to be about. Sums alone, as "HP +10" is, and a scene break's signs
 * aren't, and nor is a line of code, as `x = x + 1;` is, which says what a program does.
 */
internal fun isMathematics(text: String): Boolean {
    val worded =
        WORDS.findAll(text)
            .map { it.value }
            .filter { it.length >= WORD_LETTERS && it.lowercase() !in FUNCTIONS }
            .sumOf { it.length }
    return MATHS.containsMatchIn(text) &&
        text.any { it.isLetterOrDigit() } &&
        !CODE.containsMatchIn(text) &&
        worded < text.count { !it.isWhitespace() } * WORDY
}

/** The figure at [box], with its labels among [lines], unless there's more than labels in it. */
private fun figureAt(box: PdfBox, lines: List<PdfLine>, size: Float): PdfFigure? {
    val near = lines.filter { box.grown(size).meets(it.box) }
    val (labels, text) =
        near.partition { line ->
            val small = line.size < size * SMALLER
            val short = line.right - line.left < box.width * SHORT
            line.size < size * BIG && (small || short)
        }
    val inside = text.any { box.share(it.box) > HALF }
    // Lines in smaller print that are a ruled table's rows, or a framed note's, aren't labels.
    val wordy =
        labels.sumOf { it.text.length } > MOST_LABEL_LETTERS ||
            labels.count { it.right - it.left >= box.width * SHORT } >= LONG_LABELS ||
            tablesIn(labels, size * ROWS_APART).isNotEmpty()
    return if (inside || wordy) null
    else PdfFigure(labels.fold(box) { all, label -> all.and(label.box) }, labels)
}

/**
 * Where [ink] has marks that aren't [lines]' letters, a box round each group of them: marks less
 * than [GROUP] cells apart are one group.
 */
private fun inkBoxes(ink: PdfInk, lines: List<PdfLine>): List<PdfBox> {
    val marks = ink.inked.copyOf()
    for (line in lines) {
        val across = floor(line.left / ink.scale).toInt() - 1..ceil(line.right / ink.scale).toInt()
        val down = floor(line.top / ink.scale).toInt() - 1..ceil(line.bottom / ink.scale).toInt()
        val from = across.first.coerceAtLeast(0)
        val to = (across.last + 1).coerceAtMost(ink.width)
        for (y in down.first.coerceAtLeast(0)..down.last.coerceAtMost(ink.height - 1)) {
            if (from < to) marks.fill(false, y * ink.width + from, y * ink.width + to)
        }
    }
    val seen = BooleanArray(marks.size)
    // The cells waiting to be looked round, shared by the groups, as each is found in turn.
    val queue = IntArray(marks.size)
    val boxes = mutableListOf<PdfBox>()
    for (start in marks.indices) {
        if (marks[start] && !seen[start]) boxes += groupAt(ink, marks, seen, queue, start)
    }
    return boxes
}

/**
 * The box round the group of [marks] [start] is in, each of them [seen] once it's in it, those yet
 * to be looked round in [queue].
 */
private fun groupAt(
    ink: PdfInk,
    marks: BooleanArray,
    seen: BooleanArray,
    queue: IntArray,
    start: Int,
): PdfBox {
    var left = ink.width
    var top = ink.height
    var right = 0
    var bottom = 0
    var next = 0
    var end = 0
    queue[end++] = start
    seen[start] = true
    while (next < end) {
        val at = queue[next++]
        val x = at % ink.width
        val y = at / ink.width
        left = min(left, x)
        top = min(top, y)
        right = max(right, x + 1)
        bottom = max(bottom, y + 1)
        for (ny in max(0, y - GROUP)..min(ink.height - 1, y + GROUP)) {
            for (nx in max(0, x - GROUP)..min(ink.width - 1, x + GROUP)) {
                val near = ny * ink.width + nx
                if (marks[near] && !seen[near]) {
                    seen[near] = true
                    queue[end++] = near
                }
            }
        }
    }
    return PdfBox(left * ink.scale, top * ink.scale, right * ink.scale, bottom * ink.scale)
}

/**
 * [boxes] with those that overlap made one, as a figure's parts are, until none overlap: a box
 * grown by another is looked at again beside all the rest, those before it too.
 */
private fun merged(boxes: List<PdfBox>): List<PdfBox> {
    val out = boxes.toMutableList()
    var i = 0
    while (i < out.size) {
        val other = out.indices.firstOrNull { it != i && out[i].meets(out[it]) }
        if (other == null) {
            i++
        } else {
            out[i] = out[i].and(out[other])
            out.removeAt(other)
            if (other < i) i--
        }
    }
    return out
}

/**
 * Signs of mathematics, which a line of words seldom has: relations, and signs that only it has.
 * "+" and "−" aren't, as a game's points or a list of changes have them too.
 */
private val MATHS = Regex("[=<>∑∏∫∮√∂∆∇∞≤≥≠≈≡∝∈∉⊂⊃⊆⊇∪∩∀∃→←↔⇒⇔]")

/** What a line of code has and mathematics hasn't: a statement's end, or a program's signs. */
private val CODE = Regex(""";\s*$|==|!=|\+=|-=|\*=|/=|&&|\|\||\+\+|//|\{\s*$""")
private val WORDS = Regex("""\p{L}+""")

/** Mathematics' names that are as long as words. */
private val FUNCTIONS =
    setOf("sin", "cos", "tan", "cot", "sec", "csc", "sinh", "cosh", "tanh", "log", "exp", "lim") +
        setOf("max", "min", "sup", "inf", "det", "mod", "gcd", "arg", "deg")

/** How long a word is, at least, and how much of a line words are, at most, in mathematics. */
private const val WORD_LETTERS = 3
private const val WORDY = 0.3f

/** The smallest a figure is across and down, in points: anything smaller is a mark. */
private const val SMALLEST = 48f

/** How far apart a figure's marks are, at most, in cells. */
private const val GROUP = 2

/** How much smaller than the text a label's print is, at least, if it's not short. */
private const val SMALLER = 0.95f

/** How much shorter than its figure is wide a label is, if it isn't in smaller print. */
private const val SHORT = 0.5f

/** How big a label's print is, at most, beside the text's: a heading isn't one. */
private const val BIG = 1.15f
private const val HALF = 0.5f

/**
 * How many letters a figure's labels have, at most, and lines as long as half of it: more is text.
 */
private const val MOST_LABEL_LETTERS = 400
private const val LONG_LABELS = 3

/** How far apart a table's rows are, at most, in the text's sizes. */
private const val ROWS_APART = 2.5f
