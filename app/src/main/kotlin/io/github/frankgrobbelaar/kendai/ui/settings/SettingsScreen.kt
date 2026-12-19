package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.EinkMode
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.Theme
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.Segmented
import io.github.frankgrobbelaar.kendai.ui.kit.dayOf
import io.github.frankgrobbelaar.kendai.ui.library.SortActions
import io.github.frankgrobbelaar.kendai.ui.library.SortSheet
import io.github.frankgrobbelaar.kendai.ui.library.layoutName
import io.github.frankgrobbelaar.kendai.ui.library.sortName
import io.github.frankgrobbelaar.kendai.ui.sync.syncFolderLabel
import io.github.frankgrobbelaar.kendai.updates.Update

@Composable
fun SettingsRoute(
    onReadingDefaults: () -> Unit,
    onLibraryFolders: () -> Unit,
    onServer: (Server) -> Unit,
    onAddServer: () -> Unit,
    onSync: () -> Unit,
    onTextRecognition: () -> Unit,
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
                onReadingDefaults = onReadingDefaults,
                onLibraryFolders = onLibraryFolders,
                onServer = onServer,
                onAddServer = onAddServer,
                onSync = onSync,
                onTextRecognition = onTextRecognition,
                onCheckUpdates = viewModel::setCheckUpdates,
                onCheckNow = viewModel::checkNow,
                onDownload = viewModel::downloadAndInstall,
                onCancelDownload = viewModel::cancelDownload,
                onInstall = viewModel::install,
                onLicences = onLicences,
                sorting =
                    SortActions(
                        onSort = viewModel::setSort,
                        onLayout = viewModel::setLayout,
                        onShowFinished = viewModel::setShowFinished,
                    ),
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
    val onReadingDefaults: () -> Unit,
    val onLibraryFolders: () -> Unit,
    val onServer: (Server) -> Unit,
    val onAddServer: () -> Unit,
    val onSync: () -> Unit,
    val onTextRecognition: () -> Unit,
    val onCheckUpdates: (Boolean) -> Unit,
    val onCheckNow: () -> Unit,
    val onDownload: () -> Unit,
    val onCancelDownload: () -> Unit,
    val onInstall: () -> Unit,
    val onLicences: () -> Unit,
    /** What the default sort and view's sheet sets, for [BookList.Default]. */
    val sorting: SortActions = SortActions(),
)

/**
 * Settings: how kendai looks, how books are read, the library's folders and the sort and view its
 * lists start as, its servers, sync, the languages Clean up reads text in, and About, with its
 * version, updates and licences. More sections join as their features land.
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
                checked = state.choices.dynamicColor,
                onChange = actions.onDynamicColor,
                body = stringResource(R.string.settings_dynamic_color_body),
            )
        }
        EinkSetting(
            mode = state.choices.einkMode,
            einkScreen = state.einkScreen,
            onEinkMode = actions.onEinkMode,
        )
        Overline(stringResource(R.string.settings_reading), SECTION)
        LinkSetting(
            label = stringResource(R.string.settings_reading_defaults),
            value = null,
            onClick = actions.onReadingDefaults,
        )
        Overline(stringResource(R.string.settings_library), SECTION)
        LibrarySettings(state, actions)
        Overline(stringResource(R.string.settings_servers), SECTION)
        Servers(state.servers, onServer = actions.onServer, onAdd = actions.onAddServer)
        Overline(stringResource(R.string.settings_sync), SECTION)
        val sync = state.sync
        LinkSetting(
            label = sync?.let { syncFolderLabel(it) } ?: stringResource(R.string.settings_sync_off),
            value =
                stringResource(
                    if (sync != null) R.string.settings_sync_on_value
                    else R.string.settings_sync_off_value
                ),
            onClick = actions.onSync,
        )
        Overline(stringResource(R.string.settings_text_recognition), SECTION)
        LinkSetting(
            label = stringResource(R.string.settings_languages),
            value = languagesValue(state.languages),
            onClick = actions.onTextRecognition,
        )
        Overline(stringResource(R.string.settings_about), SECTION)
        About(state, actions)
    }
}

/**
 * The library's folders, the books and folders hidden from it, if any, and the sort and view its
 * lists start as, which opens their Sort and view sheet.
 */
@Composable
private fun LibrarySettings(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    var sorting by rememberSaveable { mutableStateOf(false) }
    val start = state.choices.lists.getValue(BookList.Default)
    Column(modifier) {
        LinkSetting(
            label = stringResource(R.string.settings_folders),
            value = state.folders.toString(),
            onClick = actions.onLibraryFolders,
        )
        // Hidden books and folders wait in Library folders, ready to come back.
        if (state.hidden != HiddenCount()) {
            LinkSetting(
                label = stringResource(R.string.settings_hidden),
                value = hiddenLabel(state.hidden),
                onClick = actions.onLibraryFolders,
            )
        }
        LinkSetting(
            label = stringResource(R.string.settings_sort_and_view),
            value =
                stringResource(
                    R.string.settings_sort_and_view_value,
                    sortName(start.sort),
                    layoutName(start.layout),
                ),
            onClick = { sorting = true },
        )
    }
    if (sorting) {
        SortSheet(BookList.Default, start, actions.sorting, onDismiss = { sorting = false })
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
            checked = state.choices.checkUpdates,
            onChange = actions.onCheckUpdates,
            body = stringResource(R.string.settings_check_daily_body),
        )
        LinkSetting(
            label = stringResource(R.string.settings_licences),
            value = null,
            onClick = actions.onLicences,
        )
    }
}

/** Each server, by name and kind, to edit or remove; then Add a server. */
@Composable
private fun Servers(
    servers: List<Server>,
    onServer: (Server) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        servers.forEach { server ->
            LinkSetting(
                label = server.name,
                value =
                    stringResource(
                        if (server.kind == Server.Kind.Smb) R.string.kind_smb
                        else R.string.kind_sftp
                    ),
                onClick = { onServer(server) },
            )
        }
        LinkButton(
            text = stringResource(R.string.add_server_title),
            onClick = onAdd,
            icon = KendaiIcons.Add,
            modifier = Modifier.padding(start = 20.dp),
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

/** The languages installed for reading text, by name, or how many when they're more than two. */
@Composable
internal fun languagesValue(names: List<String>): String =
    when (names.size) {
        0 -> stringResource(R.string.settings_languages_none)
        1,
        2 -> names.joinToString(", ")
        else -> pluralStringResource(R.plurals.settings_languages_count, names.size, names.size)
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

/** Room around a section's name. */
private val SECTION = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp)

/** "3 books · 1 folder": how many books and folders are hidden, leaving out none. */
@Composable
internal fun hiddenLabel(hidden: HiddenCount): String =
    listOfNotNull(
            hidden.books
                .takeIf { it > 0 }
                ?.let {
                    pluralStringResource(R.plurals.count_books, it, it)
                },
            hidden.folders
                .takeIf { it > 0 }
                ?.let {
                    pluralStringResource(R.plurals.count_folders, it, it)
                },
        )
        .joinToString(" · ")
