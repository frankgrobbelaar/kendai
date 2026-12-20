package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.speech.GuideSentence
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/**
 * How the guide's lines on the screen are set, each once it's set with its text, so where the voice
 * reads in them can be told exactly, rather than reckoned from how many letters a row holds.
 */
@Stable
internal class SetLines {
    private val set = mutableStateMapOf<Int, TextLayoutResult>()

    /** How line [line] is set, if it's on the screen, or about to come onto it, with its text. */
    operator fun get(line: Int): TextLayoutResult? = set[line]

    fun put(line: Int, layout: TextLayoutResult) {
        set[line] = layout
    }

    fun remove(line: Int) {
        set.remove(line)
    }
}

/**
 * Brings the sentences the voice reads onto the screen, in a guide of [lines] that [scroll] scrolls
 * and [zoom] pans, once the reader has let go of it.
 */
@Stable
internal class GuideFollower(
    private val scroll: GuideScroll,
    private val zoom: GuideZoom,
    private val lines: GuideLines,
) {
    /** How the lines on the screen are set. */
    val set = SetLines()

    /** Whether a finger is on the guide, from the first down until the last is up. */
    var touching by mutableStateOf(false)

    /**
     * How much of the foot of the screen what floats over the guide covers, the way back after a
     * jump, in pixels: a sentence under it isn't all on the screen.
     */
    var covered by mutableIntStateOf(0)

    /**
     * Brings [sentence] onto the screen, unless it's all on it, clear of what floats over its foot
     * ([covered]): its first row comes to the top, unless it's there already, the sentence too long
     * for the screen. Zoomed in, the screen pans to its start, if that's off it, bringing it to the
     * left margin, or to the right edge for words that run right to left. A move the reader is
     * making finishes first, as following would take the guide from under their fingers: a finger
     * on it, a fling or a turn sliding. A sentence on the screen, if only in part, is slid to,
     * unless turns are made at once, as in e-ink; one elsewhere is gone to at once, as near as can
     * be told before its line is set, and then exactly, once it is.
     */
    suspend fun follow(sentence: GuideSentence) {
        awaitStill()
        val line = sentence.line
        val near = scroll.isShowing(line)
        if (!near) {
            val layout = zoom.layout ?: return
            // A line not read yet is a row tall until it is.
            val row = if (lines.kept(line) != null) layout.rowOf(sentence.column) else 0
            scroll.goTo(GuidePlace(line, down = row.toFloat()))
        }
        snapshotFlow { scroll.isShowing(line) && set[line] != null }.first { it }
        awaitStill()
        // How far is measured once a turn being made is done, as it moves the sentence.
        scroll.scrollBy(slide = near) { distanceTo(sentence) }
        panTo(sentence)
    }

    /** Waits for the reader to let go of the guide, for it to stop moving, and to be laid out. */
    private suspend fun awaitStill() {
        snapshotFlow {
            touching ||
                scroll.list.isScrollInProgress ||
                zoom.panning.isScrollInProgress ||
                zoom.layout == null ||
                scroll.where() == null
        }
            .first { !it }
    }

    /**
     * How far down the screen [sentence]'s first row is, to scroll it to the top: 0 if the sentence
     * is all on the screen, clear of what's [covered] at its foot, or its line isn't set.
     */
    private fun distanceTo(sentence: GuideSentence): Int {
        val start = set[sentence.line] ?: return 0
        val top = scroll.topOf(sentence.line)?.plus(start.rowTop(sentence.column)) ?: return 0
        val end = set[sentence.endLine]
        val bottom = end?.let {
            scroll.topOf(sentence.endLine)?.plus(it.rowBottom(sentence.endColumn - 1))
        }
        val shown = top >= 0 && bottom != null && bottom <= scroll.height - covered
        return if (shown) 0 else top
    }

    /** Zoomed in, pans to [sentence]'s start, if it's off the screen. */
    private fun panTo(sentence: GuideSentence) {
        val layout = zoom.layout?.takeIf { it.reach > 0f } ?: return
        val start = set[sentence.line] ?: return
        val at = start.letter(sentence.column)
        val box = start.getBoundingBox(at)
        val left = layout.start + box.left
        val right = layout.start + box.right
        val shown = zoom.pan.coerceIn(0f, layout.reach)
        if (left >= shown && right <= shown + layout.screen) return
        val backwards = start.getBidiRunDirection(at) == ResolvedTextDirection.Rtl
        zoom.panTo(
            if (backwards) layout.acrossAt(right, fromLeft = layout.screen - layout.start)
            else layout.acrossAt(left, fromLeft = layout.start)
        )
    }
}

/**
 * Follows the voice, bringing each sentence it moves to onto the screen as it starts, through
 * [follower]. Each move is followed once, kept as the screen is made anew, so the guide doesn't go
 * back to the sentence after the reader has moved on, as when the phone turns; and a move made
 * while kendai was out of sight is followed as it comes back.
 */
@Composable
internal fun FollowTheVoice(voice: GuideVoice?, follower: GuideFollower) {
    var followed by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(voice, follower) {
        if (voice != null && voice.move != followed) {
            // Followed even if that's cut short, as by the phone turning or a jump, so the guide
            // isn't taken back to it.
            followed = voice.move
            follower.follow(voice.sentence)
        }
    }
}

/** What follows the voice in a guide of [lines], which [scroll] scrolls and [zoom] pans. */
@Composable
internal fun rememberGuideFollower(
    scroll: GuideScroll,
    zoom: GuideZoom,
    lines: GuideLines,
): GuideFollower = remember(scroll, zoom, lines) { GuideFollower(scroll, zoom, lines) }

/**
 * Tells [follower] while a finger is on what this modifies, seeing each before what's under it, so
 * one that's taken by a scroll or a link counts too.
 */
internal fun Modifier.touchedFor(follower: GuideFollower): Modifier =
    pointerInput(follower) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            follower.touching = true
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
            } finally {
                follower.touching = false
            }
        }
    }

/** The letter at [column] of this line, set, or its last letter for one past it. */
private fun TextLayoutResult.letter(column: Int): Int =
    column.coerceIn(0, layoutInput.text.length - 1)

/** How far down this line, set, the top of the row its letter at [column] is on is, in pixels. */
private fun TextLayoutResult.rowTop(column: Int): Int =
    getLineTop(getLineForOffset(letter(column))).roundToInt()

/** How far down this line, set, the foot of the row its letter at [column] is on is, in pixels. */
private fun TextLayoutResult.rowBottom(column: Int): Int =
    getLineBottom(getLineForOffset(letter(column))).roundToInt()
