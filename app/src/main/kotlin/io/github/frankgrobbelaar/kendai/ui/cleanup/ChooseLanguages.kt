package io.github.frankgrobbelaar.kendai.ui.cleanup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.TickBox
import io.github.frankgrobbelaar.kendai.ui.settings.LinkSetting
import io.github.frankgrobbelaar.kendai.ui.settings.languagesValue

/**
 * Which of the languages installed Recognise text reads in, under its switch once there's more than
 * one: a row saying which, that asks which to read in, ticked, Done leaving the others out of this
 * job and the next ([onLeaveOut]).
 */
@Composable
internal fun RecognitionLanguages(
    recognition: Recognition,
    onLeaveOut: (codes: Set<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    LinkSetting(
        label = stringResource(R.string.clean_up_languages),
        value = languagesValue(recognition.reads.map { it.name }),
        onClick = { choosing = true },
        modifier = modifier,
    )
    if (choosing) {
        ChooseLanguages(
            recognition = recognition,
            onDone = {
                onLeaveOut(it)
                choosing = false
            },
            onCancel = { choosing = false },
        )
    }
}

/**
 * The languages installed, those Recognise text reads in ticked, at least one; Done says which are
 * left out ([onDone]).
 */
@Composable
private fun ChooseLanguages(
    recognition: Recognition,
    onDone: (leftOut: Set<String>) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val installed = recognition.installed
    // A list, as a set can't be saved for Android closing kendai behind it.
    var ticked by rememberSaveable { mutableStateOf(recognition.reads.map { it.code }) }
    KendaiDialog(
        title = stringResource(R.string.clean_up_languages_title),
        onDismiss = onCancel,
        modifier = modifier,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            InkButton(
                text = stringResource(R.string.done),
                onClick = { onDone(installed.map { it.code }.toSet() - ticked.toSet()) },
                enabled = ticked.isNotEmpty(),
            )
        },
    ) {
        Text(
            text = stringResource(R.string.clean_up_languages_body),
            style = MaterialTheme.typography.bodyMedium,
        )
        Column {
            installed.forEach { language ->
                val on = language.code in ticked
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = on,
                                role = Role.Checkbox,
                                onValueChange = {
                                    ticked =
                                        if (it) ticked + language.code else ticked - language.code
                                },
                            ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    TickBox(on)
                    Text(text = language.name, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
