package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * The note sheet, while [noting] says what it's open for: words chosen from the selection's menu,
 * highlighted as it's saved, or one of the book's [highlights], tapped on the page.
 */
@Composable
internal fun NoteSheetFor(
    noting: Noting?,
    highlights: List<HighlightRow>,
    actions: HighlightActions,
    onDismiss: () -> Unit,
) {
    val highlight = notedRow(noting, highlights, actions) ?: return
    when (noting) {
        is Noting.Words ->
            NoteSheet(
                highlight = highlight,
                onSave = { colour, note -> actions.add(noting.locator, colour, note) },
                onDismiss = onDismiss,
                typing = true,
            )
        is Noting.Highlighted ->
            NoteSheet(
                highlight = highlight,
                onSave = { colour, note -> actions.edit(highlight.id, colour, note) },
                onDismiss = onDismiss,
                onRemove = { actions.remove(highlight.id) },
            )
        null -> Unit
    }
}

/**
 * A highlight's note in a sheet, as on the design's reading-tools board, which Save and Cancel put
 * away, as [NoteForm] has it. Opened for new words, it's [typing] the note at once.
 */
@Composable
internal fun NoteSheet(
    highlight: HighlightRow,
    onSave: (HighlightColour, String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    typing: Boolean = false,
    onRemove: (() -> Unit)? = null,
) {
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        NoteForm(
            highlight = highlight,
            onSave = { colour, note ->
                onSave(colour, note)
                onDismiss()
            },
            onCancel = onDismiss,
            typing = typing,
            onRemove =
                onRemove?.let { remove ->
                    {
                        remove()
                        onDismiss()
                    }
                },
        )
    }
}

/**
 * A highlight's note: the words it belongs to, with their chapter and page, their colour, and the
 * reader's note, which Save keeps, with the colour, and Cancel doesn't. A highlight made already
 * can be removed too, by [onRemove]. [typing] puts the keyboard up for the note at once. E-ink has
 * no colours, so there the colour can't be chosen.
 */
@Composable
internal fun NoteForm(
    highlight: HighlightRow,
    onSave: (HighlightColour, String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    typing: Boolean = false,
    onRemove: (() -> Unit)? = null,
) {
    var colour by rememberSaveable(highlight.id) { mutableStateOf(highlight.colour) }
    val note = rememberTextFieldState(highlight.note)
    Column(
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = stringResource(R.string.reader_note),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Text(
                text = whereOf(highlight),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Passage(highlight.words, colour)
        if (!Washi.eink) ColourChoice(colour, onChoose = { colour = it })
        NoteField(note = note, typing = typing)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RuleButton(
                text = stringResource(R.string.cancel),
                onClick = onCancel,
                modifier = Modifier.weight(1f),
            )
            InkButton(
                text = stringResource(R.string.save),
                onClick = { onSave(colour, note.text.toString()) },
                modifier = Modifier.weight(1f),
            )
        }
        if (onRemove != null) {
            LinkButton(
                text = stringResource(R.string.reader_highlight_remove),
                onClick = onRemove,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

/** The highlighted [words], quoted in their [colour] with a seal rule beside them. */
@Composable
private fun Passage(words: String, colour: HighlightColour) {
    val colors = MaterialTheme.colorScheme
    val eink = Washi.eink
    val rule = if (eink) colors.onSurface else colors.primary
    val ruleWidth = if (eink) 2.dp else 3.dp
    Text(
        text = words,
        style = QUOTE,
        maxLines = 6,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier.fillMaxWidth()
                .background(
                    if (eink) Color.Transparent else colour.soft(),
                    RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp),
                )
                .drawBehind {
                    val x = ruleWidth.toPx() / 2
                    drawLine(rule, Offset(x, 0f), Offset(x, size.height), ruleWidth.toPx())
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

/** The four colours, the [chosen] one ringed; [onChoose] takes another. */
@Composable
private fun ColourChoice(chosen: HighlightColour, onChoose: (HighlightColour) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.selectableGroup()) {
        Text(
            text = stringResource(R.string.reader_colour),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        for (colour in HighlightColour.entries) {
            val name = stringResource(colour.label)
            Box(
                modifier =
                    Modifier.size(48.dp)
                        .selectable(
                            selected = colour == chosen,
                            role = Role.RadioButton,
                            onClick = { onChoose(colour) },
                        )
                        .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                val ring = if (colour == chosen) colors.onSurface else Color.Transparent
                // A ring clear of the swatch, as the design has the chosen colour.
                Box(Modifier.size(32.dp).border(2.dp, ring, CircleShape).padding(4.dp)) {
                    Swatch(colour, Modifier.size(24.dp))
                }
            }
        }
    }
}

/**
 * Where the note is written, under "Your note": a few lines high, ringed in seal. [typing] puts the
 * keyboard up at once.
 */
@Composable
private fun NoteField(note: TextFieldState, typing: Boolean) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    if (typing) LaunchedEffect(focus) { focus.requestFocus() }
    val label = stringResource(R.string.reader_your_note)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        BasicTextField(
            state = note,
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 92.dp)
                    .focusRequester(focus)
                    .border(Washi.ruleWidth, colors.primary, WashiCorners.Button)
                    .semantics { contentDescription = label },
            decorator = { field ->
                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                    field()
                }
            },
        )
    }
}
