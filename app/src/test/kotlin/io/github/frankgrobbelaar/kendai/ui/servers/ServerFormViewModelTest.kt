package io.github.frankgrobbelaar.kendai.ui.servers

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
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
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ServerFormViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val servers =
        Servers(
            ServerStore(MemoryStore()),
            // Sealed at once, so a save the form starts is done when it says.
            StoredSecrets(MemoryStore(), ReversingCipher(), io = Dispatchers.Unconfined),
        )
    private val checked = mutableListOf<Pair<Server, Secret>>()
    private var answer: (Server) -> Unit = {}
    private val check = ServerCheck { server, secret ->
        checked += server to secret
        answer(server)
    }
    private val asked = mutableListOf<Pair<Server, Secret>>()
    private var found: () -> List<String> = { emptyList() }
    private val shares = ServerShares { server, secret ->
        asked += server to secret
        found()
    }

    private fun form(
        kind: Server.Kind,
        serverId: String? = null,
        saved: SavedStateHandle = SavedStateHandle(),
    ) = ServerFormViewModel(kind, serverId, servers, check, shares, saved, library)

    private val library = FakeServerLibrary()

    private fun ServerFormViewModel.fillSmb() {
        edit { it.copy(name = "NAS", host = "nas", share = "Media", username = "sam") }
        setPassword("test-password")
    }

    @Test
    fun `Connect checks the details, then saves the server with its password`() = runTest {
        val form = form(Server.Kind.Smb)
        assertFalse(form.state.value.canConnect)

        form.fillSmb()
        assertTrue(form.state.value.canConnect)
        form.connect()

        assertTrue(form.state.value.done)
        val saved = servers.all.first().single()
        // A new server goes on to choosing its folders.
        assertEquals(saved.id, form.state.value.toChoose)
        assertEquals(listOf("nas", "Media", "sam"), listOf(saved.host, saved.share, saved.username))
        assertEquals(445, saved.port)
        assertEquals("test-password", servers.secret(saved.id).password)
        assertEquals(saved, checked.single().first)
    }

    @Test
    fun `an SMB host can carry its own port`() = runTest {
        val form = form(Server.Kind.Smb)
        form.fillSmb()
        form.edit { it.copy(host = "192.168.1.5:4445") }

        form.connect()

        val saved = servers.all.first().single()
        assertEquals("192.168.1.5" to 4445, saved.host to saved.port)
    }

    @Test
    fun `a check that fails in a way nobody foresaw goes back to the fields, saying what it was`() =
        runTest {
            answer = { throw IllegalStateException("Not a number") }
            val form = form(Server.Kind.Smb)
            form.fillSmb()

            form.connect()

            assertEquals(ServerFormUiState.Step.Filling, form.state.value.step)
            assertEquals(
                ServerFormUiState.Failure.Unexpected("IllegalStateException: Not a number"),
                form.state.value.failure,
            )
            assertTrue(servers.all.first().isEmpty())
        }

    @Test
    fun `a key, a guest or a server kendai can't use is said to be one, not out of reach`() =
        runTest {
            val form = form(Server.Kind.Smb)
            form.fillSmb()
            val failures =
                mapOf(
                    FileSystemException.SecurityKeyNeeded() to
                        ServerFormUiState.Failure.SecurityKey,
                    FileSystemException.GuestRefused("nas") to
                        ServerFormUiState.Failure.GuestRefused,
                    FileSystemException.Incompatible("nas") to
                        ServerFormUiState.Failure.Incompatible,
                )
            for ((refusal, failure) in failures) {
                answer = { throw refusal }

                form.connect()

                assertEquals(failure, form.state.value.failure)
            }
        }

    @Test
    fun `a refused login says so and saves nothing`() = runTest {
        answer = { throw FileSystemException.AuthFailed("nas") }
        val form = form(Server.Kind.Smb)
        form.fillSmb()

        form.connect()

        assertEquals(ServerFormUiState.Failure.LoginRefused, form.state.value.failure)
        assertEquals(ServerFormUiState.Step.Filling, form.state.value.step)
        assertFalse(form.state.value.done)
        assertTrue(servers.all.first().isEmpty())
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `a missing share offers the server's shares, and one tapped goes in the Share field`() =
        runTest {
            answer = { server ->
                if (server.share != "Media 2026")
                    throw FileSystemException.ShareMissing(server.share)
            }
            found = { listOf("Backups", "Media 2026") }
            val form = form(Server.Kind.Smb)
            form.fillSmb()
            form.edit { it.copy(share = "smb://nas/Medai/Books") }

            form.connect()
            assertEquals(
                ServerFormUiState.Failure.ShareMissing(listOf("Backups", "Media 2026")),
                form.state.value.failure,
            )
            // Asked with the details as typed, password and all.
            assertEquals(checked.single(), asked.single())

            // The folder typed after the share stays.
            form.useShare("Media 2026")
            assertEquals("Media 2026/Books", form.state.value.draft.share)
            assertNull(form.state.value.failure)

            form.connect()
            val saved = servers.all.first().single()
            assertEquals("Media 2026" to "Books", saved.share to saved.folder)
        }

    @Test
    fun `a share the server has but won't open says so, offering none`() = runTest {
        answer = { server -> throw FileSystemException.ShareMissing(server.share) }
        // Samba says a share isn't there when it can't open its folder.
        found = { listOf("Backups", "media") }
        val form = form(Server.Kind.Smb)
        form.fillSmb()

        form.connect()

        assertEquals(ServerFormUiState.Failure.ShareUnavailable, form.state.value.failure)
    }

    @Test
    fun `a missing share on a server that can't list its shares is just missing`() = runTest {
        answer = { server -> throw FileSystemException.ShareMissing(server.share) }
        found = { throw FileSystemException.AccessDenied("IPC$") }
        val form = form(Server.Kind.Smb)
        form.fillSmb()

        form.connect()

        assertEquals(ServerFormUiState.Failure.ShareMissing(), form.state.value.failure)
        assertEquals(ServerFormUiState.Step.Filling, form.state.value.step)
    }

    @Test
    fun `a guest needs no username or password`() = runTest {
        val form = form(Server.Kind.Smb)
        form.edit { it.copy(host = "nas", share = "Public", signIn = Server.SignIn.Guest) }

        form.connect()

        val saved = servers.all.first().single()
        assertEquals(Server.SignIn.Guest, saved.signIn)
        assertEquals("nas", saved.name)
    }

    @Test
    fun `the first SFTP connection asks to trust the server's key, then pins it`() = runTest {
        val key = HostKey("ssh-ed25519", "SHA256:abc")
        answer = { server ->
            if (server.trustedKey != key) throw FileSystemException.HostKeyUnknown(key)
        }
        val form = form(Server.Kind.Sftp)
        form.edit { it.copy(host = "seedbox", username = "sam") }
        form.setPassword("test-password")

        form.connect()
        assertEquals(
            ServerFormUiState.Step.Trust(key, replaces = null, host = "seedbox", port = 22),
            form.state.value.step,
        )
        assertTrue(servers.all.first().isEmpty())

        form.trust()
        assertTrue(form.state.value.done)
        assertEquals(key, servers.all.first().single().trustedKey)
    }

    @Test
    fun `a key that changed is shown with the one trusted before`() = runTest {
        val old = HostKey("ssh-rsa", "SHA256:old")
        servers.save(sftpServer(trustedKey = old), Secret(password = "test-password"))
        val sent = HostKey("ecdsa-sha2-nistp256", "SHA256:new")
        answer = { server ->
            server.trustedKey
                ?.takeIf { it != sent }
                ?.let { throw FileSystemException.HostKeyChanged(it, sent) }
        }
        val form = form(Server.Kind.Sftp, serverId = "seedbox")

        form.connect()

        assertEquals(
            ServerFormUiState.Step.Trust(sent, replaces = old, "seedbox", 22),
            form.state.value.step,
        )
        form.cancel()
        assertEquals(ServerFormUiState.Step.Filling, form.state.value.step)
        assertEquals(old, servers.find("seedbox")?.trustedKey)
    }

    @Test
    fun `editing keeps the server's id and key, unless its address changes`() = runTest {
        val seedbox = sftpServer(trustedKey = HostKey("ssh-ed25519", "SHA256:abc"))
        servers.save(seedbox, Secret(password = "test-password"))
        val form = form(Server.Kind.Sftp, serverId = "seedbox")
        assertTrue(form.state.value.editing)
        assertEquals("Seedbox", form.state.value.draft.name)
        assertEquals("test-password", form.state.value.password)

        form.connect()
        assertEquals(seedbox, checked.last().first)

        form.edit { it.copy(host = "seedbox.tailnet") }
        form.connect()
        assertNull(checked.last().first.trustedKey)
        assertEquals("seedbox", checked.last().first.id)
        assertNull(form.state.value.toChoose)
    }

    @Test
    fun `an edited server is looked through again, so what was wrong with it goes`() = runTest {
        val adding = form(Server.Kind.Smb)
        adding.fillSmb()
        adding.connect()
        assertTrue(adding.state.value.done)
        // A new server's folders aren't chosen yet, so there's nothing on it to look through.
        assertEquals(emptyList<String>(), library.looked)

        val saved = servers.all.first().single()
        val editing = form(Server.Kind.Smb, serverId = saved.id)
        editing.setPassword("another-password")
        editing.connect()

        assertTrue(editing.state.value.done)
        assertEquals(listOf(saved.id), library.looked)
    }

    @Test
    fun `editing, the form knows when what's typed would reach the server another way`() = runTest {
        servers.save(sftpServer(), Secret(password = "test-password"))
        val form = form(Server.Kind.Sftp, serverId = "seedbox")
        assertFalse(form.state.value.unsaved)

        // A new name reaches it the same way.
        form.edit { it.copy(name = "Box") }
        assertFalse(form.state.value.unsaved)
        form.edit { it.copy(host = "seedbox.tailnet") }
        assertTrue(form.state.value.unsaved)
        form.edit { it.copy(host = "seedbox") }
        assertFalse(form.state.value.unsaved)
        form.setPassword("another-password")
        assertTrue(form.state.value.unsaved)
    }

    @Test
    fun `a key picked again is a change only if it's another key, whatever it's called`() =
        runTest {
            val key = "-----BEGIN OPENSSH PRIVATE KEY-----\nOLD\n"
            val keyed = sftpServer().copy(signIn = Server.SignIn.Key, keyName = "id_test")
            servers.save(keyed, Secret(privateKey = key))
            val form = form(Server.Kind.Sftp, serverId = "seedbox")

            form.useKey(KeyFile.Read("id_test", key))
            assertFalse(form.state.value.unsaved)
            form.useKey(KeyFile.Read("id_test", "-----BEGIN OPENSSH PRIVATE KEY-----\nNEW\n"))
            assertTrue(form.state.value.unsaved)
        }

    @Test
    fun `asked to choose folders once saved, the form goes on to them, unless it's given up`() =
        runTest {
            servers.save(sftpServer(), Secret(password = "test-password"))
            val givenUp = form(Server.Kind.Sftp, serverId = "seedbox")
            givenUp.edit { it.copy(host = "seedbox.tailnet") }
            givenUp.chooseOnceSaved()
            givenUp.cancel()
            givenUp.connect()
            assertNull(givenUp.state.value.toChoose)

            val form = form(Server.Kind.Sftp, serverId = "seedbox")
            form.edit { it.copy(host = "seedbox.lan") }
            form.chooseOnceSaved()
            form.connect()

            assertEquals("seedbox.lan", servers.find("seedbox")?.host)
            assertEquals("seedbox", form.state.value.toChoose)
        }

    @Test
    fun `a check that fails forgets choosing folders once saved, so a later Save just saves`() =
        runTest {
            servers.save(sftpServer(), Secret(password = "test-password"))
            val failures =
                listOf<(ServerFormViewModel) -> Unit>(
                    { form ->
                        answer = { throw FileSystemException.AuthFailed("seedbox.lan") }
                        form.connect()
                    },
                    { form ->
                        answer = { error("A bug") }
                        form.connect()
                    },
                    { form ->
                        form.edit { it.copy(host = "10.0.2.2") }
                        form.connect(homeNetwork = false)
                    },
                )
            for (fail in failures) {
                val form = form(Server.Kind.Sftp, serverId = "seedbox")
                form.edit { it.copy(host = "seedbox.lan") }
                form.chooseOnceSaved()
                fail(form)
                assertNotNull(form.state.value.failure)

                answer = {}
                form.edit { it.copy(host = "seedbox.lan") }
                form.connect(homeNetwork = true)

                assertTrue(form.state.value.done)
                assertNull(form.state.value.toChoose)
            }
        }

    @Test
    fun `asked to choose folders once saved, trusting the server's key on the way goes on to them`() =
        runTest {
            val key = HostKey("ssh-ed25519", "SHA256:abc")
            servers.save(sftpServer(), Secret(password = "test-password"))
            answer = { server ->
                if (server.trustedKey != key) throw FileSystemException.HostKeyUnknown(key)
            }
            val form = form(Server.Kind.Sftp, serverId = "seedbox")
            form.edit { it.copy(host = "seedbox.lan") }
            form.chooseOnceSaved()

            form.connect()
            form.trust()

            assertEquals("seedbox", form.state.value.toChoose)
        }

    @Test
    fun `kept off the home network, a server plainly on it is out of reach at once`() = runTest {
        val form = form(Server.Kind.Sftp)
        form.edit { it.copy(host = "10.0.2.2", username = "sam") }
        form.setPassword("test-password")

        form.connect(homeNetwork = false)

        assertEquals(ServerFormUiState.Failure.Unreachable, form.state.value.failure)
        assertEquals(ServerFormUiState.Step.Filling, form.state.value.step)
        assertTrue(checked.isEmpty())

        // One that may be on Tailscale is tried as ever.
        form.edit { it.copy(host = "100.101.102.103") }
        form.connect(homeNetwork = false)
        assertEquals("100.101.102.103", checked.single().first.host)
    }

    @Test
    fun `a new share asks first, as it takes the server's folders out of the library`() = runTest {
        val nas = Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
        servers.save(
            nas.copy(share = "Media", username = "sam"),
            Secret(password = "test-password"),
        )
        library.held = ServerLibrary.Held(folders = 2, books = 186, leaving = 186)
        val form = form(Server.Kind.Smb, serverId = "nas")

        // A new host keeps them.
        form.edit { it.copy(host = "nas.tailnet") }
        form.connect()
        assertEquals(emptyList<String>(), library.sharesChanged)

        form.edit { it.copy(share = "Books") }
        form.connect()
        assertEquals(ServerFormUiState.Step.ShareChange(from = "Media"), form.state.value.step)
        assertEquals(1, checked.size)

        form.changeShare()
        assertEquals("Books", checked.last().first.share)
        // Its folders leave the library, but the server stays.
        assertEquals(listOf("nas"), library.sharesChanged)
        assertEquals(emptyList<String>(), library.removed)
        assertEquals("Books", servers.find("nas")?.share)
        // On to choosing folders on the new share, as for a new server.
        assertEquals("nas", form.state.value.toChoose)
    }

    @Test
    fun `removing a server forgets it and its password, and closes the form`() = runTest {
        servers.save(sftpServer(), Secret(password = "test-password"))
        val form = form(Server.Kind.Sftp, serverId = "seedbox")

        form.remove()

        assertTrue(form.state.value.done)
        assertEquals(listOf("seedbox"), library.removed)
        assertTrue(servers.all.first().isEmpty())
        assertEquals(Secret(), servers.secret("seedbox"))
    }

    @Test
    fun `removing a server is done whole, even if the form is left part-way`() = runTest {
        servers.save(sftpServer(), Secret(password = "test-password"))
        val form = form(Server.Kind.Sftp, serverId = "seedbox")
        val gate = CompletableDeferred<Unit>()
        library.gate = gate

        form.remove()
        // Back, as the library takes the server's folders out.
        form.viewModelScope.cancel()
        gate.complete(Unit)

        assertEquals(listOf("seedbox"), library.removed)
        assertTrue(servers.all.first().isEmpty())
    }

    @Test
    fun `a new share is saved whole, even if the form is left part-way`() = runTest {
        val nas = Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
        servers.save(
            nas.copy(share = "Media", username = "sam"),
            Secret(password = "test-password"),
        )
        library.held = ServerLibrary.Held(folders = 2, books = 186, leaving = 186)
        val form = form(Server.Kind.Smb, serverId = "nas")
        form.edit { it.copy(share = "Books") }
        form.connect()
        val gate = CompletableDeferred<Unit>()
        library.gate = gate

        form.changeShare()
        // Back, as the library takes the server's folders out.
        form.viewModelScope.cancel()
        gate.complete(Unit)

        assertEquals(listOf("nas"), library.sharesChanged)
        assertEquals("Books", servers.find("nas")?.share)
    }

    @Test
    fun `what was typed comes back after Android closes kendai, but never a password`() = runTest {
        val saved = SavedStateHandle()
        val before = form(Server.Kind.Smb, saved = saved)
        before.fillSmb()

        val after = form(Server.Kind.Smb, saved = saved)

        assertEquals(before.state.value.draft, after.state.value.draft)
        assertEquals("", after.state.value.password)
        assertFalse(saved.keys().any { "test-password" in saved.get<Any>(it).toString() })
    }

    @Test
    fun `a file that isn't a private key is turned away`() {
        val form = form(Server.Kind.Sftp)
        form.edit { it.copy(signIn = Server.SignIn.Key) }

        form.useKey(KeyFile.Read("photo.jpg", "not a key"))
        assertEquals(ServerFormUiState.Failure.NotAKey, form.state.value.failure)
        assertFalse(form.state.value.hasKey)

        form.useKey(KeyFile.Read("id_ed25519", "-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA\n"))
        assertTrue(form.state.value.hasKey)
        assertEquals("id_ed25519", form.state.value.draft.keyName)
    }

    @Test
    fun `a key file that can't be read, or is too big to be a key, is said to be so`() {
        val form = form(Server.Kind.Sftp)
        form.edit { it.copy(signIn = Server.SignIn.Key) }

        form.useKey(KeyFile.Unreadable)
        assertEquals(ServerFormUiState.Failure.KeyUnreadable, form.state.value.failure)

        form.useKey(KeyFile.TooBig)
        assertEquals(ServerFormUiState.Failure.KeyTooBig, form.state.value.failure)
        assertFalse(form.state.value.hasKey)
    }

    @Test
    fun `a key picked before Android closed kendai goes with its name, not under the old key`() =
        runTest {
            val oldKey = "-----BEGIN OPENSSH PRIVATE KEY-----\nOLD\n"
            val keyed = sftpServer().copy(signIn = Server.SignIn.Key, keyName = "id_old")
            servers.save(keyed, Secret(privateKey = oldKey))
            val saved = SavedStateHandle()
            val before = form(Server.Kind.Sftp, serverId = "seedbox", saved = saved)
            before.useKey(KeyFile.Read("id_new", "-----BEGIN OPENSSH PRIVATE KEY-----\nNEW\n"))

            val after = form(Server.Kind.Sftp, serverId = "seedbox", saved = saved)
            assertEquals("id_old", after.state.value.draft.keyName)
            after.connect()

            assertEquals("id_old", servers.find("seedbox")?.keyName)
            assertEquals(oldKey, servers.secret("seedbox").privateKey)
        }

    @Test
    fun `the form is never printed with its password or passphrase`() {
        val state =
            ServerFormUiState(
                kind = Server.Kind.Sftp,
                editing = false,
                draft = ServerDraft(host = "seedbox"),
                password = "test-password",
                passphrase = "test-passphrase",
            )

        val printed = state.toString()

        assertTrue("seedbox" in printed)
        assertFalse("test-password" in printed || "test-passphrase" in printed)
    }

    @Test
    fun `a share typed with a folder after it starts in that folder`() = runTest {
        val form = form(Server.Kind.Smb)
        form.fillSmb()
        form.edit { it.copy(share = "Media\\Books", folder = "Novels") }

        form.connect()

        val saved = servers.all.first().single()
        assertEquals("Media" to "Books/Novels", saved.share to saved.folder)
    }

    @Test
    fun `a whole SMB address pasted as the share is its share and folder`() = runTest {
        val typed =
            mapOf(
                """\\nas\Media\Books""" to ("Media" to "Books"),
                "smb://nas/Media/Books/" to ("Media" to "Books"),
                "//nas/Media/Books" to ("Media" to "Books"),
                "smb://nas/My%20Books" to ("My Books" to ""),
                "smb://nas/My Books/Comics" to ("My Books" to "Comics"),
                // No room for a server's name: just the share.
                "\\\\Media" to ("Media" to ""),
                "//Media" to ("Media" to ""),
            )
        for ((share, expected) in typed) {
            val form = form(Server.Kind.Smb)
            form.fillSmb()
            form.edit { it.copy(share = share) }

            form.connect()

            val saved = checked.last().first
            assertEquals(share, expected, saved.share to saved.folder)
        }
    }

    @Test
    fun `an address with no share in it can't be connected`() {
        val form = form(Server.Kind.Smb)
        form.fillSmb()

        form.edit { it.copy(share = "smb://nas") }

        assertFalse(form.state.value.canConnect)
    }

    @Test
    fun `a server that can't be reached says why, as far as the network said`() = runTest {
        val form = form(Server.Kind.Smb)
        form.fillSmb()
        val causes =
            mapOf(
                UnknownHostException("nas") to ServerFormUiState.Failure.UnknownName,
                ConnectException("Connection refused") to ServerFormUiState.Failure.Refused,
                SocketTimeoutException("connect timed out") to
                    ServerFormUiState.Failure.Unreachable,
            )

        for ((cause, failure) in causes) {
            answer = { throw FileSystemException.Unreachable("nas", IOException(cause)) }
            form.connect()

            assertEquals(failure, form.state.value.failure)
        }
    }

    @Test
    fun `a check given up on can't change the form`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val stubborn = ServerCheck { _, _ ->
            withContext(NonCancellable) {
                gate.await()
                throw FileSystemException.HostKeyUnknown(HostKey("ssh-ed25519", "SHA256:typo"))
            }
        }
        val form =
            ServerFormViewModel(
                Server.Kind.Sftp,
                null,
                servers,
                stubborn,
                shares,
                SavedStateHandle(),
                library,
            )
        form.edit { it.copy(host = "typo-host", username = "sam") }

        form.connect()
        form.cancel()
        gate.complete(Unit)

        assertEquals(ServerFormUiState.Step.Filling, form.state.value.step)
    }

    private fun sftpServer(trustedKey: HostKey? = null) =
        Server(
            "seedbox",
            "Seedbox",
            Server.Kind.Sftp,
            "seedbox",
            22,
            username = "sam",
            trustedKey = trustedKey,
        )
}
