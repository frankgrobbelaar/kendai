package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.Converter
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import java.nio.charset.Charset
import kotlinx.coroutines.CompletableDeferred

/**
 * Converts FB2 books to EPUB, and guides to UTF-8 or into books, by writing a line, says a file
 * that reads "bad" is damaged, and one that reads "locked:" and a password is locked with it, and
 * can hold on one book until it's let go.
 */
internal class FakeConverter : Converter {
    var holdOn: String? = null
    val converted = mutableListOf<String>()
    private val hold = CompletableDeferred<Unit>()

    fun release() {
        holdOn = null
        hold.complete(Unit)
    }

    override fun targetsOf(format: BookFormat): List<BookFormat> =
        if (format == BookFormat.Fb2) listOf(BookFormat.Epub) else emptyList()

    override suspend fun convert(
        source: File,
        into: BookFormat,
        to: File,
        password: String?,
        progress: (Float) -> Unit,
    ) {
        val text = source.takeIf { it.isFile }?.readText()
        val failure =
            when {
                text == null -> ConvertFailure.Missing
                text == "bad" -> ConvertFailure.Damaged
                text.startsWith(LOCKED) && text.removePrefix(LOCKED) != password ->
                    ConvertFailure.Password
                else -> null
            }
        if (failure != null) throw ConvertException(failure)
        progress(0.5f)
        if (source.name == holdOn) hold.await()
        to.writeText("EPUB of ${source.name}")
        converted += source.name
        progress(1f)
    }

    override suspend fun recode(
        source: File,
        from: TextEncoding,
        to: File,
        progress: (Float) -> Unit,
    ) {
        if (!source.isFile) throw ConvertException(ConvertFailure.Missing)
        to.writeText("UTF-8 of ${source.name}, from ${from.label}")
        converted += source.name
        progress(1f)
    }

    override suspend fun readAsBook(
        guide: File,
        text: File,
        charset: Charset,
        to: File,
        progress: (Float) -> Unit,
    ) {
        if (!text.isFile) throw ConvertException(ConvertFailure.Missing)
        to.writeText("Book of ${guide.name}, from ${text.name} in ${charset.name()}")
        converted += guide.name
        progress(1f)
    }

    companion object {
        /** What a locked book reads, before its password. */
        const val LOCKED = "locked:"
    }
}
