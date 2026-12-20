package io.github.frankgrobbelaar.kendai.ui.details

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.cleanup.DetailsOffer
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.cleanup.NewDetails
import io.github.frankgrobbelaar.kendai.cleanup.NewSeries
import io.github.frankgrobbelaar.kendai.cleanup.SeriesNumbers
import io.github.frankgrobbelaar.kendai.library.Details
import io.github.frankgrobbelaar.kendai.library.authorLineOf
import io.github.frankgrobbelaar.kendai.library.authorsOfLine
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiField
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlinx.serialization.Serializable

/** A book's details as they're typed into the form: its title, author, series and number in it. */
@Immutable
@Serializable
data class DetailsFields(
    val title: String = "",
    val author: String = "",
    val series: String = "",
    val number: String = "",
) {
    companion object {
        /**
         * The fields as [details] fill them, the number just as the book writes it: every author
         * the book names, if its format writes each [apart], as an EPUB and an FB2 do, on one line,
         * as Edit details has them, "Terry Pratchett, Neil Gaiman"; or else its line of them.
         */
        fun of(details: Details, apart: Boolean = false): DetailsFields =
            DetailsFields(
                details.title,
                if (apart) authorLineOf(details.authors.map { it.name }) else details.author,
                details.series,
                details.seriesNumber,
            )
    }
}

/** Why a picture picked to be a book's cover wasn't taken. */
enum class PictureProblem {
    /** It couldn't be read, or isn't a picture Android draws. */
    Unreadable,

    /** It's bigger than a cover needs to be. */
    TooBig,
}

/**
 * The form for a book's details: the details it [has], those [typed] now, what its format has room
 * for, as its [offer] says, and a new [cover], if one's chosen; and why the picture picked last was
 * [refused], if it was.
 */
@Immutable
data class DetailsFormState(
    val has: DetailsFields,
    val offer: DetailsOffer,
    val typed: DetailsFields = has,
    val cover: NewCover? = null,
    val refused: PictureProblem? = null,
) {
    /** Whether the title's blank, as a book needs one. */
    val titleMissing: Boolean
        get() = typed.title.isBlank()

    /**
     * Whether the number in the series, once it's changed, isn't one as the format numbers them: 2,
     * -1 or 2.5, with a point or a comma; a whole number in FB2; or short text in a comic.
     */
    val numberWrong: Boolean
        get() {
            val number = typed.number.trim()
            return offer.series &&
                numberChanged &&
                number.isNotEmpty() &&
                !offer.numbers.allow(number)
        }

    /** Whether what's typed can be written. */
    val valid: Boolean
        get() = !titleMissing && !numberWrong

    /**
     * The details changed, to be written: each as typed, trimmed, or null if it's as the book has
     * it or its format has no room for it, the authors each on their own if the format writes them
     * [apart][DetailsOffer.apart]; null if none has changed.
     */
    val changes: NewDetails?
        get() {
            val title = typed.title.trim().takeIf { it != has.title.trim() }
            val line = typed.author.trim().takeIf { it != has.author.trim() }
            val authors = line?.takeIf { offer.apart }?.let { authorsOfLine(it).map { it.name } }
            val author = if (authors != null) authors.firstOrNull().orEmpty() else line
            // The others, if there are any now or were before, so one taken off goes.
            val others =
                authors?.drop(1)?.takeIf { it.isNotEmpty() || authorsOfLine(has.author).size > 1 }
            val series = if (offer.series) seriesChanged() else null
            val cover = cover.takeIf { offer.cover != null }
            return NewDetails(title, author, series, cover, others).takeUnless { it.none }
        }

    private val numberChanged: Boolean
        get() = typed.number.trim() != has.number.trim()

    /**
     * The series, its name and its number each only if it's changed, so one left alone stays as the
     * book has it; null if neither has.
     */
    private fun seriesChanged(): NewSeries? {
        val name = typed.series.trim()
        val nameChanged = name != has.series.trim()
        return when {
            // A blank name takes the whole series, its number with it.
            nameChanged && name.isEmpty() -> NewSeries(name = "")
            // A number with no series to be in is nothing to write.
            name.isEmpty() || (!nameChanged && !numberChanged) -> null
            else -> NewSeries(name.takeIf { nameChanged }, writtenNumber.takeIf { numberChanged })
        }
    }

    /** The number as it's written: a comma between its parts as a point, as EPUB has it. */
    private val writtenNumber: String
        get() {
            val number = typed.number.trim()
            return if (offer.numbers == SeriesNumbers.Decimal) number.replace(',', '.') else number
        }
}

/** Whether [number], typed into a series' number, is one as these numbers are written. */
internal fun SeriesNumbers.allow(number: String): Boolean =
    when (this) {
        SeriesNumbers.Decimal -> DECIMAL.matches(number)
        SeriesNumbers.Whole -> WHOLE.matches(number)
        SeriesNumbers.Text -> number.length <= MOST_TEXT
    }

private val WHOLE = Regex("""-?\d+""")
private val DECIMAL = Regex("""-?\d+([.,]\d+)?""")

/**
 * How long a comic's number in its series can be, as 1A, ½ or Annual are, and one kept in kendai.
 */
internal const val MOST_TEXT = 16

/** What the details form asks for, as the user fills it in. */
@Immutable
class DetailsActions(
    /** The fields, as they're typed now. */
    val type: (DetailsFields) -> Unit,
    /** Chooses a new cover: one of a comic's pages, or a picture from the device. */
    val changeCover: () -> Unit,
    /** Keeps the cover the book has. */
    val keepCover: () -> Unit,
    /** The cover chosen, or the book's own if it's null, drawn small; null if there's none. */
    val coverOf: suspend (NewCover?) -> ImageBitmap?,
)

/**
 * The form for a book's details: its title and author, and, where its format has room for them, its
 * series and number in it, and its cover. A PDF says it has no room for a series or a cover. Clean
 * up has it, and Manage books' Edit details will.
 */
@Composable
fun DetailsForm(form: DetailsFormState, actions: DetailsActions, modifier: Modifier = Modifier) {
    val typed = form.typed
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        DetailsField(
            label = stringResource(R.string.details_title),
            value = typed.title,
            onValueChange = { actions.type(typed.copy(title = it)) },
            hint = if (form.titleMissing) stringResource(R.string.details_title_needed) else null,
        )
        DetailsField(
            label = stringResource(R.string.details_author),
            value = typed.author,
            onValueChange = { actions.type(typed.copy(author = it)) },
        )
        if (form.offer.series) SeriesFields(form, actions)
        if (form.offer.cover != null) CoverChoice(form, actions)
        if (!form.offer.series && form.offer.cover == null) {
            FormNote(stringResource(R.string.details_pdf))
        }
    }
}

/** The series and the book's number in it, side by side, saying if the number isn't one. */
@Composable
private fun SeriesFields(
    form: DetailsFormState,
    actions: DetailsActions,
    modifier: Modifier = Modifier,
) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val typed = form.typed
        val numbers = form.offer.numbers
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DetailsField(
                label = stringResource(R.string.details_series),
                value = typed.series,
                onValueChange = { actions.type(typed.copy(series = it)) },
                modifier = Modifier.weight(1f),
            )
            DetailsField(
                label = stringResource(R.string.details_number),
                value = typed.number,
                onValueChange = { actions.type(typed.copy(number = it)) },
                modifier = Modifier.width(NUMBER_WIDTH),
                inputTransformation = TYPED[numbers],
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KEYBOARDS.getValue(numbers),
                        imeAction = ImeAction.Done,
                    ),
            )
        }
        if (form.numberWrong) FormNote(stringResource(WRONG.getValue(numbers)))
    }

/** What each way of numbering lets be typed: digits, a minus first, and a point or a comma. */
private val TYPED =
    mapOf(
        SeriesNumbers.Decimal to typedAs { DECIMAL_TYPED.matches(it) },
        SeriesNumbers.Whole to typedAs { WHOLE_TYPED.matches(it) },
        SeriesNumbers.Text to typedAs { it.length <= MOST_TEXT },
    )

/**
 * Takes what's typed if it's [allowed], on its way to a number, or if it only takes characters
 * away, so a number the book writes in a way that isn't allowed can still be deleted a character at
 * a time.
 */
private fun typedAs(allowed: (CharSequence) -> Boolean) = InputTransformation {
    if (length >= originalText.length && !allowed(asCharSequence())) revertAllChanges()
}

/** A number on its way to being one, as it's typed. */
private val DECIMAL_TYPED = Regex("""-?\d*([.,]\d*)?""")
private val WHOLE_TYPED = Regex("""-?\d*""")

private val KEYBOARDS =
    mapOf(
        SeriesNumbers.Decimal to KeyboardType.Decimal,
        SeriesNumbers.Whole to KeyboardType.Number,
        SeriesNumbers.Text to KeyboardType.Text,
    )

/** What each says when the number typed isn't one. */
private val WRONG =
    mapOf(
        SeriesNumbers.Decimal to R.string.details_number_wrong,
        SeriesNumbers.Whole to R.string.details_whole_number,
        SeriesNumbers.Text to R.string.details_number_long,
    )

/**
 * The cover: the one chosen, or the book's own, small, saying which, to change, or to go back to
 * the book's own; and that the picture picked last can't be read, if it can't.
 */
@Composable
private fun CoverChoice(
    form: DetailsFormState,
    actions: DetailsActions,
    modifier: Modifier = Modifier,
) =
    Column(modifier) {
        val cover = form.cover
        val picture by
            produceState<ImageBitmap?>(null, cover, actions.coverOf) {
                value = actions.coverOf(cover)
            }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CoverThumbnail(picture)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = stringResource(R.string.details_cover),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text =
                        when (cover) {
                            null -> stringResource(R.string.details_cover_own)
                            is NewCover.Page ->
                                stringResource(R.string.details_cover_page, cover.index + 1)
                            is NewCover.Picture -> stringResource(R.string.details_cover_picture)
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinkButton(
                text = stringResource(R.string.details_change),
                onClick = actions.changeCover,
            )
        }
        if (cover != null) {
            LinkButton(
                text = stringResource(R.string.details_keep_cover),
                onClick = actions.keepCover,
            )
        }
        form.refused?.let { FormNote(stringResource(REFUSED.getValue(it))) }
    }

/** A book's cover, small, as a list shows it: [picture], or an empty cover while there's none. */
@Composable
internal fun CoverThumbnail(picture: ImageBitmap?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .size(width = 36.dp, height = 54.dp)
            .clip(WashiCorners.Cover)
            .background(colors.surfaceContainerLowest)
            .border(1.dp, colors.outlineVariant, WashiCorners.Cover)
    ) {
        picture?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/** A line under the fields, as a field's hint is: what's wrong, or what a format can't hold. */
@Composable
internal fun FormNote(text: String, modifier: Modifier = Modifier) =
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )

/**
 * One of the form's fields, showing [value] and telling [onValueChange] what's typed. It keeps
 * what's typed itself, from [value] when it's first shown, and takes a [value] changed from
 * outside, as a number emptied with its series, but not a late echo of what was typed before.
 */
@Composable
internal fun DetailsField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    placeholder: String? = null,
    inputTransformation: InputTransformation? = null,
    keyboardOptions: KeyboardOptions = WORDS,
    paragraphs: Boolean = false,
) {
    val typed = rememberTextFieldState(value)
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    // What's been told, oldest first, whose echoes in [value] may still come.
    val told = remember { mutableListOf<String>() }
    LaunchedEffect(typed) {
        snapshotFlow { typed.text.toString() }
            .collect {
                if (it != current) {
                    told += it
                    change(it)
                }
            }
    }
    LaunchedEffect(value) {
        val echoed = told.indexOf(value)
        if (echoed >= 0) {
            repeat(echoed + 1) { told.removeAt(0) }
        } else if (value != typed.text.toString()) {
            told.clear()
            typed.setTextAndPlaceCursorAtEnd(value)
        }
    }
    KendaiField(
        label = label,
        state = typed,
        modifier = modifier,
        hint = hint,
        placeholder = placeholder,
        inputTransformation = inputTransformation,
        keyboardOptions = keyboardOptions,
        paragraphs = paragraphs,
    )
}

/** A title, an author's name or a series, each word capitalised. */
private val WORDS =
    KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next)

private val NUMBER_WIDTH = 96.dp

/** What the form says of a picture it didn't take. */
private val REFUSED =
    mapOf(
        PictureProblem.Unreadable to R.string.details_unreadable,
        PictureProblem.TooBig to R.string.details_too_big,
    )
