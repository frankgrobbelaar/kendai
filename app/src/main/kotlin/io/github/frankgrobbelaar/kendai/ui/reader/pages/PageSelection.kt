package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import io.github.frankgrobbelaar.kendai.books.DrawnText
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.ui.reader.SelectionLook
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Words selected on a PDF's [page], counting from 0: [range] of its [text]. */
@Immutable
internal data class SelectedWords(val page: Int, val text: DrawnText, val range: IntRange) {
    /** Where the words are drawn on their page: a box for each line they're on. */
    val lines: List<PageBox> by lazy { text.boxesOf(range) }
}

/** An end of the words selected, which its handle moves. */
internal enum class SelectionEnd {
    Start,
    End,
}

/**
 * Words selected on a PDF's pages, as on the design's reading-tools board: a long press selects the
 * word there, and each end's handle moves it a letter at a time. TalkBack, which has no handles to
 * drag, selects a page's first sentence, and chooses the words from there a sentence or a line at a
 * time ([choose], [WordSteps]). A page's [texts] are read for it in [scope], and kept while words
 * are selected on it; words are broken as [locale]'s language breaks them. The menu over the words
 * looks at them where their page is on the screen ([look]).
 */
@Stable
internal class PageSelection(
    private val texts: PageTexts,
    private val scope: CoroutineScope,
    private val locale: Locale = Locale.getDefault(),
) {
    /** The words selected, while there are some. */
    var words by mutableStateOf<SelectedWords?>(null)
        private set

    val selecting: Boolean
        get() = words != null

    /**
     * Whether a finger on the pages is the selection's: one dragging a handle, or one still down
     * after a long press selected a word. The pages don't pan under it.
     */
    var holding = false
        private set

    private var reading: Job? = null

    /** The end of the words that stays where it is while the other's handle is dragged. */
    private var anchor: Int? = null

    /** How far the letter a dragged handle moves is from the finger, as shares of the page. */
    private var grip = Offset.Zero

    /** The steps TalkBack chooses words by in the text it last chose them in. */
    private var steps: Pair<DrawnText, WordSteps>? = null

    /** Where each page on the screen is, for the menu to find the words on the screen. */
    private val placed = mutableMapOf<Int, LayoutCoordinates>()

    /**
     * Selects the word [at] a spot on [page], as shares of it, or the nearest word if it's on a
     * space or a stop; nothing if the spot is far from the page's text. The finger that pressed is
     * the selection's until it's let go ([letGo]).
     */
    fun selectWordAt(page: Int, at: Offset) {
        holding = true
        select(page) { text ->
            text.at(at.x, at.y, reach = REACH)?.let { letter ->
                val nearest = nearestLetterOrDigit(text.text, letter) ?: letter
                text.wordAt(nearest, locale) ?: nearest..nearest
            }
        }
    }

    /**
     * Selects [page]'s first sentence, as TalkBack's long click does, for it to choose the words
     * from there a sentence or a line at a time ([choose]).
     */
    fun selectFirstSentence(page: Int) {
        select(page) { text -> stepsIn(text).sentences.firstOrNull() }
    }

    /** Selects [range] of the text the words are selected in, as one of TalkBack's steps does. */
    fun choose(range: IntRange) {
        words = words?.copy(range = range)
    }

    /** The steps TalkBack chooses words by in [text], kept while they're chosen in it. */
    fun stepsIn(text: DrawnText): WordSteps =
        steps?.takeIf { it.first === text }?.second
            ?: WordSteps(text.text).also { steps = text to it }

    /** Selects the [range] of [page]'s text that [choose] picks once it's read, if any. */
    private fun select(page: Int, choose: (DrawnText) -> IntRange?) {
        reading?.cancel()
        reading = scope.launch {
            val kept = words?.takeIf { it.page == page }?.text
            val text = kept ?: texts.drawnOn(page) ?: return@launch
            words = choose(text)?.let { SelectedWords(page, text, it) }
        }
    }

    /**
     * A finger takes hold of [end]'s handle [at] a spot on the page, as shares of it: the end's
     * letter follows it as it's dragged ([dragTo]), and the other end stays put.
     */
    fun grab(end: SelectionEnd, at: Offset) {
        val now = words ?: return
        val letter = if (end == SelectionEnd.Start) now.range.first else now.range.last
        anchor = if (end == SelectionEnd.Start) now.range.last else now.range.first
        val box = now.text.boxesOf(letter..letter).firstOrNull()
        grip =
            box?.let { Offset((it.left + it.right) / 2, (it.top + it.bottom) / 2) - at }
                ?: Offset.Zero
        holding = true
    }

    /**
     * Moves the end taken hold of to the letter under the finger [at] a spot on the page: the words
     * run from it to the other end, whichever comes first.
     */
    fun dragTo(at: Offset) {
        val fixed = anchor ?: return
        val now = words ?: return
        val spot = at + grip
        val letter = now.text.at(spot.x, spot.y) ?: return
        val range = minOf(fixed, letter)..maxOf(fixed, letter)
        if (range != now.range) words = now.copy(range = range)
    }

    /** The finger that was the selection's is lifted. */
    fun letGo() {
        anchor = null
        holding = false
    }

    /** Puts the words away, and any still being found. */
    fun putAway() {
        reading?.cancel()
        words = null
        letGo()
    }

    /** Says where [page] is on the screen, as it's placed. */
    fun placed(page: Int, coordinates: LayoutCoordinates) {
        placed.values.removeAll { !it.isAttached }
        placed[page] = coordinates
    }

    /**
     * The words as the menu looks at them: where they are, in pixels from the window's corner, and
     * which they are; null while there are none, or their page has gone from the screen, as other
     * pages took its place.
     */
    fun look(): SelectionLook<SelectedWords>? {
        val now = words ?: return null
        val page = placed[now.page]?.takeIf { it.isAttached } ?: return null
        val box = now.lines.reduceOrNull(PageBox::union) ?: return null
        val width = page.size.width
        val height = page.size.height
        val topLeft = page.localToWindow(Offset(box.left * width, box.top * height))
        val bottomRight = page.localToWindow(Offset(box.right * width, box.bottom * height))
        return SelectionLook(Rect(topLeft, bottomRight), now)
    }

    private companion object {
        /** How far from the page's text a long press can be, as a share of the page, and select. */
        const val REACH = 0.05f
    }
}

/**
 * The letter or digit in [text] nearest [offset], the earlier of two as near; null if it has none.
 */
private fun nearestLetterOrDigit(text: String, offset: Int): Int? =
    (0..maxOf(offset, text.length - offset))
        .asSequence()
        .flatMap { distance -> sequenceOf(offset - distance, offset + distance) }
        .firstOrNull { it in text.indices && text[it].isLetterOrDigit() }
