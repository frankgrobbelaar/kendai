@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.speech.sentencesIn
import org.readium.r2.shared.ExperimentalReadiumApi

/**
 * A PDF page's [text] in the steps TalkBack chooses its words by, as it has no handles to drag: its
 * sentences, as reading aloud splits them, and its lines, as PDFium draws them, each a range of the
 * text without the spaces around it. They're found as they're first asked for.
 */
internal class WordSteps(private val text: String) {
    val sentences: List<IntRange> by lazy {
        // The lines run on, as reading aloud reads them, the text keeping its length.
        val runOn = text.replace('\r', ' ').replace('\n', ' ')
        sentencesIn(language = null).tokenize(runOn).mapNotNull(::trimmed)
    }

    val lines: List<IntRange> by lazy {
        LINE.findAll(text).mapNotNull { trimmed(it.range) }.toList()
    }

    /** The text whole, from its first letter to its last; null if it has none. */
    val whole: IntRange? by lazy { lines.firstOrNull()?.let { it.first..lines.last().last } }

    /** [range] without the spaces it starts or ends with; null if it's all spaces. */
    private fun trimmed(range: IntRange): IntRange? {
        val first = range.firstOrNull { !text[it].isWhitespace() } ?: return null
        return first..range.last { !text[it].isWhitespace() }
    }

    private companion object {
        val LINE = Regex("[^\r\n]+")
    }
}

/** The step after [range]: the first that starts after it ends; null if none does. */
internal fun List<IntRange>.after(range: IntRange): IntRange? = firstOrNull {
    it.first > range.last
}

/** The step before [range]: the last that ends before it starts; null if none does. */
internal fun List<IntRange>.before(range: IntRange): IntRange? = lastOrNull {
    it.last < range.first
}

/** What TalkBack calls choosing a PDF page's words, and how it says the words chosen ([said]). */
internal class ChoosingLabels(
    val select: String,
    val nextSentence: String,
    val previousSentence: String,
    val addSentence: String,
    val nextLine: String,
    val previousLine: String,
    val addLine: String,
    val selectAll: String,
    val said: (words: String) -> String,
)

@Composable
internal fun choosingLabels(): ChoosingLabels {
    val resources = LocalResources.current
    return ChoosingLabels(
        select = stringResource(R.string.reader_select_text),
        nextSentence = stringResource(R.string.reader_select_next_sentence),
        previousSentence = stringResource(R.string.reader_select_previous_sentence),
        addSentence = stringResource(R.string.reader_select_another_sentence),
        nextLine = stringResource(R.string.reader_select_next_line),
        previousLine = stringResource(R.string.reader_select_previous_line),
        addLine = stringResource(R.string.reader_select_another_line),
        selectAll = stringResource(R.string.select_all),
        said = { selectedWords(it, resources) },
    )
}

/**
 * What TalkBack says of the [words] selected: them, or for more than [MOST_SAID], how many, from
 * the first few to the last few, so a page whose text is all selected isn't read again each time
 * TalkBack comes on it.
 */
internal fun selectedWords(words: String, resources: Resources): String {
    val each = words.split(' ').filter(String::isNotEmpty)
    if (each.size <= MOST_SAID) return resources.getString(R.string.reader_words_selected, words)
    return resources.getQuantityString(
        R.plurals.reader_many_words_selected,
        each.size,
        each.size,
        each.take(ENDS_SAID).joinToString(" "),
        each.takeLast(ENDS_SAID).joinToString(" "),
    )
}

/** The most words selected that TalkBack says each of. */
private const val MOST_SAID = 30

/** How many words TalkBack says from each end of more words selected than that. */
private const val ENDS_SAID = 3

/**
 * What TalkBack, and Switch Access, can do with the words of a PDF's [page], as [selection] has
 * them, without handles to drag: the page's long click selects its first sentence, and while the
 * words [selected] are on it, the page says them, or how many, for more than a few
 * ([selectedWords]), and its actions choose the next sentence or line, or the one before, add the
 * next to them, or select the page's text whole, each only while there's one to choose. A comic's
 * page has no [selection].
 */
internal fun Modifier.wordsByStep(
    page: Int,
    selection: PageSelection?,
    selected: SelectedWords?,
    labels: ChoosingLabels,
): Modifier {
    if (selection == null) return this
    val chosen = selected?.takeIf { it.page == page }
    return semantics {
        onLongClick(labels.select) {
            selection.selectFirstSentence(page)
            true
        }
        if (chosen != null) {
            stateDescription = labels.said(chosen.text.wordsOf(chosen.range))
            customActions =
                stepsFrom(chosen.range, selection.stepsIn(chosen.text), labels) {
                    selection.choose(it)
                }
        }
    }
}

/** The actions that choose words a step from those taking [range], each with [choose]. */
private fun stepsFrom(
    range: IntRange,
    steps: WordSteps,
    labels: ChoosingLabels,
    choose: (IntRange) -> Unit,
): List<CustomAccessibilityAction> {
    val sentence = steps.sentences.after(range)
    val line = steps.lines.after(range)
    return listOfNotNull(
            sentence?.let { labels.nextSentence to it },
            steps.sentences.before(range)?.let { labels.previousSentence to it },
            sentence?.let { labels.addSentence to range.first..it.last },
            line?.let { labels.nextLine to it },
            steps.lines.before(range)?.let { labels.previousLine to it },
            line?.let { labels.addLine to range.first..it.last },
            steps.whole?.takeIf { it != range }?.let { labels.selectAll to it },
        )
        .map { (label, words) ->
            CustomAccessibilityAction(label) {
                choose(words)
                true
            }
        }
}
