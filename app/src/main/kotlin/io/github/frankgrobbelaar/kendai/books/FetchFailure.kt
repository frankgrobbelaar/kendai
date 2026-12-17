package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.isServerTop
import java.io.IOException

/** Why a server's book couldn't be fetched. */
enum class FetchFailure {
    /** The server didn't answer, or stopped answering, or its connection kept dropping. */
    OutOfReach,

    /** The server says the file isn't there. */
    Gone,

    /** The server isn't one of kendai's any more. */
    ServerGone,
    LoginRefused,

    /** The server doesn't let guests in. */
    GuestRefused,

    /** Kendai can't open the private key. */
    BadKey,

    /** The private key signs only with a security key plugged in, which kendai can't ask for. */
    SecurityKey,

    /** Kendai and the server have no way of connecting in common. */
    Incompatible,

    /** The SMB share the server's books are on isn't there any more. */
    ShareMissing,

    /** The server's key isn't the one trusted. */
    KeyChanged,

    /** The server's key was never checked. */
    KeyUnknown,

    /** The server won't let this login open the book. */
    Locked,

    /** The server couldn't read the file. */
    Unreadable,

    /** There's no room for the book on the phone. */
    NoRoom,
}

/** What [e], fetching a book, says went wrong. */
fun failureOf(e: FileSystemException): FetchFailure =
    when (e) {
        is FileSystemException.Unreachable -> FetchFailure.OutOfReach
        // Nothing at the server's own top: it's not one of kendai's servers any more.
        is FileSystemException.NotFound ->
            if (isServerTop(e.path)) FetchFailure.ServerGone else FetchFailure.Gone
        is FileSystemException.AuthFailed -> FetchFailure.LoginRefused
        is FileSystemException.GuestRefused -> FetchFailure.GuestRefused
        is FileSystemException.BadKey -> FetchFailure.BadKey
        is FileSystemException.SecurityKeyNeeded -> FetchFailure.SecurityKey
        is FileSystemException.Incompatible -> FetchFailure.Incompatible
        is FileSystemException.ShareMissing -> FetchFailure.ShareMissing
        is FileSystemException.HostKeyChanged -> FetchFailure.KeyChanged
        is FileSystemException.HostKeyUnknown -> FetchFailure.KeyUnknown
        is FileSystemException.AccessDenied -> FetchFailure.Locked
        is FileSystemException.Unreadable,
        is FileSystemException.Unwritable -> FetchFailure.Unreadable
    }

/**
 * What [e], reading the book from its server, says went wrong: the connection kept dropping, the
 * phone has no room for it, or the server couldn't read it.
 */
fun failureOf(e: IOException): FetchFailure =
    when (e) {
        is ConnectionLost -> FetchFailure.OutOfReach
        is NoRoom -> FetchFailure.NoRoom
        else -> FetchFailure.Unreadable
    }
