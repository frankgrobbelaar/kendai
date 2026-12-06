package io.github.frankgrobbelaar.kendai.ui.settings

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.EinkMode
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.Theme
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.Segmented
import io.github.frankgrobbelaar.kendai.updates.Update
import kotlin.math.abs

@Composable
fun SettingsRoute(
    onLibraryFolders: () -> Unit,
    onLicences: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Android's installer takes it from here: it asks to confirm, and checks the signature.
    LaunchedEffect(state.install) {
        val apk = state.install ?: return@LaunchedEffect
        installUpdate(context, apk)
        viewModel.installHandled()
    }
    SettingsScreen(
        state = state,
        actions =
            SettingsActions(
                onTheme = viewModel::setTheme,
                onDynamicColor = viewModel::setDynamicColor,
                onEinkMode = viewModel::setEinkMode,
                onLibraryFolders = onLibraryFolders,
                onCheckUpdates = viewModel::setCheckUpdates,
                onCheckNow = viewModel::checkNow,
                onDownload = viewModel::downloadAndInstall,
                onCancelDownload = viewModel::cancelDownload,
                onInstall = viewModel::install,
                onLicences = onLicences,
            ),
        modifier = modifier,
    )
}

/** What Settings lets you do. */
@Immutable
class SettingsActions(
    val onTheme: (Theme) -> Unit,
    val onDynamicColor: (Boolean) -> Unit,
    val onEinkMode: (EinkMode) -> Unit,
    val onLibraryFolders: () -> Unit,
    val onCheckUpdates: (Boolean) -> Unit,
    val onCheckNow: () -> Unit,
    val onDownload: () -> Unit,
    val onCancelDownload: () -> Unit,
    val onInstall: () -> Unit,
    val onLicences: () -> Unit,
)

/**
 * Settings: how kendai looks, the library's folders, and About, with its version, updates and
 * licences. More sections join as their features land.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        KendaiTopBar(title = stringResource(R.string.nav_settings))
        Overline(stringResource(R.string.settings_appearance), SECTION)
        ThemeSetting(theme = state.choices.theme, onTheme = actions.onTheme)
        // E-ink mode is black and white, so the wallpaper's colours have nothing to change there.
        if (state.dynamicColorAvailable && !state.einkOn) {
            SwitchSetting(
                label = stringResource(R.string.settings_dynamic_color),
                body = stringResource(R.string.settings_dynamic_color_body),
                checked = state.choices.dynamicColor,
                onChange = actions.onDynamicColor,
            )
        }
        EinkSetting(
            mode = state.choices.einkMode,
            einkScreen = state.einkScreen,
            onEinkMode = actions.onEinkMode,
        )
        Overline(stringResource(R.string.settings_library), SECTION)
        LinkSetting(
            label = stringResource(R.string.settings_folders),
            value = state.folders.toString(),
            onClick = actions.onLibraryFolders,
        )
        Overline(stringResource(R.string.settings_about), SECTION)
        About(state, actions)
    }
}

/** The version, a new one when there is one, checking for updates, and the licences. */
@Composable
private fun About(state: SettingsUiState, actions: SettingsActions, modifier: Modifier = Modifier) {
    Column(modifier) {
        if (state.update.hasCard) {
            UpdateCard(
                update = state.update,
                installed = state.version,
                onDownload = actions.onDownload,
                onCancel = actions.onCancelDownload,
                onInstall = actions.onInstall,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp),
            )
        }
        VersionSetting(
            version = state.version,
            detail = updatesDetail(state),
            onCheckNow = actions.onCheckNow,
        )
        SwitchSetting(
            label = stringResource(R.string.settings_check_daily),
            body = stringResource(R.string.settings_check_daily_body),
            checked = state.choices.checkUpdates,
            onChange = actions.onCheckUpdates,
        )
        LinkSetting(
            label = stringResource(R.string.settings_licences),
            value = null,
            onClick = actions.onLicences,
        )
    }
}

/** The version installed, with where updates stand under it; tapping asks GitHub now. */
@Composable
private fun VersionSetting(
    version: String,
    detail: String,
    onCheckNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onCheckNow)
                .heightIn(min = 56.dp)
                .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.settings_version),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        Text(
            text = version,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = colors.onSurfaceVariant,
        )
    }
}

/** Where updates stand, in a line. */
@Composable
private fun updatesDetail(state: SettingsUiState): String {
    val lastCheck = state.choices.lastUpdateCheck
    val day = dayOf(lastCheck)
    return when (val update = state.update) {
        Update.Checking -> stringResource(R.string.updates_checking)
        Update.UpToDate -> stringResource(R.string.updates_up_to_date, day)
        Update.CheckFailed -> stringResource(R.string.updates_failed)
        Update.Unknown ->
            if (lastCheck > 0) stringResource(R.string.updates_checked, day)
            else stringResource(R.string.updates_never)
        is Update.Available -> stringResource(R.string.updates_new, update.release.version)
        is Update.Downloading -> stringResource(R.string.updates_new, update.release.version)
        is Update.Ready -> stringResource(R.string.updates_new, update.release.version)
        is Update.DownloadFailed -> stringResource(R.string.updates_new, update.release.version)
    }
}

/** "today", "yesterday" or the date, for "Checked today". */
private fun dayOf(millis: Long): String {
    val now = System.currentTimeMillis()
    val said =
        DateUtils.getRelativeTimeSpanString(
                millis,
                now,
                DateUtils.DAY_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_MONTH,
            )
            .toString()
    // "Today" reads "today" mid-line; a date, given after a week, keeps its capital: "Dec 3".
    return if (abs(now - millis) < DateUtils.WEEK_IN_MILLIS)
        said.replaceFirstChar { it.lowercase() }
    else said
}

/** Light, dark, or as the device is. */
@Composable
private fun ThemeSetting(theme: Theme, onTheme: (Theme) -> Unit, modifier: Modifier = Modifier) {
    val themes = Theme.entries
    val labels =
        listOf(
            stringResource(R.string.settings_theme_system),
            stringResource(R.string.settings_theme_light),
            stringResource(R.string.settings_theme_dark),
        )
    Setting(label = stringResource(R.string.settings_theme), modifier = modifier) {
        Segmented(
            count = themes.size,
            label = { labels[it] },
            selected = themes.indexOf(theme),
            onSelect = { onTheme(themes[it]) },
        )
    }
}

/** E-ink mode, saying whether this device's screen is e-ink, which Automatic follows. */
@Composable
private fun EinkSetting(
    mode: EinkMode,
    einkScreen: Boolean,
    onEinkMode: (EinkMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = EinkMode.entries
    val labels =
        listOf(
            stringResource(R.string.settings_eink_automatic),
            stringResource(R.string.settings_eink_on),
            stringResource(R.string.settings_eink_off),
        )
    Setting(
        label = stringResource(R.string.settings_eink),
        body =
            stringResource(
                if (einkScreen) R.string.settings_eink_found else R.string.settings_eink_not_found
            ),
        modifier = modifier,
    ) {
        Segmented(
            count = modes.size,
            label = { labels[it] },
            selected = modes.indexOf(mode),
            onSelect = { onEinkMode(modes[it]) },
        )
    }
}

/** A setting: its name, a line on what it does if it needs one, then its control. */
@Composable
private fun Setting(
    label: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    control: @Composable () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
        control()
        if (body != null) {
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A setting with a page of its own: its name, what it's set to, and a chevron. */
@Composable
private fun LinkSetting(
    label: String,
    value: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(start = 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = colors.onSurfaceVariant,
            )
        }
        Icon(KendaiIcons.Chevron, contentDescription = null, tint = colors.onSurfaceVariant)
    }
}

/** A setting that's on or off: the whole row toggles it. */
@Composable
private fun SwitchSetting(
    label: String,
    body: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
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

/** Room around a section's name. */
private val SECTION = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp)
