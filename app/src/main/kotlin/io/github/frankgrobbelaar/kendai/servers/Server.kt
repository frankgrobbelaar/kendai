package io.github.frankgrobbelaar.kendai.servers

import io.github.frankgrobbelaar.kendai.files.HostKey
import kotlinx.serialization.Serializable

/** An SMB share or SFTP server the user added. Its password or key lives apart, in [Secrets]. */
@Serializable
data class Server(
    val id: String,
    val name: String,
    val kind: Kind,
    val host: String,
    val port: Int,
    /** The SMB share; empty for SFTP. */
    val share: String = "",
    /** The folder inside the share or on the server that kendai starts in; empty for the top. */
    val folder: String = "",
    val username: String = "",
    val signIn: SignIn = SignIn.Password,
    /** The private key file's name, to show which one is in use. */
    val keyName: String = "",
    /** The SFTP server's key, trusted when the server was added; none until it is. */
    val trustedKey: HostKey? = null,
) {
    /** The top folder kendai sees on this server. */
    val root: String
        get() = "/" + folder.trim('/')

    enum class Kind(val defaultPort: Int) {
        Smb(445),
        Sftp(22),
    }

    enum class SignIn {
        Password,
        Key,
        Guest,
    }
}

/** What signs kendai in to a server. Only ever stored encrypted. */
@Serializable
data class Secret(
    val password: String = "",
    val privateKey: String = "",
    val passphrase: String = "",
) {
    /** Never the secret itself, should one ever be printed. */
    override fun toString() = "Secret(…)"
}
