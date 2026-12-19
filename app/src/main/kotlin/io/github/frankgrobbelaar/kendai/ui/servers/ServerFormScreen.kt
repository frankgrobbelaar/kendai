package io.github.frankgrobbelaar.kendai.ui.servers

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiField
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Segmented
import io.github.frankgrobbelaar.kendai.ui.kit.fieldWidthFor
import kotlinx.coroutines.launch

/** Adding or editing a server, wired to its ViewModel and the device's file picker for keys. */
@Composable
fun ServerFormRoute(
    kind: Server.Kind,
    serverId: String?,
    onDone: () -> Unit,
    /** On to choosing the server's folders, once it's saved: a new one, or one on a new share. */
    onChooseFolders: (String) -> Unit,
    /** Editing, the server's folders are chosen over the form, which keeps what's typed. */
    onFolders: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerFormViewModel =
        viewModel(factory = ServerFormViewModel.factory(kind, serverId)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val localNetwork = rememberLocalNetworkAccess()
    val scope = rememberCoroutineScope()
    val pickKey =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    viewModel.useKey(readKeyFile(context, uri))
                }
            }
        }

    val done by rememberUpdatedState(onDone)
    val chooseFolders by rememberUpdatedState(onChooseFolders)
    // A new server, or one on a new share, goes on to choosing its folders; one otherwise edited or
    // removed is done.
    LaunchedEffect(state.done) {
        if (state.done) state.toChoose?.let(chooseFolders) ?: done()
    }

    ServerFormScreen(
        state = state,
        actions =
            ServerFormActions(
                onEdit = viewModel::edit,
                onPassword = viewModel::setPassword,
                onPassphrase = viewModel::setPassphrase,
                onPickKey = { pickKey.launch(arrayOf("*/*")) },
                // Android asks first for a server at home; one through Tailscale needs nothing.
                onConnect = {
                    localNetwork.ask { viewModel.connect(LocalNetwork.allowed(context)) }
                },
                // Once Android has stopped asking, kendai's settings are where it's allowed.
                onAllowHomeNetwork = {
                    localNetwork.allow { viewModel.connect(LocalNetwork.allowed(context)) }
                },
                onCancel = viewModel::cancel,
                onTrust = viewModel::trust,
                onChangeShare = viewModel::changeShare,
                onUseShare = viewModel::useShare,
                onRemove = viewModel::remove,
                onFolders = { serverId?.let(onFolders) },
                onChooseOnceSaved = viewModel::chooseOnceSaved,
                onBack = onBack,
            ),
        modifier = modifier,
        localNetworkBlocked = !localNetwork.allowed && LocalNetwork.looksLocal(state.hostName),
    )
}

/** What the server form lets you do. */
@Immutable
class ServerFormActions(
    val onEdit: ((ServerDraft) -> ServerDraft) -> Unit,
    val onPassword: (String) -> Unit,
    val onPassphrase: (String) -> Unit,
    val onPickKey: () -> Unit,
    val onConnect: () -> Unit,
    /**
     * Connect, kept off the home network: asks to be let on it, in kendai's settings if need be.
     */
    val onAllowHomeNetwork: () -> Unit,
    val onCancel: () -> Unit,
    val onTrust: () -> Unit,
    val onChangeShare: () -> Unit,
    val onUseShare: (String) -> Unit,
    val onRemove: () -> Unit,
    /** Editing, chooses the server's folders in the library. */
    val onFolders: () -> Unit,
    /** Editing, goes on to choosing the server's folders once what's typed is saved. */
    val onChooseOnceSaved: () -> Unit,
    val onBack: () -> Unit,
)

/**
 * A server's details, as on the design's boards 2.2 and 2.3: the fields for its kind, then Connect,
 * or what's being checked while it connects. Editing one, Remove asks once, then forgets it, and
 * Choose folders, which looks at the server as saved, asks to save what's typed first.
 */
@Composable
fun ServerFormScreen(
    state: ServerFormUiState,
    actions: ServerFormActions,
    modifier: Modifier = Modifier,
    localNetworkBlocked: Boolean = false,
) {
    var removing by rememberSaveable { mutableStateOf(false) }
    var savingFirst by rememberSaveable { mutableStateOf(false) }
    val onFolders = { if (state.unsaved) savingFirst = true else actions.onFolders() }
    val name = state.draft.name.trim().ifEmpty { state.hostName }
    Column(modifier.fillMaxSize().imePadding()) {
        FormTopBar(state, name, onBack = actions.onBack, onRemove = { removing = true })
        val fields =
            Modifier.weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 16.dp)
        // Text set other than by typing, such as a server loaded to edit, starts the fields afresh.
        key(state.revision) {
            when (state.kind) {
                Server.Kind.Smb -> SmbFields(state, actions, onFolders, fields)
                Server.Kind.Sftp -> SftpFields(state, actions, onFolders, fields)
            }
        }
        ConnectBar(state = state, actions = actions, localNetworkBlocked = localNetworkBlocked)
    }
    StepDialog(state.step, name, kept = state.held.kept, actions)
    if (removing) {
        RemoveDialog(
            name = name,
            held = state.held,
            onRemove = {
                removing = false
                actions.onRemove()
            },
            onCancel = { removing = false },
        )
    }
    if (savingFirst) {
        SaveFirstDialog(
            name = name,
            canSave = state.canConnect,
            onSave = {
                savingFirst = false
                actions.onChooseOnceSaved()
                connectAction(state, actions, localNetworkBlocked)()
            },
            onCancel = { savingFirst = false },
        )
    }
}

/** The form's title, for its kind of server, with Remove when the server's being edited. */
@Composable
private fun FormTopBar(
    state: ServerFormUiState,
    name: String,
    onBack: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KendaiTopBar(
        title =
            stringResource(
                if (state.kind == Server.Kind.Smb) R.string.form_title_smb
                else R.string.form_title_sftp
            ),
        modifier = modifier,
        subtitle =
            stringResource(if (state.editing) R.string.nav_settings else R.string.add_server_title),
        onBack = onBack,
        actions = {
            if (state.editing) {
                LinkButton(
                    text = stringResource(R.string.remove_server),
                    onClick = onRemove,
                    description = stringResource(R.string.remove_server_described, name),
                )
            }
        },
    )
}

@Composable
private fun SmbFields(
    state: ServerFormUiState,
    actions: ServerFormActions,
    onFolders: () -> Unit,
    modifier: Modifier = Modifier,
) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val draft = state.draft
        val onEdit = actions.onEdit
        NameField(draft, onEdit)
        ServerField(
            label = stringResource(R.string.field_host),
            value = draft.host,
            onValueChange = { text -> onEdit { it.copy(host = text) } },
            hint = stringResource(R.string.field_host_hint),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        ServerField(
            label = stringResource(R.string.field_share),
            value = draft.share,
            onValueChange = { text -> onEdit { it.copy(share = text) } },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        )
        FolderField(draft, onEdit, placeholder = stringResource(R.string.field_folder_smb))
        val guest = draft.signIn == Server.SignIn.Guest
        if (!guest) {
            UsernameField(draft, onEdit)
            ServerField(
                label = stringResource(R.string.field_password),
                value = state.password,
                onValueChange = actions.onPassword,
                secret = true,
            )
        }
        GuestSwitch(
            guest = guest,
            onGuest = { on ->
                onEdit { it.copy(signIn = if (on) Server.SignIn.Guest else Server.SignIn.Password) }
            },
        )
        if (state.editing) FoldersLink(state, onFolders)
    }

@Composable
private fun SftpFields(
    state: ServerFormUiState,
    actions: ServerFormActions,
    onFolders: () -> Unit,
    modifier: Modifier = Modifier,
) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val draft = state.draft
        val onEdit = actions.onEdit
        NameField(draft, onEdit)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ServerField(
                label = stringResource(R.string.field_host),
                value = draft.host,
                onValueChange = { text -> onEdit { it.copy(host = text) } },
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            ServerField(
                label = stringResource(R.string.field_port),
                value = draft.port,
                onValueChange = { text -> onEdit { it.copy(port = text) } },
                // The board's width, unless large text needs more for a port's five digits.
                modifier = Modifier.width(max(PORT_WIDTH, fieldWidthFor(HIGHEST_PORT))),
                inputTransformation = DigitsOnly,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        FolderField(draft, onEdit, placeholder = stringResource(R.string.field_folder_sftp))
        UsernameField(draft, onEdit)
        SignInChoice(
            signIn = draft.signIn,
            onSignIn = { signIn -> onEdit { it.copy(signIn = signIn) } },
        )
        if (draft.signIn == Server.SignIn.Key) {
            KeyFileCard(keyName = draft.keyName.takeIf { state.hasKey }, onPick = actions.onPickKey)
            ServerField(
                label = stringResource(R.string.field_passphrase),
                value = state.passphrase,
                onValueChange = actions.onPassphrase,
                hint = stringResource(R.string.field_passphrase_hint),
                secret = true,
            )
        } else {
            ServerField(
                label = stringResource(R.string.field_password),
                value = state.password,
                onValueChange = actions.onPassword,
                secret = true,
            )
        }
        if (state.editing) FoldersLink(state, onFolders)
    }

/** Editing, the way to the server's folders in the library. */
@Composable
private fun FoldersLink(state: ServerFormUiState, onFolders: () -> Unit) {
    LinkButton(
        text = stringResource(R.string.form_choose_folders),
        onClick = onFolders,
        icon = KendaiIcons.Folder,
        description =
            stringResource(
                R.string.form_choose_folders_described,
                state.draft.name.trim().ifEmpty { state.hostName },
            ),
    )
}

@Composable
private fun NameField(draft: ServerDraft, onEdit: ((ServerDraft) -> ServerDraft) -> Unit) {
    ServerField(
        label = stringResource(R.string.field_name),
        value = draft.name,
        onValueChange = { text -> onEdit { it.copy(name = text) } },
        // Left empty, the server goes by its host's name.
        placeholder = draft.host.trim().ifEmpty { null },
    )
}

@Composable
private fun FolderField(
    draft: ServerDraft,
    onEdit: ((ServerDraft) -> ServerDraft) -> Unit,
    placeholder: String,
) {
    ServerField(
        label = stringResource(R.string.field_folder),
        value = draft.folder,
        onValueChange = { text -> onEdit { it.copy(folder = text) } },
        optional = true,
        placeholder = placeholder,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
}

@Composable
private fun UsernameField(draft: ServerDraft, onEdit: ((ServerDraft) -> ServerDraft) -> Unit) {
    ServerField(
        label = stringResource(R.string.field_username),
        value = draft.username,
        onValueChange = { text -> onEdit { it.copy(username = text) } },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
    )
}

/**
 * A field of the form, its text passed on to the ViewModel as it's typed. The ViewModel's [value]
 * is shown afresh only when the form's revision changes. Kept in memory only, never in the saved
 * state, so a password isn't written down when Android closes kendai.
 */
@Composable
private fun ServerField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    optional: Boolean = false,
    hint: String? = null,
    placeholder: String? = null,
    secret: Boolean = false,
    inputTransformation: InputTransformation? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val typed = remember { TextFieldState(value) }
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    LaunchedEffect(typed) {
        snapshotFlow { typed.text.toString() }.collect { if (it != current) change(it) }
    }
    KendaiField(
        label = label,
        state = typed,
        modifier = modifier,
        optional = optional,
        hint = hint,
        placeholder = placeholder,
        secret = secret,
        inputTransformation = inputTransformation,
        keyboardOptions = keyboardOptions,
    )
}

/** A port is a number: anything else typed is turned away. */
private val DigitsOnly = InputTransformation {
    if (!asCharSequence().all(Char::isDigit)) revertAllChanges()
}

/** Signing in as a guest, with no username or password: the row toggles it. */
@Composable
private fun GuestSwitch(guest: Boolean, onGuest: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .toggleable(value = guest, role = Role.Switch, onValueChange = onGuest),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.sign_in_guest),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(R.string.sign_in_guest_body),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        Switch(
            checked = guest,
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

/** A password or a private key, for SFTP. */
@Composable
private fun SignInChoice(
    signIn: Server.SignIn,
    onSignIn: (Server.SignIn) -> Unit,
    modifier: Modifier = Modifier,
) {
    val choices = listOf(Server.SignIn.Password, Server.SignIn.Key)
    val labels =
        listOf(stringResource(R.string.sign_in_password), stringResource(R.string.sign_in_key))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.sign_in_with),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Segmented(
            count = choices.size,
            label = { labels[it] },
            selected = if (signIn == Server.SignIn.Key) 1 else 0,
            onSelect = { onSignIn(choices[it]) },
        )
    }
}

/**
 * What the step under way asks: whether to trust the server's key, or to change its share, which
 * its books [kept] offline leave the device with.
 */
@Composable
private fun StepDialog(
    step: ServerFormUiState.Step,
    name: String,
    kept: Int,
    actions: ServerFormActions,
) {
    when (step) {
        is ServerFormUiState.Step.Trust ->
            TrustDialog(
                name = name,
                trust = step,
                onTrust = actions.onTrust,
                onCancel = actions.onCancel,
            )
        is ServerFormUiState.Step.ShareChange ->
            ShareChangeDialog(
                name = name,
                share = step.from,
                kept = kept,
                onChange = actions.onChangeShare,
                onCancel = actions.onCancel,
            )
        ServerFormUiState.Step.Filling,
        ServerFormUiState.Step.Connecting -> Unit
    }
}

/** The port field's width, as the board has it. */
private val PORT_WIDTH = 88.dp

/**
 * The highest port there is, whose five digits are as wide as any port's: the font's are one width.
 */
private const val HIGHEST_PORT = "65535"
