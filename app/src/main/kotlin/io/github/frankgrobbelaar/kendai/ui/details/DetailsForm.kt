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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import io.github.frankgrobbelaar.kendai.library.Details
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiField
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import java.math.BigDecimal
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
    /** The series, trimmed, numbered only if it has a name; none if its name is blank. */
    val seriesTyped: NewSeries
        get() {
            val name = series.trim()
            return NewSeries(name, number.trim().takeIf { name.isNotEmpty() && it.isNotEmpty() })
        }

    companion object {
        /** The fields as [details] fill them, the number as people write it: 3, not 3.0. */
        fun of(details: Details): DetailsFields =
            DetailsFields(
                title = details.title,
                author = details.author,
                series = details.series,
                number =
                    details.seriesIndex
                        ?.let { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }
                        .orEmpty(),
            )
    }
}

/**
 * The form for a book's details: the details it [has], those [typed] now, what its format has room
 * for, as its [offer] says, and a new [cover], if one's chosen; and whether the picture picked last
 * was [unreadable].
 */
@Immutable
data class DetailsFormState(
    val has: DetailsFields,
    val offer: DetailsOffer,
    val typed: DetailsFields = has,
    val cover: NewCover? = null,
    val unreadable: Boolean = false,
) {
    /** Whether the title's blank, as a book needs one. */
    val titleMissing: Boolean
        get() = typed.title.isBlank()

    /** Whether the number in the series isn't one: 2 or 2.5, or a whole number in FB2. */
    val numberWrong: Boolean
        get() {
            val number = typed.number.trim()
            val numbers = if (offer.wholeNumbers) WHOLE else DECIMAL
            return offer.series && number.isNotEmpty() && !numbers.matches(number)
        }

    /** Whether what's typed can be written. */
    val valid: Boolean
        get() = !titleMissing && !numberWrong

    /**
     * The details changed, to be written: each as typed, trimmed, or null if it's as the book has
     * it or its format has no room for it; null if none has changed.
     */
    val changes: NewDetails?
        get() {
            val title = typed.title.trim().takeIf { it != has.title.trim() }
            val author = typed.author.trim().takeIf { it != has.author.trim() }
            val series = typed.seriesTyped.takeIf { offer.series && it != has.seriesTyped }
            val cover = cover.takeIf { offer.cover != null }
            return NewDetails(title, author, series, cover).takeUnless { it.none }
        }

    private companion object {
        val WHOLE = Regex("""\d+""")
        val DECIMAL = Regex("""\d+(\.\d+)?""")
    }
}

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
        val whole = form.offer.wholeNumbers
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
                inputTransformation = if (whole) WholeNumber else DecimalNumber,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = if (whole) KeyboardType.Number else KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
            )
        }
        if (form.numberWrong) {
            val wrong = if (whole) R.string.details_whole_number else R.string.details_number_wrong
            FormNote(stringResource(wrong))
        }
    }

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
        if (form.unreadable) FormNote(stringResource(R.string.details_unreadable))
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
private fun FormNote(text: String, modifier: Modifier = Modifier) =
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )

/**
 * One of the form's fields, showing [value] and telling [onValueChange] what's typed. It keeps
 * what's typed itself, from [value] when it's first shown.
 */
@Composable
private fun DetailsField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    inputTransformation: InputTransformation? = null,
    keyboardOptions: KeyboardOptions = WORDS,
) {
    val typed = rememberTextFieldState(value)
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    LaunchedEffect(typed) {
        snapshotFlow { typed.text.toString() }.collect { if (it != current) change(it) }
    }
    KendaiField(
        label = label,
        state = typed,
        modifier = modifier,
        hint = hint,
        inputTransformation = inputTransformation,
        keyboardOptions = keyboardOptions,
    )
}

/** A title, an author's name or a series, each word capitalised. */
private val WORDS =
    KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next)

/** A number in FB2, whose schema has whole numbers: anything else typed is turned away. */
private val WholeNumber = InputTransformation {
    if (!asCharSequence().all(Char::isDigit)) revertAllChanges()
}

/** A number, 2 or 2.5: anything but digits and a point typed is turned away. */
private val DecimalNumber = InputTransformation {
    if (!asCharSequence().all { it.isDigit() || it == '.' }) revertAllChanges()
}

private val NUMBER_WIDTH = 96.dp
