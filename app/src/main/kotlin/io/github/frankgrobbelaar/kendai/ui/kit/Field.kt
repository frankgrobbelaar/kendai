package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * A labelled one-line field, as on the design's forms: the label above, (optional) after it if it
 * is, and a hint below where one helps. A [secret] field hides what's typed, with a button to show
 * it; a [paragraphs] one takes several lines, growing as they're typed. The label and hint are part
 * of the field, so TalkBack knows the field by them. The keyboard's action key does
 * [onKeyboardAction], where there's one.
 */
@Composable
fun KendaiField(
    label: String,
    state: TextFieldState,
    modifier: Modifier = Modifier,
    optional: Boolean = false,
    hint: String? = null,
    placeholder: String? = null,
    secret: Boolean = false,
    inputTransformation: InputTransformation? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null,
    paragraphs: Boolean = false,
) {
    var shown by rememberSaveable { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val fieldModifier =
        modifier.fillMaxWidth().bringIntoViewRequester(rememberWholeInSight(focused))
    val colors = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface)
    val decorator = TextFieldDecorator { field ->
        FieldFrame(label, optional, hint, focused, paragraphs) {
            Box(Modifier.weight(1f).padding(start = INSET, end = if (secret) 0.dp else INSET)) {
                if (state.text.isEmpty() && placeholder != null) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                    )
                }
                field()
            }
            if (secret) ShowButton(shown = shown, onClick = { shown = !shown })
        }
    }
    if (secret) {
        // Accessibility services get dots for a hidden password, as from Android's own password
        // fields, rather than the password itself; TalkBack can still type in it and move through
        // it.
        val dots = if (shown) null else AnnotatedString(DOT.repeat(state.text.length))
        BasicSecureTextField(
            state = state,
            modifier =
                fieldModifier.then(
                    if (dots == null) Modifier else Modifier.semantics { editableText = dots }
                ),
            inputTransformation = inputTransformation,
            textStyle = textStyle,
            keyboardOptions =
                keyboardOptions.copy(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                ),
            onKeyboardAction = onKeyboardAction,
            interactionSource = interaction,
            cursorBrush = SolidColor(colors.primary),
            decorator = decorator,
            textObfuscationMode =
                if (shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        )
    } else {
        BasicTextField(
            state = state,
            modifier = fieldModifier,
            inputTransformation = inputTransformation,
            textStyle = textStyle,
            keyboardOptions = keyboardOptions,
            onKeyboardAction = onKeyboardAction,
            lineLimits = if (paragraphs) PARAGRAPHS else TextFieldLineLimits.SingleLine,
            interactionSource = interaction,
            cursorBrush = SolidColor(colors.primary),
            decorator = decorator,
        )
    }
}

/**
 * How wide a field must be for [text] to show whole in it, at the size the user chose for text: its
 * width as typed, with the room either side of it and the cursor after it. For a field a few
 * characters wide, such as a port's, as large text would push the first of them out of sight.
 */
@Composable
fun fieldWidthFor(text: String): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    return remember(measurer, text, style, density) {
        val typed = with(density) { measurer.measure(text, style).size.width.toDp() }
        typed + INSET * 2 + CURSOR
    }
}

/**
 * What brings a field into sight whole, label to hint, once the keyboard is still while it's
 * [focused]: the keyboard hides what it comes up over, and a text field brings back only its
 * cursor.
 */
@Composable
private fun rememberWholeInSight(focused: Boolean): BringIntoViewRequester {
    val whole = remember { BringIntoViewRequester() }
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(focused) {
        if (focused) {
            snapshotFlow { keyboard.getBottom(density) }
                .collectLatest {
                    delay(KEYBOARD_STILL_MILLIS)
                    whole.bringIntoView()
                }
        }
    }
    return whole
}

/** The label, the box the text sits in, and the hint. */
@Composable
private fun FieldFrame(
    label: String,
    optional: Boolean,
    hint: String?,
    focused: Boolean,
    paragraphs: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val optionalNote = stringResource(R.string.field_optional)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text =
                buildAnnotatedString {
                    append(label)
                    if (optional) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Normal)) {
                            append(" $optionalNote")
                        }
                    }
                },
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    // Grows with the text, as large text is taller than 48 dp.
                    .heightIn(min = 48.dp)
                    .clip(WashiCorners.Button)
                    .background(colors.surfaceContainer)
                    .border(
                        width = Washi.ruleWidth,
                        color = if (focused) colors.primary else colors.outlineVariant,
                        shape = WashiCorners.Button,
                    )
                    // Lines of paragraphs keep off the box's top and bottom, as one line is
                    // centred in it.
                    .padding(vertical = if (paragraphs) 12.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ShowButton(shown: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier.size(44.dp)) {
        Icon(
            imageVector = if (shown) KendaiIcons.EyeOff else KendaiIcons.Eye,
            contentDescription =
                stringResource(
                    if (shown) R.string.field_hide_password else R.string.field_show_password
                ),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * What a hidden password's characters are to accessibility services, as Android's own show them.
 */
private const val DOT = "\u2022"

/** A field for paragraphs: four lines before anything's typed, growing as they are. */
private val PARAGRAPHS = TextFieldLineLimits.MultiLine(minHeightInLines = 4)

/** The room between a field's box and the text in it, at either side. */
private val INSET = 14.dp

/** How wide a field's cursor is, as Compose draws it. */
private val CURSOR = 2.dp

/** How long the keyboard's height stays the same before it's taken to have stopped moving. */
private const val KEYBOARD_STILL_MILLIS = 100L
