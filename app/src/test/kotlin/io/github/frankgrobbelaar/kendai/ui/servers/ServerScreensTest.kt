package io.github.frankgrobbelaar.kendai.ui.servers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.HostKey
import io.github.frankgrobbelaar.kendai.library.ServerLibrary
import io.github.frankgrobbelaar.kendai.servers.ReversingCipher
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.ServerCheck
import io.github.frankgrobbelaar.kendai.servers.ServerShares
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class ServerScreensTest {
    @get:Rule val compose = createComposeRule()

    private val servers =
        Servers(
            ServerStore(MemoryStore()),
            // Sealed at once, so a save the form starts is done when it says.
            StoredSecrets(MemoryStore(), ReversingCipher(), io = Dispatchers.Unconfined),
        )
    private var answer: (Server) -> Unit = {}
    private var found: List<String> = emptyList()
    private var done = false
    private var foldersOf: String? = null

    private fun form(kind: Server.Kind, serverId: String? = null) {
        val viewModel =
            ServerFormViewModel(
                kind = kind,
                serverId = serverId,
                servers = servers,
                check = ServerCheck { server, _ -> answer(server) },
                shares = ServerShares { _, _ -> found },
                savedState = SavedStateHandle(),
                library = FakeServerLibrary(),
            )
        compose.setContent {
            KendaiTheme {
                ServerFormRoute(
                    kind = kind,
                    serverId = serverId,
                    onDone = { done = true },
                    onChooseFolders = { done = true },
                    onFolders = { foldersOf = it },
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
    }

    /** Types [text] into the field labelled [label]. */
    private fun type(label: String, text: String) {
        compose
            .onNode(hasText(label) and hasSetTextAction())
            .performScrollTo()
            .performTextInput(text)
    }

    private fun saved() = runBlocking { servers.all.first() }

    /** The form's actions, doing nothing but what's given. */
    private fun actions(
        onConnect: () -> Unit = {},
        onAllowHomeNetwork: () -> Unit = {},
        onFolders: () -> Unit = {},
        onChooseOnceSaved: () -> Unit = {},
    ) =
        ServerFormActions(
            onEdit = {},
            onPassword = {},
            onPassphrase = {},
            onPickKey = {},
            onConnect = onConnect,
            onAllowHomeNetwork = onAllowHomeNetwork,
            onCancel = {},
            onTrust = {},
            onChangeShare = {},
            onUseShare = {},
            onRemove = {},
            onFolders = onFolders,
            onChooseOnceSaved = onChooseOnceSaved,
            onBack = {},
        )

    @Test
    fun `the two kinds of server are each said in a line, and either opens its form`() {
        val picked = mutableListOf<Server.Kind>()
        compose.setContent {
            KendaiTheme { AddServerScreen(onPick = { picked += it }, onBack = {}) }
        }

        compose.onNodeWithText("Pick how kendai talks to the server.").assertExists()
        compose.onNodeWithText("A shared folder on a NAS or a Windows PC").assertExists()
        compose
            .onNodeWithText("Passwords and keys are encrypted on this phone and never leave it.")
            .assertExists()
        compose.onNodeWithText("SMB").performClick()
        compose.onNodeWithText("SFTP").performClick()

        assertEquals(listOf(Server.Kind.Smb, Server.Kind.Sftp), picked)
    }

    @Test
    fun `an SMB server is saved once what was typed has been checked`() {
        form(Server.Kind.Smb)
        compose.onNodeWithText("Connect").assertIsNotEnabled()

        type("Name", "NAS")
        type("Host", "nas")
        type("Share", "Media")
        type("Username", "sam")
        type("Password", "test-password")
        compose.onNodeWithText("Connect").assertIsEnabled().performClick()
        compose.waitForIdle()

        assertTrue(done)
        val nas = saved().single()
        assertEquals(
            listOf("NAS", "nas", "Media", "sam"),
            with(nas) { listOf(name, host, share, username) },
        )
    }

    @Test
    fun `a login turned down says so, and a share that isn't there offers the server's`() {
        answer = { server ->
            when {
                server.username != "sam" -> throw FileSystemException.AuthFailed(server.host)
                server.share != "Books" -> throw FileSystemException.ShareMissing(server.share)
            }
        }
        found = listOf("Books", "Comics")
        form(Server.Kind.Smb)
        type("Name", "NAS")
        type("Host", "nas")
        type("Share", "Bokos")
        type("Username", "pam")
        type("Password", "test-password")

        compose.onNodeWithText("Connect").performClick()
        compose
            .onNodeWithText("nas didn't accept the login. Check the username and password.")
            .assertExists()

        compose.onNode(hasText("Username") and hasSetTextAction()).performTextClearance()
        type("Username", "sam")
        compose.onNodeWithText("Connect").performClick()
        compose
            .onNodeWithText("There's no share called Bokos on nas. It has these instead:")
            .assertExists()

        compose.onNodeWithText("Books").performClick()
        compose.onNodeWithText("Connect").performClick()
        compose.waitForIdle()

        assertTrue(done)
        assertEquals("Books", saved().single().share)
    }

    @Test
    fun `a server seen for the first time shows its key to trust before it's saved`() {
        val key = HostKey("ssh-ed25519", "SHA256:Qm4rT0vXb8LkP2nE7sWd9yHc3JfA6uZiR1gToM5qNeU")
        answer = { server ->
            if (server.trustedKey != key) throw FileSystemException.HostKeyUnknown(key)
        }
        form(Server.Kind.Sftp)

        type("Name", "Seedbox")
        type("Host", "seedbox")
        type("Username", "sam")
        type("Password", "test-password")
        compose.onNodeWithText("Connect").performClick()

        compose.onNodeWithText("Trust Seedbox's key?").assertExists()
        compose.onNodeWithText(key.fingerprint).assertExists()
        compose.onNodeWithText("ED25519 KEY").assertExists()
        assertTrue(saved().isEmpty())

        compose.onNodeWithText("Trust and connect").performClick()
        compose.waitForIdle()

        assertTrue(done)
        assertEquals(key, saved().single().trustedKey)
    }

    @Test
    fun `a key that changed is shown beside the one trusted, each with its kind`() {
        val trusted = HostKey("ssh-rsa", "SHA256:trusted-when-it-was-added")
        val sent = HostKey("ecdsa-sha2-nistp256", "SHA256:sent-this-time")
        val seedbox =
            Server(
                "seedbox",
                "Seedbox",
                Server.Kind.Sftp,
                "seedbox",
                22,
                username = "sam",
                trustedKey = trusted,
            )
        runBlocking { servers.save(seedbox, Secret(password = "test-password")) }
        answer = { server ->
            server.trustedKey
                ?.takeIf { it != sent }
                ?.let { throw FileSystemException.HostKeyChanged(it, sent) }
        }
        form(Server.Kind.Sftp, serverId = "seedbox")

        compose.onNodeWithText("Save").performClick()

        compose.onNodeWithText("Seedbox's key has changed").assertExists()
        compose.onNodeWithText("TRUSTED RSA KEY").assertExists()
        compose.onNodeWithText(trusted.fingerprint).assertExists()
        compose.onNodeWithText("ECDSA KEY IT SENT NOW").assertExists()
        compose.onNodeWithText(sent.fingerprint).assertExists()
    }

    @Test
    fun `kept off the home network, Connect asks to be let on it, as long as that's why`() {
        val state =
            ServerFormUiState(
                kind = Server.Kind.Smb,
                editing = false,
                draft = ServerDraft(host = "192.168.1.5", share = "Books", username = "sam"),
                password = "test-password",
                failure = ServerFormUiState.Failure.Unreachable,
            )
        var blocked by mutableStateOf(true)
        val tapped = mutableListOf<String>()
        compose.setContent {
            KendaiTheme {
                ServerFormScreen(
                    state = state,
                    actions =
                        actions(
                            onConnect = { tapped += "connect" },
                            onAllowHomeNetwork = { tapped += "allow" },
                        ),
                    localNetworkBlocked = blocked,
                )
            }
        }

        compose
            .onNodeWithText("Android is keeping kendai off your home network", substring = true)
            .assertExists()
        compose.onNodeWithText("Connect").performClick()
        // Allowed since, in Android's settings say: Connect is just Connect again.
        blocked = false
        compose.onNodeWithText("Connect").performClick()

        assertEquals(listOf("allow", "connect"), tapped)
    }

    @Test
    fun `a server being edited has its folders chosen from the form`() {
        val nas = Server("nas", "NAS", Server.Kind.Smb, "nas", 445, share = "Media")
        runBlocking { servers.save(nas, Secret(password = "test-password")) }
        form(Server.Kind.Smb, serverId = "nas")

        compose
            .onNodeWithContentDescription("Choose folders on NAS")
            .performScrollTo()
            .performClick()

        assertEquals("nas", foldersOf)
        assertFalse(done)
    }

    @Test
    fun `Choose folders asks to save what's typed first, as it looks at the server as saved`() {
        var state by
            mutableStateOf(
                ServerFormUiState(
                    kind = Server.Kind.Smb,
                    editing = true,
                    draft =
                        ServerDraft(
                            name = "NAS",
                            host = "nas.tailnet",
                            share = "Media",
                            username = "sam",
                        ),
                    password = "test-password",
                    unsaved = true,
                )
            )
        val tapped = mutableListOf<String>()
        compose.setContent {
            KendaiTheme {
                ServerFormScreen(
                    state = state,
                    actions =
                        actions(
                            onConnect = { tapped += "connect" },
                            onFolders = { tapped += "folders" },
                            onChooseOnceSaved = { tapped += "choose once saved" },
                        ),
                )
            }
        }
        val chooseFolders = compose.onNodeWithContentDescription("Choose folders on NAS")

        chooseFolders.performScrollTo().performClick()
        compose.onNodeWithText("Save the changes first?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<String>(), tapped)
        chooseFolders.performClick()
        compose.onNode(hasText("Save") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("choose once saved", "connect"), tapped)

        // Saved, it goes straight to them.
        tapped.clear()
        state = state.copy(unsaved = false)
        chooseFolders.performClick()
        assertEquals(listOf("folders"), tapped)
    }

    @Test
    fun `a server is removed only once that's confirmed`() {
        val nas = Server("nas", "NAS", Server.Kind.Smb, "nas", 445, share = "Media")
        runBlocking { servers.save(nas, Secret(password = "test-password")) }
        form(Server.Kind.Smb, serverId = "nas")
        compose.onNodeWithText("Save").assertExists()

        compose.onNodeWithContentDescription("Remove NAS").performClick()
        compose
            .onNodeWithText(
                "Kendai forgets NAS and how to sign in to it. Nothing on the server changes."
            )
            .assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf(nas), saved())

        compose.onNodeWithContentDescription("Remove NAS").performClick()
        compose.onNode(hasText("Remove") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()

        assertTrue(done)
        assertTrue(saved().isEmpty())
    }

    @Test
    fun `removing a server says how many books leave with it, or that none do`() {
        var held by
            mutableStateOf(ServerLibrary.Held(folders = 3, books = 5, leaving = 3, kept = 2))
        compose.setContent {
            KendaiTheme { RemoveDialog(name = "NAS", held = held, onRemove = {}, onCancel = {}) }
        }
        val forgets = "Kendai forgets NAS and how to sign in to it. Nothing on the server changes."

        compose
            .onNodeWithText(
                "$forgets Its 3 library folders leave the library, with 3 books. The 2 books " +
                    "kept offline from it leave the device. Places, bookmarks and highlights in " +
                    "its books stay, should they come back."
            )
            .assertExists()

        held = ServerLibrary.Held(folders = 1, books = 2, leaving = 0)
        compose
            .onNodeWithText(
                "$forgets Its library folder leaves the library. Its books stay, as each is in " +
                    "another library folder too."
            )
            .assertExists()

        held = ServerLibrary.Held(folders = 2, books = 0, leaving = 0)
        compose.onNodeWithText("$forgets Its 2 library folders leave the library.").assertExists()
    }

    @Test
    fun `a new share says how many books kept offline leave the device, unless found again`() {
        var kept by mutableIntStateOf(1)
        compose.setContent {
            KendaiTheme {
                ShareChangeDialog(
                    name = "NAS",
                    share = "Media",
                    kept = kept,
                    onChange = {},
                    onCancel = {},
                )
            }
        }
        val leaves =
            "Kendai's library folders on NAS are in the share Media, so changing it takes them " +
                "and their books out of the library. Nothing on the server changes."

        compose
            .onNodeWithText(
                "$leaves The book kept offline from it leaves the device, unless kendai finds " +
                    "it again on the new share."
            )
            .assertExists()

        kept = 0
        compose.onNodeWithText(leaves).assertExists()
    }
}
