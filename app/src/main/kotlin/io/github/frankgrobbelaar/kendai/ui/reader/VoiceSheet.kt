package io.github.frankgrobbelaar.kendai.ui.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.SpokenPdf
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.SheetTitle
import io.github.frankgrobbelaar.kendai.ui.kit.deviceWord
import java.util.Locale

/**
 * The voices to read aloud in: the device's own for the book's language, each with a sample of the
 * sentence being read to hear first, as Android doesn't say which are men's or women's, and the way
 * to Android's settings for more.
 */
@Composable
internal fun VoiceSheet(
    speech: SpeechState,
    actions: ReadAloudActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    VoiceChooser(
        language = speech.language,
        voices = speech.voices,
        chosen = speech.voice.id,
        onChoose = actions.choose,
        onSample = actions.sample,
        onStopSample = actions.stopSample,
        onRefresh = actions.refreshVoices,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

/**
 * The device's own [voices] for [language] in a sheet, the [chosen] one marked, each with a sample
 * to hear first ([onSample]), as Android doesn't say which are men's or women's, and the way to
 * Android's settings for more; null while they're being found, which it says. Voices may have been
 * added there since, so they're found again ([onRefresh]) as it opens, and a sample stops
 * ([onStopSample]) as it's put away.
 */
@Composable
internal fun VoiceChooser(
    language: Locale,
    voices: List<VoiceChoice>?,
    chosen: String?,
    onChoose: (VoiceChoice) -> Unit,
    onSample: (VoiceChoice) -> Unit,
    onStopSample: () -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val refresh by rememberUpdatedState(onRefresh)
    LaunchedEffect(Unit) { refresh() }
    KendaiSheet(
        onDismiss = {
            onStopSample()
            onDismiss()
        },
        modifier = modifier,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SheetTitle(stringResource(R.string.read_aloud_voices))
            Text(
                text =
                    stringResource(
                        if (voices == null) R.string.read_aloud_voices_finding
                        else R.string.read_aloud_voices_body,
                        language.displayLanguage,
                        deviceWord(),
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // TalkBack hears the voices found, as the words change, rather than nothing.
                modifier =
                    Modifier.padding(end = 12.dp).semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            Column(Modifier.selectableGroup()) {
                for (voice in voices.orEmpty()) {
                    VoiceRow(
                        voice = voice,
                        chosen = voice.id == chosen,
                        onChoose = { onChoose(voice) },
                        onListen = { onSample(voice) },
                    )
                }
            }
            LinkButton(
                text = stringResource(R.string.read_aloud_more_voices),
                onClick = { openSpeechSettings(context) },
            )
        }
    }
}

/** A voice to choose: a radio button, "Voice 2" over its language and country, and Listen. */
@Composable
private fun VoiceRow(
    voice: VoiceChoice,
    chosen: Boolean,
    onChoose: () -> Unit,
    onListen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(R.string.read_aloud_voice_name, voice.number)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier =
                Modifier.weight(1f)
                    .heightIn(min = 56.dp)
                    .selectable(selected = chosen, role = Role.RadioButton, onClick = onChoose),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RadioButton(
                selected = chosen,
                onClick = null,
                colors =
                    RadioButtonDefaults.colors(
                        selectedColor = colors.primary,
                        unselectedColor = colors.onSurfaceVariant,
                    ),
            )
            Column {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (chosen) FontWeight.Bold else null,
                    color = if (chosen) colors.primary else colors.onSurface,
                )
                Text(
                    text = voice.locale.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onListen) {
            Icon(KendaiIcons.Listen, stringResource(R.string.read_aloud_listen, name))
        }
    }
}

/**
 * Why the book can't be read aloud: no voice on the phone for its language or a speech engine that
 * didn't answer, with the way to Android's text-to-speech settings; or no text to read, and where,
 * as [nothingToRead] says when there's none from where it starts to the end.
 */
@Composable
internal fun ReadAloudTroubleSheet(
    why: ReadAloudTrouble,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    nothingToRead: String = stringResource(R.string.read_aloud_nothing_body),
) {
    val context = LocalContext.current
    val (title, body) =
        when (why) {
            is ReadAloudTrouble.NoVoice ->
                stringResource(R.string.read_aloud_no_voice_title, why.language.displayLanguage) to
                    stringResource(
                        R.string.read_aloud_no_voice_body,
                        why.language.displayLanguage,
                        deviceWord(),
                    )
            ReadAloudTrouble.NoEngine ->
                stringResource(R.string.read_aloud_no_engine_title) to
                    stringResource(R.string.read_aloud_no_engine_body, deviceWord())
            ReadAloudTrouble.NothingToRead ->
                stringResource(R.string.read_aloud_nothing_title) to nothingToRead
            is ReadAloudTrouble.NoTextOn ->
                stringResource(R.string.read_aloud_nothing_title) to
                    stringResource(
                        R.string.read_aloud_no_text_on_body,
                        why.pages.first + 1,
                        why.pages.last + 1,
                    )
            is ReadAloudTrouble.NoTextAfter ->
                stringResource(R.string.read_aloud_stopped_title, why.page + 1) to
                    pluralStringResource(
                        R.plurals.read_aloud_stopped_body,
                        SpokenPdf.MOST_EMPTY_PAGES,
                        SpokenPdf.MOST_EMPTY_PAGES,
                    )
        }
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetTitle(title)
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (why is ReadAloudTrouble.NoVoice || why == ReadAloudTrouble.NoEngine) {
                InkButton(
                    text = stringResource(R.string.read_aloud_open_settings),
                    onClick = {
                        openSpeechSettings(context)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Opens Android's text-to-speech settings, where voices are added and the engine is chosen. Not
 * every phone has that screen where Android keeps it, so failing that, the engine's own screen for
 * adding voices, and failing that, Settings.
 */
private fun openSpeechSettings(context: Context) {
    val ways =
        listOf(
            Intent(TTS_SETTINGS),
            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
            Intent(Settings.ACTION_SETTINGS),
        )
    for (way in ways) {
        try {
            context.startActivity(way)
            return
        } catch (_: ActivityNotFoundException) {
            // On to the next way.
        }
    }
}

/** Android's text-to-speech settings, which it doesn't name in its API. */
private const val TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"
