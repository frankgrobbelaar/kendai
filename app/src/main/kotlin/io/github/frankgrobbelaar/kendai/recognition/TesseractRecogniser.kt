package io.github.frankgrobbelaar.kendai.recognition

import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel
import com.googlecode.tesseract.android.TessBaseAPI.PageSegMode
import io.github.frankgrobbelaar.kendai.cleanup.PixelBox
import io.github.frankgrobbelaar.kendai.cleanup.Plane
import io.github.frankgrobbelaar.kendai.cleanup.TextLine
import io.github.frankgrobbelaar.kendai.cleanup.TextRecogniser
import io.github.frankgrobbelaar.kendai.cleanup.Word
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/**
 * Tesseract, through tesseract4android, reading pages with its LSTM engine, the only one
 * tessdata_fast's models have, laid out as it finds them. Its lines and words come from walking
 * what it read, the box round each in the page's pixels. Closing it lets go of Tesseract and its
 * models.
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
                    val (left, top, right, bottom) = iterator.getBoundingBox(WORD)
                    words += Word(text, PixelBox(left, top, right, bottom))
                }
            } while (iterator.next(WORD))
            if (words.isNotEmpty()) lines += TextLine(words)
            return lines
        } finally {
            iterator.delete()
        }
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
         * Tesseract for [languages], by Tesseract's codes for them, whose models are in [folder]'s
         * tessdata folder: a [ConvertException] saying there's no language if one of them isn't
         * there, or Tesseract can't read it.
         */
        fun open(folder: File, languages: List<String>): TesseractRecogniser {
            val models = File(folder, TESSDATA)
            if (languages.isEmpty() || languages.any { !File(models, "$it$MODEL").isFile }) {
                throw ConvertException(ConvertFailure.NoLanguage)
            }
            val heard = Heard()
            val api = TessBaseAPI(heard)
            if (!api.init(folder.path, languages.joinToString("+"), TessBaseAPI.OEM_LSTM_ONLY)) {
                api.recycle()
                throw ConvertException(ConvertFailure.NoLanguage)
            }
            // Columns and blocks found as Tesseract's own command does; its API reads a page as
            // one block otherwise.
            api.setPageSegMode(PageSegMode.PSM_AUTO)
            return TesseractRecogniser(api, heard)
        }

        private const val LINE = PageIteratorLevel.RIL_TEXTLINE
        private const val WORD = PageIteratorLevel.RIL_WORD
        private const val DPI = "user_defined_dpi"

        /** The resolutions Tesseract believes. */
        private const val LEAST_DPI = 70
        private const val MOST_DPI = 2400
        private const val PERCENT = 100f
    }
}

/**
 * Whether a word Tesseract read is worth keeping: any with a letter or a digit in it, and any other
 * it's fairly sure of, as specks, rules and the edges of pictures are read as marks otherwise.
 */
internal fun worthKeeping(text: String, confidence: Float): Boolean =
    text.isNotBlank() &&
        (text.codePoints().anyMatch { Character.isLetterOrDigit(it) } || confidence >= SURE)

/** How sure Tesseract has to be of a word with no letter or digit, out of 100. */
private const val SURE = 50f
