package io.github.frankgrobbelaar.kendai.ui.reader

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect as ScreenRect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.core.net.toUri
import androidx.core.view.children
import androidx.core.view.drawToBitmap
import io.github.frankgrobbelaar.kendai.speech.CSS_SELECTOR
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url

// Readium's reader says how far through a chapter the page is, not what's on it, and going anywhere
// hides the page until it's there. So these ask the page itself, and turn it: the web view Readium
// shows a chapter in, which runs the scripts below and scrolls as Readium turns its pages. Its
// scripts see the page as it was last drawn, a moment behind a turn or a scroll, so it's asked once
// it has drawn where it is.

/**
 * Where the first text on the screen is in the text of the chapter at [href], from the page that
 * shows it among this view's: how many letters, counting anything but spaces, come before it in the
 * chapter's body. Null if no page on the screen shows the chapter or none of its text.
 */
internal suspend fun View.firstLetterOnScreen(href: Url): Int? {
    val page = webViewShowing(href) ?: return null
    page.drawn()
    val shown = page.shownPart() ?: return null
    val letter = page.answer("$FIRST_LETTER(${shown.first}, ${shown.last})")
    return letter?.toIntOrNull()?.takeIf { it >= 0 }
}

/**
 * The first words on the screen of the chapter at [href], from the page that shows it among this
 * view's, as many as a bookmark keeps to be known by; empty if no page on the screen shows the
 * chapter or none of its text.
 */
internal suspend fun View.wordsOnScreen(href: Url): String {
    val page = webViewShowing(href) ?: return ""
    page.drawn()
    val shown = page.shownPart() ?: return ""
    val words = page.answer("$FIRST_WORDS(${shown.first}, ${shown.last}, $EXCERPT_LETTERS)")
    // The page answers a string as JSON, or null if it has nothing to say.
    val text = words?.takeIf { it.startsWith('"') }?.let { JSONTokener(it).nextValue() as? String }
    return excerptOf(text.orEmpty())
}

/**
 * Brings the start of [sentence] onto the screen at once, as a page turn does, by turning or
 * scrolling the page that shows its chapter among this view's, as far as it takes; [scrolls] says
 * which. False if no page on the screen shows the chapter, or the sentence can't be found on it.
 */
internal suspend fun View.showSentence(sentence: Locator, scrolls: Boolean): Boolean {
    val page = webViewShowing(sentence.href) ?: return false
    val away = page.away(sentence, scrolls) ?: return false
    if (scrolls) page.scrollBy(0, away) else page.scrollBy(away * page.width, 0)
    return true
}

/** How far [sentence] is from the screen, as [SENTENCE_AWAY] says; null if it can't say. */
private suspend fun WebView.away(sentence: Locator, scrolls: Boolean): Int? {
    drawn()
    val shown = shownPart() ?: return null
    val paragraph = sentence.locations.otherLocations[CSS_SELECTOR] as? String
    val text = sentence.text
    val script =
        "$SENTENCE_AWAY(${js(paragraph)}, ${js(text.before)}, ${js(text.highlight)}, $scrolls, " +
            "${shown.first}, ${shown.last})"
    return answer(script)?.toDoubleOrNull()?.roundToInt()
}

/**
 * Text selected on a page: its [box] on the screen, in pixels from the window's corner, and how far
 * through its chapter's text it starts, from 0 to 1.
 */
internal class SelectionOnScreen(val box: ScreenRect, val progression: Double)

/**
 * Where the text selected on the page that shows the chapter at [href], among this view's, is. Null
 * if no page on the screen shows the chapter, or nothing is selected on it. Readium says where a
 * selection is too, but as if the text were its usual size, which it isn't once the reader picks
 * another.
 */
internal suspend fun View.selectionOnScreen(href: Url): SelectionOnScreen? {
    val page = webViewShowing(href) ?: return null
    val answer = page.answer(SELECTION) ?: return null
    val numbers = JSONTokener(answer).nextValue() as? JSONArray ?: return null
    if (numbers.length() != SELECTION_NUMBERS) return null
    val (left, top, right, bottom, progression) = List(SELECTION_NUMBERS, numbers::getDouble)
    val (x, y) = IntArray(2).also(page::getLocationInWindow)
    return SelectionOnScreen(
        box =
            ScreenRect(
                left = x + left.toFloat(),
                top = y + top.toFloat(),
                right = x + right.toFloat(),
                bottom = y + bottom.toFloat(),
            ),
        progression = progression,
    )
}

/** A picture of the page as it was on the screen, and where it was from the screen's corner. */
@Immutable internal class PagePicture(val image: ImageBitmap, val at: IntOffset)

/**
 * A picture of the page on the screen among this view's, as it is now; null if there's none. It's
 * placed from this view's corner.
 */
internal fun View.pictureOfPage(): PagePicture? {
    val page = pageOnScreen() ?: return null
    val at = IntArray(2).also(page::getLocationInWindow)
    val corner = IntArray(2).also(::getLocationInWindow)
    return PagePicture(
        image = page.drawToBitmap().asImageBitmap(),
        at = IntOffset(at[0] - corner[0], at[1] - corner[1]),
    )
}

/** Waits for the page on the screen among this view's to draw where it is now. */
internal suspend fun View.pageDrawn() {
    pageOnScreen()?.drawn()
}

/** The web view among this view's that's on the screen, showing the page. */
private fun View.pageOnScreen(): WebView? =
    webViews().firstOrNull { it.isShown && it.getLocalVisibleRect(Rect()) }

/**
 * The web view among this view's that shows the chapter at [href]. Readium keeps the chapters
 * either side of the one on the screen ready, off it.
 */
private fun View.webViewShowing(href: Url): WebView? =
    webViews().firstOrNull {
        it.isShown && it.url.orEmpty().toUri().path?.endsWith("/${href.path}") == true
    }

/** The web views among this view's: Readium's reader shows each chapter in one. */
private fun View.webViews(): Sequence<WebView> =
    when (this) {
        is WebView -> sequenceOf(this)
        is ViewGroup -> children.flatMap { it.webViews() }
        else -> emptySequence()
    }

/**
 * The part of the page on the screen, from its top edge to its bottom one, in pixels down the web
 * view; null if none of it is on the screen.
 */
private fun WebView.shownPart(): IntRange? {
    val shown = Rect()
    if (!getLocalVisibleRect(shown) || shown.isEmpty) return null
    // From the top of the web view rather than of its scrolled content.
    return shown.top - scrollY..shown.bottom - scrollY
}

/**
 * Waits for the page to draw where it is now, as it may take a moment to after it's turned or
 * scrolled, or laid out again; but no longer than it may take to answer.
 */
private suspend fun WebView.drawn() {
    withTimeoutOrNull(ANSWER_MILLIS) {
        suspendCancellableCoroutine { drawn ->
            postVisualStateCallback(
                0,
                object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) = drawn.resume(Unit)
                },
            )
        }
    }
}

/** What the page answers to [script], as JSON; null if it doesn't in time. */
private suspend fun WebView.answer(script: String): String? =
    withTimeoutOrNull(ANSWER_MILLIS) {
        suspendCancellableCoroutine { answer -> evaluateJavascript(script) { answer.resume(it) } }
    }

/** [text] as a string in a script, or null. */
private fun js(text: String?): String = text?.let(JSONObject::quote) ?: "null"

/**
 * Counts the letters before the first text on the screen, of the page between [top] and [bottom]
 * pixels down it, or answers -1 if none is; a line is on the screen once most of it is, as a sliver
 * of one at its edge can't be read. The text is in reading order, so the first that's on the screen
 * is the page's first, even when it runs on from the page before: Readium lays a chapter's pages
 * out side by side and slides the one on the screen into view, or scrolls through it. A script or
 * style in the body has no text to read aloud, as Readium's speech reader sees it. The screen's
 * pixels are the page's times its pixel ratio.
 */
private val FIRST_LETTER =
    """
    (function (top, bottom) {
      var ratio = window.devicePixelRatio;
      var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
      var range = document.createRange();
      var letters = 0;
      for (var text = walker.nextNode(); text; text = walker.nextNode()) {
        var parent = text.parentNode.localName;
        if (parent === "script" || parent === "style") continue;
        var count = text.data.replace(/\s+/g, "").length;
        if (count === 0) continue;
        range.selectNodeContents(text);
        var boxes = range.getClientRects();
        for (var i = 0; i < boxes.length; i++) {
          var box = boxes[i];
          var middle = (box.top + box.bottom) / 2 * ratio;
          if (box.width > 0 && box.right > 0 && box.left < window.innerWidth &&
              middle > top && middle < bottom) return letters;
        }
        letters += count;
      }
      return -1;
    })
    """
        .trimIndent()

/**
 * The text on the screen of the page between [top] and [bottom] pixels down it, from its first
 * letter there, running on through what follows till there's more than [most] letters of it, or
 * empty if none is on the screen. Which text is on the screen is found as for [FIRST_LETTER];
 * within the text that runs on to the screen from the page before, a letter at a time. Text runs on
 * as it reads: a word set in italics or a link stays whole, while a new paragraph or line, or a
 * line break, starts after a space. A floated drop cap counts as part of its word.
 */
private val FIRST_WORDS =
    """
    (function (top, bottom, most) {
      var ratio = window.devicePixelRatio;
      function onScreen(box) {
        var middle = (box.top + box.bottom) / 2 * ratio;
        return box.width > 0 && box.right > 0 && box.left < window.innerWidth &&
            middle > top && middle < bottom;
      }
      function blockOf(text) {
        var element = text.parentElement;
        for (; element && element !== document.body; element = element.parentElement) {
          var style = getComputedStyle(element);
          if (style.cssFloat === "none" && style.display.indexOf("inline") !== 0 &&
              style.display !== "contents") return element;
        }
        return document.body;
      }
      var walker =
          document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
      var range = document.createRange();
      var words = null;
      var block = null;
      var broken = false;
      for (var node = walker.nextNode(); node; node = walker.nextNode()) {
        if (node.nodeType !== Node.TEXT_NODE) {
          if (node.localName === "br") broken = true;
          continue;
        }
        var text = node;
        var parent = text.parentNode.localName;
        if (parent === "script" || parent === "style") continue;
        if (words === null) {
          if (!/\S/.test(text.data)) continue;
          range.selectNodeContents(text);
          var boxes = range.getClientRects();
          var shown = false;
          for (var i = 0; i < boxes.length && !shown; i++) shown = onScreen(boxes[i]);
          if (!shown) continue;
          var start = 0;
          for (; start < text.data.length - 1; start++) {
            if (!/\S/.test(text.data[start])) continue;
            range.setStart(text, start);
            range.setEnd(text, start + 1);
            if (onScreen(range.getBoundingClientRect())) break;
          }
          words = text.data.substring(start);
          block = blockOf(text);
        } else {
          var next = blockOf(text);
          words += (broken || next !== block ? " " : "") + text.data;
          block = next;
        }
        broken = false;
        if (words.replace(/\s+/g, " ").length > most) break;
      }
      return words === null ? "" : words;
    })
    """
        .trimIndent()

/**
 * How far a sentence is from the screen. Turning pages, it's how many pages its start is to the
 * right, or to the left if less than none. Scrolling, it's how many pixels from the top of the part
 * on the screen, between [top] and [bottom] pixels down the page, to the sentence's first line, or
 * up if less than none; none if the sentence is all on the screen, so a sentence running off the
 * foot of it is brought up. The screen's pixels are the page's times its pixel ratio; they're
 * counted on the screen so that a page made shorter that hasn't yet heard of it still answers
 * right. The sentence is found by its text, but for spaces, in its paragraph, after the text that
 * comes before it there; or anywhere in the chapter, should its paragraph not hold it. Null if it
 * isn't found, or isn't level with the screen, as in a book written top to bottom.
 */
private val SENTENCE_AWAY =
    """
    (function (selector, before, highlight, scrolls, top, bottom) {
      function squeezed(text) { return (text || "").replace(/\s+/g, ""); }
      var wanted = squeezed(highlight);
      var context = squeezed(before);
      function find(element) {
        var text = "";
        var places = [];
        var walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);
        for (var node = walker.nextNode(); node; node = walker.nextNode()) {
          for (var i = 0; i < node.data.length; i++) {
            if (/\S/.test(node.data[i])) {
              text += node.data[i];
              places.push([node, i]);
            }
          }
        }
        var at = context ? text.indexOf(context + wanted) : -1;
        at = at >= 0 ? at + context.length : text.indexOf(wanted);
        return at >= 0 ? [places[at], places[at + wanted.length - 1]] : null;
      }
      function boxOf(place) {
        var range = document.createRange();
        range.setStart(place[0], place[1]);
        range.setEnd(place[0], place[1] + 1);
        return range.getBoundingClientRect();
      }
      if (!wanted) return null;
      var paragraph = selector ? document.querySelector(selector) : null;
      var found = (paragraph && find(paragraph)) || find(document.body);
      if (!found) return null;
      var first = boxOf(found[0]);
      var width = window.innerWidth;
      var height = window.innerHeight;
      var ratio = window.devicePixelRatio;
      if (scrolls) {
        if (first.right <= 0 || first.left >= width) return null;
        var last = boxOf(found[1]);
        var inView = first.top * ratio >= top && last.bottom * ratio <= bottom;
        return inView ? 0 : first.top * ratio - top;
      }
      if (first.bottom <= 0 || first.top >= height) return null;
      return Math.floor(first.left / width);
    })
    """
        .trimIndent()

/**
 * Where the text selected on the page is: its box, left, top, right and bottom, in the screen's
 * pixels from the page's corner, and how far through the chapter's text it starts, by the letters
 * before it, counting anything but spaces; or null if nothing is selected. The screen's pixels are
 * the page's times its pixel ratio.
 */
private val SELECTION =
    """
    (function () {
      var selection = window.getSelection();
      if (!selection || selection.rangeCount === 0 || selection.isCollapsed) return null;
      var range = selection.getRangeAt(0);
      var box = range.getBoundingClientRect();
      var before = document.createRange();
      before.setStart(document.body, 0);
      before.setEnd(range.startContainer, range.startOffset);
      var letters = before.toString().replace(/\s+/g, "").length;
      var all = document.body.textContent.replace(/\s+/g, "").length;
      var ratio = window.devicePixelRatio;
      return [box.left * ratio, box.top * ratio, box.right * ratio, box.bottom * ratio,
          all > 0 ? Math.min(letters / all, 1) : 0];
    })()
    """
        .trimIndent()

/** How many numbers [SELECTION] answers with. */
private const val SELECTION_NUMBERS = 5

/** How long the page has to answer: it may have the whole chapter to look through, but no more. */
private const val ANSWER_MILLIS = 1_000L
