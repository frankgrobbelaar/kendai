package io.github.frankgrobbelaar.kendai.ui.convert

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavKey
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.convert.isUtf8
import io.github.frankgrobbelaar.kendai.convert.previewOf
import io.github.frankgrobbelaar.kendai.convert.rankedEncodings
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.File
import java.io.IOException
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Convert to UTF-8 for the guide at [path], with its [fingerprint] and [title], opened from the
 * library's actions, or from the reader for a guide it can't read.
 */
@Serializable
data class ConvertGuide(val fingerprint: String, val path: String, val title: String) : NavKey

/** What Convert to UTF-8 knows of the guide: its start being read, then what it could be. */
sealed interface GuideReading {
    data object Opening : GuideReading

    /** The guide isn't where it was. */
    data object Missing : GuideReading

    /** It's UTF-8 already, so there's nothing to convert. */
    data object Utf8 : GuideReading

    /**
     * The [encodings] the guide could have been written in, likeliest first, and the lines of its
     * [preview], as the [chosen] one reads them.
     */
    @Immutable
    data class Choosing(
        val encodings: ImmutableList<TextEncoding>,
        val chosen: TextEncoding,
        val preview: ImmutableList<String>,
    ) : GuideReading
}

/** Convert to UTF-8 for a guide of [size] bytes: what's known of it, and whether it's [started]. */
@Immutable
data class ConvertGuideUiState(
    val title: String,
    val size: Long = 0,
    val reading: GuideReading = GuideReading.Opening,
    val started: Boolean = false,
)

/**
 * Convert to UTF-8: the encodings a guide could have been written in, guessed from where its bytes
 * beyond ASCII start, a preview of it there as the one chosen reads it, and the job that writes it
 * again in UTF-8. The guide is read from its [file] on the phone: its own, or a server's guide's
 * copy. What's chosen outlives Android closing kendai.
 */
class ConvertGuideViewModel(
    private val book: ConvertGuide,
    private val jobs: Jobs,
    private val saved: SavedStateHandle,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val file: File = File(book.path),
) : ViewModel() {
    private val _state = MutableStateFlow(ConvertGuideUiState(book.title))
    val state: StateFlow<ConvertGuideUiState> = _state.asStateFlow()

    /** The part of the guide the encodings are guessed from, which the preview shows. */
    private var sample = ByteArray(0)
    private var starting = false

    init {
        viewModelScope.launch { open() }
    }

    private suspend fun open() {
        // The encoding chosen before Android closed kendai, if it did.
        val kept = saved.get<String>(CHOSEN)
        val opened =
            withContext(io) {
                try {
                    val sample = sampleOf(file)
                    Opened(sample, file.length(), readingOf(sample, kept))
                } catch (_: IOException) {
                    // Gone, or no longer readable: either way, there's nothing to convert.
                    Opened(ByteArray(0), 0, GuideReading.Missing)
                }
            }
        sample = opened.sample
        _state.update { it.copy(size = opened.size, reading = opened.reading) }
    }

    /** Chooses [encoding], showing the preview as it reads the guide. */
    fun choose(encoding: TextEncoding) {
        saved[CHOSEN] = encoding.name
        // A few kilobytes read again: quick enough to do as it's tapped.
        val preview = previewOf(sample, encoding, PREVIEW_LINES).toImmutableList()
        _state.update { state ->
            val choosing = state.reading as? GuideReading.Choosing ?: return@update state
            state.copy(reading = choosing.copy(chosen = encoding, preview = preview))
        }
    }

    /** Adds the job writing the guide again in UTF-8, from the encoding chosen, once. */
    fun start() {
        val now = _state.value
        val choosing = now.reading as? GuideReading.Choosing ?: return
        if (starting) return
        starting = true
        viewModelScope.launch {
            val guide = JobBook(book.path, book.title, book.fingerprint, now.size)
            jobs.convertGuide(guide, choosing.chosen)
            _state.update { it.copy(started = true) }
        }
    }

    /** The guide's [sample], its [size], and what the sample shows it to be. */
    private class Opened(val sample: ByteArray, val size: Long, val reading: GuideReading)

    companion object {
        private const val CHOSEN = "chosen"

        /** For [book], read from its [copy] on the phone if it's a server's. */
        fun factory(book: ConvertGuide, copy: String? = null) = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as KendaiApplication
                ConvertGuideViewModel(
                    book = book,
                    jobs = application.container.jobs,
                    saved = createSavedStateHandle(),
                    file = File(copy ?: book.path),
                )
            }
        }
    }
}

/**
 * What a guide's [sample] shows: that it's UTF-8 already, or the encodings it could be written in,
 * with the one [kept] from before chosen, or else the likeliest.
 */
private fun readingOf(sample: ByteArray, kept: String?): GuideReading {
    if (isUtf8(sample)) return GuideReading.Utf8
    val encodings = rankedEncodings(sample)
    val chosen = encodings.find { it.name == kept } ?: encodings.first()
    val preview = previewOf(sample, chosen, PREVIEW_LINES)
    return GuideReading.Choosing(encodings.toImmutableList(), chosen, preview.toImmutableList())
}

/**
 * The part of the guide in [file] that shows how it's written: 64 KB from its first byte beyond
 * ASCII, where encodings read differently, and a few kilobytes before it, for the start of its
 * line; or, if it has none, its start, as ASCII reads the same in every encoding but UTF-16.
 */
private fun sampleOf(file: File): ByteArray =
    file.inputStream().use { input ->
        val start = input.readUpTo(SAMPLE)
        var before = ByteArray(0)
        var block = start
        // ASCII's bytes are 0 to 127; the rest are negative.
        var first = block.indexOfFirst { it < 0 }
        while (first < 0 && block.isNotEmpty()) {
            before = block
            block = input.readUpTo(SAMPLE)
            first = block.indexOfFirst { it < 0 }
        }
        if (first < 0) {
            start
        } else {
            val read = before + block
            val from = before.size + first
            // And on to a whole sample's worth past the first byte beyond ASCII.
            read.copyOfRange(maxOf(0, from - LEAD), read.size) + input.readUpTo(first)
        }
    }

private const val SAMPLE = 64 * 1024
private const val LEAD = 4 * 1024
private const val PREVIEW_LINES = 12
