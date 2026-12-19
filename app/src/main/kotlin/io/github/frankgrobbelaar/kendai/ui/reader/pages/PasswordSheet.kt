package io.github.frankgrobbelaar.kendai.ui.reader.pages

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * A PDF locked with a password asks for it in a sheet over its desk, or over the library to convert
 * it, as [PasswordForm] has it. Putting the sheet away leaves the PDF, as Back does.
 */
@Composable
internal fun PasswordSheet(
    name: String,
    wrong: Boolean,
    trying: Boolean,
    onOpen: (password: String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    purpose: PasswordFor = PasswordFor.Reading,
) {
    KendaiSheet(onDismiss = onBack, modifier = modifier) {
        PasswordForm(name, wrong, trying, onOpen, onBack, purpose = purpose)
    }
}

/**
 * Asks for the password of the PDF named [name], in a sheet in kendai's look: a lock, what's
 * wanted, for the [purpose] it says, and the field, as the design's add-server board has one, with
 * the keyboard up for it at once; then the button that tries it, Open or Convert, or Back, which
 * leaves the PDF. It says so if the last password tried was [wrong], and while one is [trying],
 * waits for it. The password typed is kept in the field only, never saved: not even as Android
 * stops kendai in the background, so the field is empty again then.
 */
@Composable
internal fun PasswordForm(
    name: String,
    wrong: Boolean,
    trying: Boolean,
    onOpen: (password: String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    purpose: PasswordFor = PasswordFor.Reading,
) {
    val colors = MaterialTheme.colorScheme
    val password = remember { TextFieldState() }
    val ready = password.text.isNotEmpty() && !trying
    val open = { if (ready) onOpen(password.text.toString()) }
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(44.dp).background(colors.primaryContainer, WashiCorners.Button),
            contentAlignment = Alignment.Center,
        ) {
            Icon(KendaiIcons.Lock, contentDescription = null, tint = colors.primary)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.reader_password_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(purpose.ask, name),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        PasswordField(password, onDone = open)
        if (wrong) {
            Text(
                text = stringResource(R.string.reader_password_wrong),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        InkButton(
            text = stringResource(purpose.action),
            onClick = open,
            enabled = ready,
            modifier = Modifier.fillMaxWidth(),
        )
        LinkButton(
            text = stringResource(R.string.back),
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

/**
 * The [password]'s field, under "Password", with the keyboard up for it at once, its own key
 * opening the PDF by [onDone]. The letters are hidden as they're typed, each shown a moment, unless
 * the eye shows them all. The label is part of the field, so TalkBack knows the field by it. The
 * keyboard is asked for a password's keys, so it doesn't learn the password or correct it.
 */
@Composable
private fun PasswordField(password: TextFieldState, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var shown by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    // Accessibility services get dots for a hidden password, as from Android's own password
    // fields, rather than the password itself; TalkBack can still type in it and move through it.
    val dots = if (shown) null else AnnotatedString(DOT.repeat(password.text.length))
    BasicSecureTextField(
        state = password,
        textObfuscationMode =
            if (shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Go,
            ),
        onKeyboardAction = { onDone() },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        modifier =
            Modifier.fillMaxWidth()
                .focusRequester(focus)
                .then(if (dots == null) Modifier else Modifier.semantics { editableText = dots }),
        decorator = { field ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.reader_password),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(start = 14.dp)) { field() }
                    IconToggleButton(checked = shown, onCheckedChange = { shown = it }) {
                        Icon(
                            KendaiIcons.Eye,
                            contentDescription = stringResource(R.string.reader_password_show),
                            tint = if (shown) colors.onSurface else colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        },
    )
}

/** What a hidden password's letters are each read as. */
private const val DOT = "\u2022"
