package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.FullRefresh
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Menu
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.dashedRule
import io.github.frankgrobbelaar.kendai.ui.reader.Justify
import io.github.frankgrobbelaar.kendai.ui.reader.Label
import io.github.frankgrobbelaar.kendai.ui.reader.LookActions
import io.github.frankgrobbelaar.kendai.ui.reader.MarginsChoice
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudTroubleSheet
import io.github.frankgrobbelaar.kendai.ui.reader.SpacingChoice
import io.github.frankgrobbelaar.kendai.ui.reader.ThemeTiles
import io.github.frankgrobbelaar.kendai.ui.reader.VoiceChooser
import io.github.frankgrobbelaar.kendai.ui.reader.isForward
import io.github.frankgrobbelaar.kendai.ui.reader.left
import io.github.frankgrobbelaar.kendai.ui.reader.right
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

@Composable
fun ReadingDefaultsRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReadingDefaultsViewModel = viewModel(factory = ReadingDefaultsViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Voices, or a speech engine, can be added in Android's settings: look again on coming back.
    LifecycleResumeEffect(viewModel) {
        viewModel.checkVoices()
        onPauseOrDispose {}
    }
    ReadingDefaultsScreen(
        state = state,
        onBack = onBack,
        onScrolling = viewModel::setScrolling,
        onTapSides = viewModel::setTapSides,
        onFullRefresh = viewModel::setFullRefresh,
        onVolumeTurnsPages = viewModel::setVolumeTurnsPages,
        onScreenOn = viewModel::setScreenOn,
        lookActions = viewModel.look.actions,
        voiceActions = viewModel.voiceActions,
        modifier = modifier,
    )
}

/**
 * Settings › Reading defaults, as on the design's settings board: the look of every reflowed book,
 * which the Appearance sheet sets too; pages or scrolling for books and PDFs, which a book can
 * still change on its own; what a tap at each side of the page does; the volume keys turning pages;
 * the kinds of book that keep the screen on; and the voice books in the device's language are read
 * aloud in. In e-ink mode, which is black on white, every book turns pages, so there are no themes
 * or scrolling to choose, and how often the screen is fully refreshed is.
 */
@Composable
fun ReadingDefaultsScreen(
    state: ReadingDefaultsUiState,
    onBack: () -> Unit,
    onScrolling: (ReadingKind, Boolean) -> Unit,
    onTapSides: (TapSides) -> Unit,
    onFullRefresh: (FullRefresh) -> Unit,
    onVolumeTurnsPages: (Boolean) -> Unit,
    onScreenOn: (ReadingKind, Boolean) -> Unit,
    lookActions: LookActions,
    voiceActions: VoiceActions,
    modifier: Modifier = Modifier,
) {
    val defaults = state.defaults
    var choosingScreenOn by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.defaults_title),
            subtitle = stringResource(R.string.nav_settings),
            onBack = onBack,
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Overline(
                stringResource(R.string.defaults_look),
                Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp),
            )
            Look(state.look, state.einkOn, lookActions, Modifier.padding(horizontal = 20.dp))
            if (!state.einkOn) LayoutTiles(defaults.scrolling, onScrolling)
            Overline(
                stringResource(R.string.defaults_turning_pages),
                Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 2.dp),
            )
            TapZonesSetting(defaults.tapSides, onTapSides)
            if (state.einkOn) FullRefreshSetting(defaults.fullRefresh, onFullRefresh)
            SwitchSetting(
                label = stringResource(R.string.defaults_volume_keys),
                checked = defaults.volumeTurnsPages,
                onChange = onVolumeTurnsPages,
            )
            LinkSetting(
                label = stringResource(R.string.defaults_screen_on),
                value = screenOnOf(defaults.screenOn),
                onClick = { choosingScreenOn = true },
            )
            VoiceSetting(state.voice, voiceActions)
        }
    }
    if (choosingScreenOn) {
        ScreenOnSheet(
            screenOn = defaults.screenOn,
            onScreenOn = onScreenOn,
            onDismiss = { choosingScreenOn = false },
        )
    }
}

/**
 * The look of every reflowed book, as on the design's Reading defaults board: the theme, the font
 * beside the text's size, line spacing beside margins, and justifying. In [eink], which is black on
 * white, there are no themes to choose.
 */
@Composable
private fun Look(
    look: ReadingLook,
    eink: Boolean,
    actions: LookActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!eink) ThemeTiles(look.theme, actions.setTheme)
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FontTile(look.font, actions.setFont, Modifier.weight(1f))
            SizeBox(look.size, actions.stepSize)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SpacingChoice(look.spacing, actions.setSpacing, Modifier.weight(1f))
            MarginsChoice(look.margins, actions.setMargins, Modifier.weight(1f))
        }
        Justify(
            justify = look.justify,
            onJustify = actions.setJustify,
            label = stringResource(R.string.defaults_justify),
        )
    }
}

/** Pages or scrolling for books and PDFs, a tile each. */
@Composable
private fun LayoutTiles(
    scrolling: Set<ReadingKind>,
    onScrolling: (ReadingKind, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Overline(
            stringResource(R.string.defaults_pages_or_scrolling),
            Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
        )
        Row(
            modifier = Modifier.padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Comics turn a page at a time, so only books and PDFs have the choice.
            for (kind in listOf(ReadingKind.Books, ReadingKind.Pdfs)) {
                LayoutTile(
                    kind = nameOf(kind),
                    scroll = kind in scrolling,
                    onScroll = { onScrolling(kind, it) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The reading font, named on a tile whose menu chooses another. */
@Composable
private fun FontTile(
    font: ReadingFont,
    onFont: (ReadingFont) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val names =
        listOf(
            stringResource(R.string.reader_font_literata),
            stringResource(R.string.reader_font_atkinson),
            stringResource(R.string.reader_font_plex),
        )
    val name = names[font.ordinal]
    val described = stringResource(R.string.defaults_font, name)
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.reader_font), Modifier.clearAndSetSemantics {})
        Box {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(WashiCorners.Button)
                        .background(colors.surfaceContainer)
                        .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button)
                        .clickable(role = Role.DropdownList) { open = true }
                        .semantics { contentDescription = described }
                        .padding(start = 12.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f).clearAndSetSemantics {},
                )
                Icon(
                    KendaiIcons.Dropdown,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            Menu(expanded = open, onDismissRequest = { open = false }) {
                ReadingFont.entries.forEach { each ->
                    Choice(
                        label = names[each.ordinal],
                        chosen = each == font,
                        onClick = {
                            open = false
                            onFont(each)
                        },
                    )
                }
            }
        }
    }
}

/** The text's size, a step at a time in one box: A−, the size, A+. */
@Composable
private fun SizeBox(size: Int, onStep: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.reader_size))
        Row(
            modifier =
                Modifier.heightIn(min = 48.dp)
                    .clip(WashiCorners.Button)
                    .background(colors.surfaceContainer)
                    .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SizeStep("A−", 14, stringResource(R.string.reader_smaller)) { onStep(-1) }
            Text(
                text = size.toString(),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 30.dp),
            )
            SizeStep("A+", 18, stringResource(R.string.reader_larger)) { onStep(1) }
        }
    }
}

/** A step of the text's size, an "A" as big as [textSize] that TalkBack calls [description]. */
@Composable
private fun SizeStep(label: String, textSize: Int, description: String, onClick: () -> Unit) {
    Box(
        modifier =
            Modifier.size(48.dp).clickable(role = Role.Button, onClick = onClick).semantics {
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = Literata,
            fontWeight = FontWeight.SemiBold,
            fontSize = textSize.sp,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/**
 * A kind of book's tile, as on the design's Reading defaults board: the kind, and pages or
 * scrolling, which a menu under it changes.
 */
@Composable
private fun LayoutTile(
    kind: String,
    scroll: Boolean,
    onScroll: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(WashiCorners.Button)
                    .background(colors.surfaceContainer)
                    .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button)
                    .clickable(role = Role.DropdownList) { open = true }
                    .padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = kind,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = colors.onSurfaceVariant,
                )
                Text(
                    text =
                        stringResource(
                            if (scroll) R.string.reader_scrolling else R.string.reader_pages_layout
                        ),
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                    fontWeight = FontWeight.Bold,
                )
            }
            Icon(
                KendaiIcons.Dropdown,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        Menu(expanded = open, onDismissRequest = { open = false }) {
            for (scrolls in listOf(false, true)) {
                LayoutChoice(
                    scroll = scrolls,
                    chosen = scrolls == scroll,
                    onClick = {
                        open = false
                        onScroll(scrolls)
                    },
                )
            }
        }
    }
}

/** Pages or scrolling in a tile's menu, ticked if it's the one [chosen]. */
@Composable
private fun LayoutChoice(scroll: Boolean, chosen: Boolean, onClick: () -> Unit) {
    Choice(
        label =
            stringResource(if (scroll) R.string.reader_scrolling else R.string.reader_pages_layout),
        chosen = chosen,
        onClick = onClick,
    )
}

/**
 * What a tap at each side of the page does, as on the design's Reading defaults board: a picture of
 * the page's zones, the name with Change, whose menu ticks the way chosen, and what that way does.
 */
@Composable
private fun TapZonesSetting(
    sides: TapSides,
    onSides: (TapSides) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TapZonesPicture(sides)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.defaults_tap_zones),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    LinkButton(
                        text = stringResource(R.string.defaults_change),
                        onClick = { open = true },
                        description = stringResource(R.string.defaults_tap_zones_change),
                    )
                    Menu(expanded = open, onDismissRequest = { open = false }) {
                        TapSides.entries.forEach { each ->
                            Choice(
                                label = stringResource(choiceOf(each)),
                                chosen = each == sides,
                                onClick = {
                                    open = false
                                    onSides(each)
                                },
                            )
                        }
                    }
                }
            }
            Text(
                text = stringResource(saidOf(sides)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * How often an e-ink screen is fully refreshed as pages turn, in a row like the tap zones' without
 * the picture: the name with Change, whose menu ticks the choice, and what it does.
 */
@Composable
private fun FullRefreshSetting(
    refresh: FullRefresh,
    onRefresh: (FullRefresh) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.defaults_full_refresh),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Box {
                LinkButton(
                    text = stringResource(R.string.defaults_change),
                    onClick = { open = true },
                    description = stringResource(R.string.defaults_full_refresh_change),
                )
                Menu(expanded = open, onDismissRequest = { open = false }) {
                    FullRefresh.entries.forEach { each ->
                        Choice(
                            label = refreshChoice(each),
                            chosen = each == refresh,
                            onClick = {
                                open = false
                                onRefresh(each)
                            },
                        )
                    }
                }
            }
        }
        Text(
            text = refreshSaid(refresh),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** What [refresh] is called in the menu: Off, or Every 6 pages. */
@Composable
private fun refreshChoice(refresh: FullRefresh): String =
    refresh.pages?.let {
        pluralStringResource(R.plurals.defaults_full_refresh_every_choice, it, it)
    } ?: stringResource(R.string.defaults_full_refresh_off_choice)

/** What [refresh] does, said in full. */
@Composable
private fun refreshSaid(refresh: FullRefresh): String =
    refresh.pages?.let { pluralStringResource(R.plurals.defaults_full_refresh_every, it, it) }
        ?: stringResource(R.string.defaults_full_refresh_off)

/**
 * The page's tap zones as [sides] has them, as on the board: the sides, which go back or on or show
 * the bars, either side of the middle, which shows them. It only pictures what's said beside it, so
 * TalkBack passes over it.
 */
@Composable
private fun TapZonesPicture(sides: TapSides, modifier: Modifier = Modifier) {
    Row(
        modifier
            .size(width = 80.dp, height = 96.dp)
            .border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(12.dp))
            .padding(5.dp)
            .clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        PictureZone(sides.left?.let { arrowOf(it) }, Modifier.weight(3f))
        PictureZone(KendaiIcons.Bars, Modifier.weight(4f), turns = false)
        PictureZone(sides.right?.let { arrowOf(it) }, Modifier.weight(3f))
    }
}

/** A zone of the picture, with its [icon]; one that [turns] the page is in the accent. */
@Composable
private fun PictureZone(
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    turns: Boolean = icon != null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier
            .fillMaxHeight()
            .background(if (turns) colors.primaryContainer else colors.surfaceContainer, shape)
            .dashedRule(1.dp, if (turns) colors.primary else colors.outlineVariant, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (turns) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** The arrow for a side that makes [turn], in a book read left to right, as the board has it. */
@Composable
private fun arrowOf(turn: PageTurn): ImageVector =
    if (turn.isForward(rightToLeft = false)) KendaiIcons.Chevron else KendaiIcons.ChevronBack

/** What [sides] does, said in full. */
private fun saidOf(sides: TapSides): Int =
    when (sides) {
        TapSides.Sides -> R.string.defaults_taps_sides
        TapSides.Reversed -> R.string.defaults_taps_reversed
        TapSides.BothOn -> R.string.defaults_taps_both_on
        TapSides.Neither -> R.string.defaults_taps_neither
    }

/** What [sides] is called in the menu. */
private fun choiceOf(sides: TapSides): Int =
    when (sides) {
        TapSides.Sides -> R.string.defaults_taps_sides_choice
        TapSides.Reversed -> R.string.defaults_taps_reversed_choice
        TapSides.BothOn -> R.string.defaults_taps_both_on_choice
        TapSides.Neither -> R.string.defaults_taps_neither_choice
    }

/**
 * Read aloud's voice, under its overline: the one books in the device's language are read in, named
 * as its sheet numbers it, which read-aloud's own picker chooses.
 */
@Composable
private fun VoiceSetting(
    voice: DefaultVoice,
    actions: VoiceActions,
    modifier: Modifier = Modifier,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        Overline(
            stringResource(R.string.defaults_read_aloud),
            Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 2.dp),
        )
        LinkSetting(
            label = stringResource(R.string.defaults_voice),
            value = voiceOf(voice),
            onClick = { choosing = true },
        )
    }
    if (choosing) VoiceSheets(voice, actions, onDismiss = { choosing = false })
}

/**
 * The read-aloud [voice]'s name, "Voice 2", as its sheet numbers it; or None if there's none to
 * choose; nothing while the voices are being found.
 */
@Composable
private fun voiceOf(voice: DefaultVoice): String? =
    when {
        voice.trouble != null -> stringResource(R.string.defaults_voice_none)
        else -> voice.chosen?.let { stringResource(R.string.read_aloud_voice_name, it.number) }
    }

/**
 * The sheet for the read-aloud [voice], at once: read-aloud's own picker, which says the voices are
 * being looked for till they're found, or why there are none to choose, with the way to Android's
 * settings for more.
 */
@Composable
private fun VoiceSheets(voice: DefaultVoice, actions: VoiceActions, onDismiss: () -> Unit) {
    val trouble = voice.trouble
    when {
        trouble != null -> ReadAloudTroubleSheet(trouble, onDismiss = onDismiss)
        else ->
            VoiceChooser(
                language = voice.language,
                voices = voice.voices.takeIf { voice.found },
                chosen = voice.chosen?.id,
                onChoose = actions.choose,
                onSample = actions.sample,
                onStopSample = actions.stopSample,
                onRefresh = actions.refresh,
                onDismiss = onDismiss,
            )
    }
}

/** A choice in a tile's menu, ticked if it's the one [chosen]. */
@Composable
private fun Choice(label: String, chosen: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        trailingIcon = {
            if (chosen) {
                Icon(KendaiIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        },
        modifier = Modifier.semantics { selected = chosen },
    )
}

/** A switch for each kind of book, to keep the screen on while one is open. */
@Composable
private fun ScreenOnSheet(
    screenOn: Set<ReadingKind>,
    onScreenOn: (ReadingKind, Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 24.dp)) {
            Column(
                Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.defaults_screen_on),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.defaults_screen_on_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (kind in ReadingKind.entries) {
                SwitchSetting(
                    label = nameOf(kind),
                    checked = kind in screenOn,
                    onChange = { onScreenOn(kind, it) },
                )
            }
        }
    }
}

/** "Off", "PDFs only", or the kinds that keep the screen on: "Books · Comics". */
@Composable
private fun screenOnOf(kinds: Set<ReadingKind>): String {
    val names = ReadingKind.entries.filter { it in kinds }.map { nameOf(it) }
    return when (names.size) {
        0 -> stringResource(R.string.defaults_screen_on_off)
        1 -> stringResource(R.string.defaults_screen_on_only, names.single())
        else -> names.joinToString(" · ")
    }
}

@Composable
private fun nameOf(kind: ReadingKind): String =
    stringResource(
        when (kind) {
            ReadingKind.Books -> R.string.defaults_books
            ReadingKind.Comics -> R.string.defaults_comics
            ReadingKind.Guides -> R.string.defaults_guides
            ReadingKind.Pdfs -> R.string.defaults_pdfs
        }
    )
