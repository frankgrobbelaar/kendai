package io.github.frankgrobbelaar.kendai.recognition

import com.googlecode.tesseract.android.ResultIterator
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel
import com.googlecode.tesseract.android.TessBaseAPI.PageSegMode
import io.github.frankgrobbelaar.kendai.cleanup.PixelBox
import io.github.frankgrobbelaar.kendai.cleanup.Plane
import io.github.frankgrobbelaar.kendai.cleanup.TextLine
import io.github.frankgrobbelaar.kendai.cleanup.TextRecogniser
import io.github.frankgrobbelaar.kendai.cleanup.Word
import io.github.frankgrobbelaar.kendai.cleanup.isWrittenWithoutSpaces
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/**
 * Tesseract, through tesseract4android, reading pages with its LSTM engine, the only one
 * tessdata_fast's models have, laid out as it finds them. Its lines and words come from walking
 * what it read, the box round each in the page's pixels; a word in Chinese or Japanese, written
 * without spaces, comes as its characters, each in its own box. Closing it lets go of Tesseract and
 * its models.
 */
class TesseractRecogniser
private constructor(private val api: TessBaseAPI, private val heard: Heard) : TextRecogniser {
    override suspend fun read(
        page: Plane,
        dpi: Float,
        progress: (Float) -> Unit,
    ): List<TextLine> =
        withContext(Dispatchers.Default) {
            val reading = coroutineContext.job
            // Tesseract guesses a picture's resolution from its text otherwise.
            api.setVariable(DPI, dpi.roundToInt().coerceIn(LEAST_DPI, MOST_DPI).toString())
            api.setImage(page.levels, page.width, page.height, 1, page.width)
            try {
                // Tesseract asks after each word whether to stop. Told so here, on the thread it
                // reads on, rather than from another while it asks, it stops partway through the
                // page.
                heard.listener = { percent ->
                    if (reading.isActive) progress(percent / PERCENT) else api.stop()
                }
                // Reading the page as hOCR is what tells Tesseract's progress and lets it stop.
                val read = api.getHOCRText(0)
                heard.listener = null
                ensureActive()
                if (read == null) emptyList() else linesRead()
            } finally {
                heard.listener = null
                api.clear()
            }
        }

    override fun close() = api.recycle()

    /** What Tesseract read on the page, line by line, without what it took for marks in specks. */
    private fun linesRead(): List<TextLine> {
        val iterator = api.resultIterator ?: return emptyList()
        try {
            val lines = mutableListOf<TextLine>()
            var words = mutableListOf<Word>()
            iterator.begin()
            do {
                if (iterator.isAtBeginningOf(LINE) && words.isNotEmpty()) {
                    lines += TextLine(words)
                    words = mutableListOf()
                }
                val text = iterator.getUTF8Text(WORD)?.trim()
                if (text != null && worthKeeping(text, iterator.confidence(WORD))) {
                    val word = Word(text, boxOf(iterator, WORD))
                    // A long word's characters spread evenly across its box drift off their own,
                    // so a highlight would too.
                    words +=
                        if (isWrittenWithoutSpaces(text))
                            symbolsOf(iterator).ifEmpty { listOf(word) }
                        else listOf(word)
                }
            } while (iterator.next(WORD))
            if (words.isNotEmpty()) lines += TextLine(words)
            return lines
        } finally {
            iterator.delete()
        }
    }

    /**
     * The characters of the word [iterator] is at, each with its box, leaving it at the last, so
     * the next word is next.
     */
    private fun symbolsOf(iterator: ResultIterator): List<Word> {
        val symbols = mutableListOf<Word>()
        do {
            val text = iterator.getUTF8Text(SYMBOL)?.trim()
            if (!text.isNullOrEmpty()) symbols += Word(text, boxOf(iterator, SYMBOL))
        } while (!iterator.isAtFinalElement(WORD, SYMBOL) && iterator.next(SYMBOL))
        return symbols
    }

    /** The box round what [iterator] is at, at [level], in the page's pixels. */
    private fun boxOf(iterator: ResultIterator, level: Int): PixelBox {
        val (left, top, right, bottom) = iterator.getBoundingBox(level)
        return PixelBox(left, top, right, bottom)
    }

    /**
     * Where Tesseract's progress goes, word by word: to the [listener] for the page it's reading.
     */
    private class Heard : TessBaseAPI.ProgressNotifier {
        @Volatile var listener: ((Int) -> Unit)? = null

        override fun onProgressValues(values: TessBaseAPI.ProgressValues) {
            listener?.invoke(values.percent)
        }
    }

    companion object {
        /** The folder in a recogniser's folder that has the languages' models. */
        const val TESSDATA = "tessdata"

        /** What a language's model is called after its code. */
        const val MODEL = ".traineddata"

        /**
         * Tesseract for the languages with [codes], Tesseract's own, whose models [languages]
         * keeps, each checked first: a [ConvertException] saying there's no language if one of them
         * isn't there or is damaged, or there's no recogniser if Tesseract won't start, short of
         * memory or unable to read a model.
         */
        fun open(languages: Languages, codes: List<String>): TesseractRecogniser {
            languages.check(codes)
            val heard = Heard()
            val api = TessBaseAPI(heard)
            val folder = languages.folder.path
            if (!api.init(folder, codes.joinToString("+"), TessBaseAPI.OEM_LSTM_ONLY)) {
                api.recycle()
                throw ConvertException(ConvertFailure.NoRecogniser)
            }
            // Columns and blocks found as Tesseract's own command does; its API reads a page as
            // one block otherwise.
            api.setPageSegMode(PageSegMode.PSM_AUTO)
            return TesseractRecogniser(api, heard)
        }

        private const val LINE = PageIteratorLevel.RIL_TEXTLINE
        private const val WORD = PageIteratorLevel.RIL_WORD
        private const val SYMBOL = PageIteratorLevel.RIL_SYMBOL
        private const val DPI = "user_defined_dpi"

        /** The resolutions Tesseract believes. */
        private const val LEAST_DPI = 70
        private const val MOST_DPI = 2400
        private const val PERCENT = 100f
    }
}

/**
 * Whether a word Tesseract read is worth keeping: any it's fairly sure of, as specks, rules and the
 * edges of pictures are read as marks otherwise; and any other with a letter or a digit in it, but
 * a short one it's barely sure of, as "Ee" and "iil" are read off photos and borders, though not a
 * Chinese, Japanese or Korean word, which is a character or a few.
 */
internal fun worthKeeping(text: String, confidence: Float): Boolean =
    when {
        text.isBlank() -> false
        confidence >= SURE -> true
        text.codePoints().noneMatch { Character.isLetterOrDigit(it) } -> false
        // Any Chinese character, kana or Hangul in it will do, as in "3日" or "第1章".
        text.codePoints().anyMatch { Character.UnicodeScript.of(it) in FEW_TO_A_WORD } -> true
        else -> confidence >= BARELY_SURE || text.codePointCount(0, text.length) > SHORT
    }

/** How sure Tesseract has to be of a word with no letter or digit, out of 100. */
private const val SURE = 50f

/** How sure it has to be of a short word, out of 100, and the most characters a short one has. */
private const val BARELY_SURE = 20f
private const val SHORT = 3

/** The scripts whose words are a character or a few: Chinese characters, kana and Hangul. */
private val FEW_TO_A_WORD =
    setOf(
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL,
    )
