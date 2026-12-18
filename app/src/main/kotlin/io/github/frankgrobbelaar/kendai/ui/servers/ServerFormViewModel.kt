package io.github.frankgrobbelaar.kendai.ui.servers

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.HostKey
import io.github.frankgrobbelaar.kendai.library.ServerLibrary
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.SecretLost
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.ServerCheck
import io.github.frankgrobbelaar.kendai.servers.ServerShares
import io.github.frankgrobbelaar.kendai.servers.Servers
import java.net.URI
import java.net.URISyntaxException
import java.util.UUID
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json

/** What the form holds apart from secrets, which never leave memory. */
@Serializable
data class ServerDraft(
    val name: String = "",
    val host: String = "",
    val port: String = "",
    val share: String = "",
    val folder: String = "",
    val username: String = "",
    val signIn: Server.SignIn = Server.SignIn.Password,
    /** The key file's name. Not kept across Android closing kendai, as the key itself isn't. */
    @Transient val keyName: String = "",
)

data class ServerFormUiState(
    val kind: Server.Kind,
    val editing: Boolean,
    val draft: ServerDraft,
    val password: String = "",
    val passphrase: String = "",
    val hasKey: Boolean = false,
    val step: Step = Step.Filling,
    val failure: Failure? = null,
    /** The server is saved, or removed: the form can close. */
    val done: Boolean = false,
    /**
     * The server just saved whose folders are chosen next: a new one, one on a new share, whose
     * folders left the library, or one saved for Choose folders. Null for one otherwise edited.
     */
    val toChoose: String? = null,
    /**
     * Editing, whether what's typed would reach the server another way than what's saved: Choose
     * folders, which looks at the server as saved, then asks to save it first. A new name doesn't.
     */
    val unsaved: Boolean = false,
    /** What the library holds on the server being edited, which goes if it's removed. */
    val held: ServerLibrary.Held = ServerLibrary.Held(folders = 0, books = 0, leaving = 0),
    /**
     * Counts the changes to the form's text made other than by typing: a server loaded to edit, or
     * a share picked. The fields show the draft afresh after each.
     */
    val revision: Int = 0,
) {
    /** The host to connect to, without an SMB port. */
    val hostName: String
        get() = addressOf(this).first

    /** The SMB share's name, as the Share field gives it. */
    val shareName: String
        get() = shareNames(draft).firstOrNull().orEmpty()

    /** Never the password or passphrase, should the form ever be printed. */
    override fun toString() =
        "ServerFormUiState(kind=$kind, editing=$editing, draft=$draft, step=$step, failure=$failure)"

    val canConnect: Boolean
        get() =
            step == Step.Filling &&
                draft.host.isNotBlank() &&
                (kind == Server.Kind.Sftp || shareName.isNotEmpty()) &&
                (kind == Server.Kind.Smb || portOf(draft.port) != null) &&
                (draft.signIn == Server.SignIn.Guest || draft.username.isNotBlank()) &&
                (draft.signIn != Server.SignIn.Key || hasKey)

    sealed interface Step {
        data object Filling : Step

        data object Connecting : Step

        /**
         * The share is changing [from] the one the server's library folders are in, which takes
         * them out of the library: sure?
         */
        data class ShareChange(val from: String) : Step

        /**
         * The server at [host] and [port] sent [key]; [replaces] is the key trusted before, if any.
         */
        data class Trust(
            val key: HostKey,
            val replaces: HostKey?,
            val host: String,
            val port: Int,
        ) : Step
    }

    sealed interface Failure {
        data object Unreachable : Failure

        /** No server has the name typed. */
        data object UnknownName : Failure

        /** The server is there, but turned the connection away. */
        data object Refused : Failure

        data object LoginRefused : Failure

        data object BadKey : Failure

        /** There's no share by that name; [shares] are the ones the server has, if it said. */
        data class ShareMissing(val shares: List<String> = emptyList()) : Failure

        /** The server has the share, but won't open it, as when the disk it's on is gone. */
        data object ShareUnavailable : Failure

        data object Locked : Failure

        data object FolderMissing : Failure

        data object Unreadable : Failure

        data object NotAKey : Failure

        /** The key file couldn't be read. */
        data object KeyUnreadable : Failure

        /** The key file is too big to be a key. */
        data object KeyTooBig : Failure

        /** The key signs only with a security key plugged in, which kendai can't use. */
        data object SecurityKey : Failure

        /** The server doesn't let guests in. */
        data object GuestRefused : Failure

        /** Kendai and the server have no way of connecting in common. */
        data object Incompatible : Failure

        /** Something nobody foresaw went wrong: [detail] says what, for whoever looks into it. */
        data class Unexpected(val detail: String) : Failure
    }
}

/**
 * Adds a server, or edits or removes one: the fields, a check that they work, the host key to
 * trust, then the save. Nothing is saved until a connection with these details has listed the
 * starting folder. A share that isn't there comes with the shares the server does have, to pick
 * from.
 */
class ServerFormViewModel(
    kind: Server.Kind,
    private val serverId: String?,
    private val servers: Servers,
    private val check: ServerCheck,
    private val shares: ServerShares,
    private val savedState: SavedStateHandle,
    private val library: ServerLibrary,
    /** Frees the room a book's copy kept offline takes, by its fingerprint, if there's one. */
    private val freeOffline: suspend (String) -> Unit = {},
) : ViewModel() {

    private val id: String =
        serverId ?: savedState[ID] ?: UUID.randomUUID().toString().also { savedState[ID] = it }
    private val restored: ServerDraft? = savedState.get<String>(DRAFT)?.let(json::decodeFromString)
    private val _state =
        MutableStateFlow(
            ServerFormUiState(
                kind = kind,
                editing = serverId != null,
                draft = restored ?: ServerDraft(port = kind.defaultPort.toString()),
            )
        )
    val state: StateFlow<ServerFormUiState> = _state.asStateFlow()

    private var privateKey = ""
    /** The host key the user trusts, and the host and port it belongs to. */
    private var pinned: Pinned? = null
    private var connecting: Job? = null

    /** The server as saved, when it's being edited. */
    private var saved: Server? = null

    /** Its secret as saved. */
    private var savedSecret = Secret()

    /**
     * Whether the server goes on to choosing its folders once it's saved, as Choose folders asked,
     * until the check fails: Save after that just saves.
     */
    private var thenChoose = false

    /** Whether taking the server's folders out of the library, for a new share, was agreed to. */
    private var shareChangeAgreed = false

    /** Whether kendai may use the home network, as Android said when Connect was last tapped. */
    private var homeNetwork = true

    /**
     * A check that fails in a way nobody foresaw, a library's bug say, goes back to the fields,
     * saying what it was, rather than closing kendai.
     */
    private val unforeseen = CoroutineExceptionHandler { _, e ->
        val what = listOfNotNull(e.javaClass.simpleName, e.message).joinToString(": ")
        thenChoose = false
        _state.update {
            it.copy(
                step = ServerFormUiState.Step.Filling,
                failure = ServerFormUiState.Failure.Unexpected(what),
            )
        }
    }

    init {
        if (serverId != null) viewModelScope.launch { load(serverId) }
    }

    fun edit(change: (ServerDraft) -> ServerDraft) {
        _state.update { noted(it.copy(draft = change(it.draft), failure = null)) }
        savedState[DRAFT] = json.encodeToString(_state.value.draft)
    }

    fun setPassword(password: String) {
        _state.update { noted(it.copy(password = password, failure = null)) }
    }

    fun setPassphrase(passphrase: String) {
        _state.update { noted(it.copy(passphrase = passphrase, failure = null)) }
    }

    /** Takes the private key in [file], if it could be read and is one. */
    fun useKey(file: KeyFile) {
        if (file is KeyFile.Read && looksLikePrivateKey(file.text)) {
            privateKey = file.text
            _state.update { it.copy(hasKey = true, failure = null) }
            edit { it.copy(keyName = file.name) }
            return
        }
        val failure =
            when (file) {
                KeyFile.TooBig -> ServerFormUiState.Failure.KeyTooBig
                KeyFile.Unreadable -> ServerFormUiState.Failure.KeyUnreadable
                is KeyFile.Read -> ServerFormUiState.Failure.NotAKey
            }
        _state.update { it.copy(failure = failure) }
    }

    /**
     * Checks the details work, then saves the server, going on to choosing its folders if it's new,
     * on a new share, or Choose folders asked to. A new share takes the server's folders out of the
     * library, as they're in the old one, so that's agreed to first. Kept off the home network, as
     * [homeNetwork] says, a server plainly on it can't answer, which is said at once.
     */
    fun connect(homeNetwork: Boolean = this.homeNetwork) {
        this.homeNetwork = homeNetwork
        val form = _state.value
        val server = serverOf(form)
        if (!homeNetwork && LocalNetwork.plainlyLocal(server.host)) {
            connecting?.cancel()
            thenChoose = false
            _state.update {
                it.copy(
                    step = ServerFormUiState.Step.Filling,
                    failure = ServerFormUiState.Failure.Unreachable,
                )
            }
            return
        }
        val secret = secretOf(form)
        val before = saved
        val newShare = before != null && changesShare(before, server, form.held)
        if (newShare && !shareChangeAgreed) {
            _state.update { it.copy(step = ServerFormUiState.Step.ShareChange(before.share)) }
            return
        }
        connecting?.cancel()
        connecting =
            viewModelScope.launch(unforeseen) {
                _state.update { it.copy(step = ServerFormUiState.Step.Connecting, failure = null) }
                try {
                    check.check(server, secret)
                    // A check can't be stopped part-way: one that was cancelled may still finish.
                    ensureActive()
                    save(server, secret, edited = before != null, newShare = newShare)
                    _state.update {
                        val next = !it.editing || newShare || thenChoose
                        it.copy(done = true, toChoose = if (next) server.id else null)
                    }
                } catch (e: FileSystemException) {
                    val found =
                        if (e is FileSystemException.ShareMissing) sharesOn(server, secret)
                        else emptyList()
                    ensureActive()
                    _state.update { it.withRefusal(e, server, found) }
                    // A key to trust isn't a failure: trusted, it connects again, going on as
                    // asked.
                    if (_state.value.failure != null) thenChoose = false
                }
            }
    }

    /** Puts [share], one the server has, in the Share field, keeping any folders typed after it. */
    fun useShare(share: String) {
        edit { draft ->
            draft.copy(share = (listOf(share) + shareNames(draft).drop(1)).joinToString("/"))
        }
        _state.update { it.copy(revision = it.revision + 1) }
    }

    /** Agrees to the server's folders leaving the library for its new share, and connects. */
    fun changeShare() {
        shareChangeAgreed = true
        _state.update { it.copy(step = ServerFormUiState.Step.Filling) }
        connect()
    }

    /** Goes on to choosing the server's folders once it's saved, as Choose folders asks to. */
    fun chooseOnceSaved() {
        thenChoose = true
    }

    /** Trusts the key the server sent, then connects again with it pinned. */
    fun trust() {
        val trust = _state.value.step as? ServerFormUiState.Step.Trust ?: return
        pinned = Pinned(trust.key, trust.host, trust.port)
        _state.update { it.copy(step = ServerFormUiState.Step.Filling) }
        connect()
    }

    /**
     * Saves [server] with its [secret]. On a [newShare], its folders leave the library first; else,
     * [edited], it's looked through again, so what was wrong with it, such as a refused login,
     * isn't said once it's put right.
     */
    private suspend fun save(server: Server, secret: Secret, edited: Boolean, newShare: Boolean) {
        if (newShare) takeOutOfLibrary(server.id)
        servers.save(server, secret)
        if (edited && !newShare) library.lookThrough(server.id)
    }

    /** Stops connecting, or turns down the key or the new share, and goes back to the fields. */
    fun cancel() {
        connecting?.cancel()
        thenChoose = false
        _state.update { it.copy(step = ServerFormUiState.Step.Filling) }
    }

    /**
     * Forgets the server being edited, and its secret, and takes its folders out of the library,
     * freeing the room its books kept offline took. Nothing on the server changes.
     */
    fun remove() {
        val serverId = serverId ?: return
        connecting?.cancel()
        viewModelScope.launch {
            takeOutOfLibrary(serverId)
            servers.remove(serverId)
            _state.update { it.copy(done = true) }
        }
    }

    /**
     * Takes the server's folders out of the library, and frees the room taken by the copies kept
     * offline of its books on no other server now, which would be out of sight.
     */
    private suspend fun takeOutOfLibrary(serverId: String) {
        library.removeServer(serverId).forEach { freeOffline(it) }
    }

    private suspend fun load(serverId: String) {
        val server = servers.find(serverId) ?: return
        saved = server
        val held = library.heldOn(serverId)
        // A secret the device can no longer open: the login is simply entered again.
        val secret =
            try {
                servers.secret(serverId)
            } catch (_: SecretLost) {
                Secret()
            }
        privateKey = secret.privateKey
        savedSecret = secret
        server.trustedKey?.let { pinned = Pinned(it, server.host, server.port) }
        _state.update {
            noted(
                it.copy(
                    // The key comes from what's saved, so its name does too.
                    draft = restored?.copy(keyName = server.keyName) ?: draftOf(server),
                    password = secret.password,
                    passphrase = secret.passphrase,
                    hasKey = secret.privateKey.isNotEmpty(),
                    revision = it.revision + 1,
                    held = held,
                )
            )
        }
    }

    /** [form], noting whether what's typed would reach the server another way than what's saved. */
    private fun noted(form: ServerFormUiState): ServerFormUiState {
        val saved = saved ?: return form
        val typed = serverOf(form).copy(name = saved.name, trustedKey = saved.trustedKey)
        return form.copy(unsaved = typed != saved || secretOf(form) != savedSecret)
    }

    /** Whether [server] is on another share than [before], one with library folders. */
    private fun changesShare(before: Server, server: Server, held: ServerLibrary.Held) =
        server.kind == Server.Kind.Smb &&
            held.folders > 0 &&
            !server.share.equals(before.share, ignoreCase = true)

    private fun serverOf(form: ServerFormUiState): Server {
        val draft = form.draft
        val (host, port) = addressOf(form)
        val signIn =
            when (form.kind) {
                Server.Kind.Smb -> draft.signIn.takeIf { it == Server.SignIn.Guest }
                Server.Kind.Sftp -> draft.signIn.takeIf { it == Server.SignIn.Key }
            } ?: Server.SignIn.Password
        return Server(
            id = id,
            name = draft.name.trim().ifEmpty { host },
            kind = form.kind,
            host = host,
            port = port,
            share = if (form.kind == Server.Kind.Smb) form.shareName else "",
            folder = folderOf(draft, form.kind),
            username = if (signIn == Server.SignIn.Guest) "" else draft.username.trim(),
            signIn = signIn,
            keyName = if (signIn == Server.SignIn.Key) draft.keyName else "",
            trustedKey = pinned?.takeIf { it.host == host && it.port == port }?.key,
        )
    }

    /** The shares [server] has, or none when it can't say: the message then stands alone. */
    private suspend fun sharesOn(server: Server, secret: Secret): List<String> =
        try {
            shares.shares(server, secret)
        } catch (_: FileSystemException) {
            emptyList()
        }

    private fun secretOf(form: ServerFormUiState): Secret =
        when (serverOf(form).signIn) {
            Server.SignIn.Password -> Secret(password = form.password)
            Server.SignIn.Key -> Secret(privateKey = privateKey, passphrase = form.passphrase)
            Server.SignIn.Guest -> Secret()
        }

    private data class Pinned(val key: HostKey, val host: String, val port: Int)

    companion object {
        private const val ID = "id"
        private const val DRAFT = "draft"
        private val json = Json { ignoreUnknownKeys = true }

        fun factory(kind: Server.Kind, serverId: String?): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    val container = (this[APPLICATION_KEY] as KendaiApplication).container
                    ServerFormViewModel(
                        kind = kind,
                        serverId = serverId,
                        servers = container.servers,
                        check = container.serverCheck,
                        shares = container.serverShares,
                        savedState = createSavedStateHandle(),
                        library = container.library,
                        freeOffline = container.offline::remove,
                    )
                }
            }
    }
}

/** The host and port to connect to. SMB's Host field may end in `:port`; SFTP has its own. */
private fun addressOf(form: ServerFormUiState): Pair<String, Int> {
    val host = form.draft.host.trim()
    return when (form.kind) {
        Server.Kind.Smb -> {
            val match = HOST_AND_PORT.matchEntire(host)
            val port = match?.groupValues?.get(2)?.let(::portOf)
            if (match != null && port != null) match.groupValues[1] to port
            else host to form.kind.defaultPort
        }
        Server.Kind.Sftp -> host to (portOf(form.draft.port) ?: form.kind.defaultPort)
    }
}

private val HOST_AND_PORT = Regex("""([^:\[\]]+):(\d+)""")

private const val MAX_PORT = 65_535

/** A port number, if [text] is one. */
internal fun portOf(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..MAX_PORT }

private fun draftOf(server: Server) =
    ServerDraft(
        name = server.name,
        host =
            if (server.kind == Server.Kind.Smb && server.port != server.kind.defaultPort) {
                "${server.host}:${server.port}"
            } else {
                server.host
            },
        port = server.port.toString(),
        share = server.share,
        folder = server.folder,
        username = server.username,
        signIn = server.signIn,
        keyName = server.keyName,
    )

/**
 * The names in the Share field: the share, then any folders in it, so Media/Photos is the Media
 * share, starting in Photos. A whole address pasted in, such as smb://nas/Media or \\nas\Media as
 * Windows writes it, is the same without the server's name.
 */
private fun shareNames(draft: ServerDraft): List<String> {
    val typed = draft.share.trim()
    if (typed.startsWith(SMB_SCHEME, ignoreCase = true)) {
        // A link names its server first, and may write a space as %20.
        val path =
            try {
                URI(typed).path
            } catch (_: URISyntaxException) {
                null
            }
        return path?.let(::namesIn) ?: namesIn(typed.drop(SMB_SCHEME.length)).drop(1)
    }
    val names = namesIn(typed)
    // \\nas\Media names its server first; \\Media has no room for one, so it's the share.
    val withServer = (typed.startsWith("\\\\") || typed.startsWith("//")) && names.size > 1
    return if (withServer) names.drop(1) else names
}

private fun namesIn(path: String) = path.split('/', '\\').filter { it.isNotBlank() }

private const val SMB_SCHEME = "smb://"

/** The folder to start in, with anything typed after the share's name in front. */
private fun folderOf(draft: ServerDraft, kind: Server.Kind): String {
    val afterShare = if (kind == Server.Kind.Smb) shareNames(draft).drop(1) else emptyList()
    val folder = draft.folder.trim().trim('/', '\\').replace('\\', '/')
    return (afterShare + listOfNotNull(folder.ifEmpty { null })).joinToString("/")
}

/** OpenSSH, PEM and PuTTY private keys all say what they are on their first line. */
private fun looksLikePrivateKey(text: String): Boolean {
    val start = text.trimStart().take(KEY_HEADER_CHARS)
    return "PRIVATE KEY" in start || start.startsWith("PuTTY-User-Key-File")
}

private const val KEY_HEADER_CHARS = 64

/**
 * Why [share] wouldn't open, by the [shares] the server has: it isn't one of them, or it is, but
 * the server can't open it. Samba says a share isn't there when it can't open its folder.
 */
private fun shareFailure(share: String, shares: List<String>): ServerFormUiState.Failure =
    if (shares.any { it.equals(share, ignoreCase = true) }) {
        ServerFormUiState.Failure.ShareUnavailable
    } else {
        ServerFormUiState.Failure.ShareMissing(shares)
    }

/** What the user is told of a server out of reach, by [why] the network says it was. */
private fun failureOf(why: FileSystemException.Unreachable.Why): ServerFormUiState.Failure =
    when (why) {
        FileSystemException.Unreachable.Why.NoAnswer -> ServerFormUiState.Failure.Unreachable
        FileSystemException.Unreachable.Why.UnknownName -> ServerFormUiState.Failure.UnknownName
        FileSystemException.Unreachable.Why.Refused -> ServerFormUiState.Failure.Refused
    }

/** The form after [e] turned [server] down; a missing share comes with the server's [shares]. */
private fun ServerFormUiState.withRefusal(
    e: FileSystemException,
    server: Server,
    shares: List<String>,
): ServerFormUiState {
    val filling = copy(step = ServerFormUiState.Step.Filling)
    return when (e) {
        is FileSystemException.HostKeyUnknown ->
            copy(step = ServerFormUiState.Step.Trust(e.key, null, server.host, server.port))
        is FileSystemException.HostKeyChanged ->
            copy(
                step =
                    ServerFormUiState.Step.Trust(e.presented, e.trusted, server.host, server.port)
            )
        is FileSystemException.Unreachable -> filling.copy(failure = failureOf(e.why))
        is FileSystemException.AuthFailed ->
            filling.copy(failure = ServerFormUiState.Failure.LoginRefused)
        is FileSystemException.BadKey -> filling.copy(failure = ServerFormUiState.Failure.BadKey)
        is FileSystemException.ShareMissing ->
            filling.copy(failure = shareFailure(server.share, shares))
        is FileSystemException.AccessDenied ->
            filling.copy(failure = ServerFormUiState.Failure.Locked)
        is FileSystemException.NotFound ->
            filling.copy(failure = ServerFormUiState.Failure.FolderMissing)
        is FileSystemException.Unreadable,
        is FileSystemException.Unwritable ->
            filling.copy(failure = ServerFormUiState.Failure.Unreadable)
        is FileSystemException.SecurityKeyNeeded ->
            filling.copy(failure = ServerFormUiState.Failure.SecurityKey)
        is FileSystemException.GuestRefused ->
            filling.copy(failure = ServerFormUiState.Failure.GuestRefused)
        is FileSystemException.Incompatible ->
            filling.copy(failure = ServerFormUiState.Failure.Incompatible)
    }
}
