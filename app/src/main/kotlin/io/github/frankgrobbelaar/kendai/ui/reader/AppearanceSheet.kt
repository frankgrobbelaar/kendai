package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.Margins
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.Spacing
import io.github.frankgrobbelaar.kendai.ui.kit.IconSegmented
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.RadioRow
import io.github.frankgrobbelaar.kendai.ui.kit.Segmented
import io.github.frankgrobbelaar.kendai.ui.kit.SheetTitle
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * The reader's Appearance sheet, as on the design's read-a-book board: theme, font, size, spacing,
 * margins and justifying for every reflowed book, and pages or scrolling for this one. In [eink],
 * which is black on white and turns pages, there are no themes or scrolling to choose.
 */
@Composable
internal fun AppearanceSheet(
    look: ReadingLook,
    scroll: Boolean,
    eink: Boolean,
    actions: ReaderActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetTitle(stringResource(R.string.reader_appearance))
            if (!eink) Themes(look.theme, actions.look.setTheme)
            Fonts(look.font, actions.look.setFont)
            Size(look.size, actions.look.stepSize)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpacingChoice(look.spacing, actions.look.setSpacing, Modifier.weight(1f))
                MarginsChoice(look.margins, actions.look.setMargins, Modifier.weight(1f))
            }
            Justify(look.justify, actions.look.setJustify)
            if (!eink) Layout(scroll, actions.setScroll)
        }
    }
}

@Composable
private fun Themes(
    theme: ReadingTheme,
    onTheme: (ReadingTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Overline(stringResource(R.string.reader_theme))
        ThemeTiles(theme, onTheme)
    }
}

/** The themes side by side, each a tile of its own page and text, the [theme] chosen marked. */
@Composable
internal fun ThemeTiles(
    theme: ReadingTheme,
    onTheme: (ReadingTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val names =
        listOf(
            stringResource(R.string.reader_theme_paper),
            stringResource(R.string.reader_theme_sepia),
            stringResource(R.string.reader_theme_dusk),
            stringResource(R.string.reader_theme_night),
        )
    Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingTheme.entries.forEachIndexed { index, each ->
            ThemeTile(
                theme = each,
                name = names[index],
                selected = each == theme,
                onClick = { onTheme(each) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** A theme as a tile of its own page and text, "Aa" over its name, with a seal edge when chosen. */
@Composable
private fun ThemeTile(
    theme: ReadingTheme,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val seal = MaterialTheme.colorScheme.primary
    Column(
        modifier =
            modifier
                .heightIn(min = 56.dp)
                .clip(WashiCorners.Button)
                .background(theme.page)
                .then(
                    if (selected) Modifier.border(2.dp, seal, WashiCorners.Button)
                    else
                        Modifier.border(
                            Washi.ruleWidth,
                            MaterialTheme.colorScheme.outlineVariant,
                            WashiCorners.Button,
                        )
                )
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Aa",
            color = theme.text,
            fontFamily = Literata,
            fontWeight = FontWeight.SemiBold,
            fontSize = 19.sp,
            lineHeight = 21.sp,
        )
        Text(text = name, color = theme.text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Fonts(font: ReadingFont, onFont: (ReadingFont) -> Unit, modifier: Modifier = Modifier) {
    val names =
        listOf(
            stringResource(R.string.reader_font_literata),
            stringResource(R.string.reader_font_atkinson),
            stringResource(R.string.reader_font_plex),
        )
    Column(modifier.selectableGroup()) {
        Overline(stringResource(R.string.reader_font), Modifier.padding(bottom = 2.dp))
        ReadingFont.entries.forEachIndexed { index, each ->
            RadioRow(label = names[index], selected = each == font, onClick = { onFont(each) })
        }
    }
}

/** The text's size, a step at a time: A−, the size, A+. */
@Composable
private fun Size(size: Int, onStep: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.reader_size),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        SizeStep("A−", 14, stringResource(R.string.reader_smaller), onClick = { onStep(-1) })
        Text(
            text = size.toString(),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 44.dp),
        )
        SizeStep("A+", 19, stringResource(R.string.reader_larger), onClick = { onStep(1) })
    }
}

@Composable
private fun SizeStep(
    label: String,
    textSize: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.size(48.dp).semantics { contentDescription = description },
        shape = WashiCorners.Button,
        border = BorderStroke(Washi.ruleWidth, MaterialTheme.colorScheme.outlineVariant),
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(
            text = label,
            fontFamily = Literata,
            fontWeight = FontWeight.SemiBold,
            fontSize = textSize.sp,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun SpacingChoice(
    spacing: Spacing,
    onSpacing: (Spacing) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels =
        listOf(
            stringResource(R.string.reader_spacing_tight),
            stringResource(R.string.reader_spacing_normal),
            stringResource(R.string.reader_spacing_loose),
        )
    val icons =
        listOf(KendaiIcons.SpacingTight, KendaiIcons.SpacingNormal, KendaiIcons.SpacingLoose)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.reader_spacing))
        IconSegmented(
            count = Spacing.entries.size,
            icon = { icons[it] },
            label = { labels[it] },
            selected = Spacing.entries.indexOf(spacing),
            onSelect = { onSpacing(Spacing.entries[it]) },
        )
    }
}

@Composable
internal fun MarginsChoice(
    margins: Margins,
    onMargins: (Margins) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels =
        listOf(
            stringResource(R.string.reader_margins_narrow),
            stringResource(R.string.reader_margins_normal),
            stringResource(R.string.reader_margins_wide),
        )
    val icons =
        listOf(KendaiIcons.MarginsNarrow, KendaiIcons.MarginsNormal, KendaiIcons.MarginsWide)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.reader_margins))
        IconSegmented(
            count = Margins.entries.size,
            icon = { icons[it] },
            label = { labels[it] },
            selected = Margins.entries.indexOf(margins),
            onSelect = { onMargins(Margins.entries[it]) },
        )
    }
}

/** Justifying the text, a switch [label]led as the sheet or Settings has it. */
@Composable
internal fun Justify(
    justify: Boolean,
    onJustify: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.reader_justify),
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = justify, role = Role.Switch, onValueChange = onJustify),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = justify,
            onCheckedChange = null,
            colors =
                SwitchDefaults.colors(
                    checkedTrackColor = colors.primary,
                    checkedThumbColor = colors.onPrimary,
                    uncheckedTrackColor = colors.surfaceContainerHigh,
                    uncheckedThumbColor = colors.outline,
                    uncheckedBorderColor = colors.outline,
                ),
        )
    }
}

/** Pages or scrolling, kept for this book alone. */
@Composable
private fun Layout(scroll: Boolean, onScroll: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val labels =
        listOf(
            stringResource(R.string.reader_pages_layout),
            stringResource(R.string.reader_scrolling),
        )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.reader_layout))
        Segmented(
            count = 2,
            label = { labels[it] },
            selected = if (scroll) 1 else 0,
            onSelect = { onScroll(it == 1) },
        )
    }
}

/** A small label over a control, in ink 2. */
@Composable
internal fun Label(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
