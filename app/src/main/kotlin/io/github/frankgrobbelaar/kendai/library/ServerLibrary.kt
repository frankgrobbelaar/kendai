package io.github.frankgrobbelaar.kendai.library

/** What the library holds on a server, as the server's form says when it's changed or removed. */
interface ServerLibrary {
    /** How much of the library is on the server with [serverId]. */
    suspend fun heldOn(serverId: String): Held

    /**
     * Takes the folders on the server with [serverId], and their books, out of the library, freeing
     * the room its books kept offline take, unless they're on another server too.
     */
    suspend fun removeServer(serverId: String)

    /**
     * Takes the folders on the server with [serverId] out of the library, as they're on the share
     * it's leaving. Its books kept offline that are on no other server leave the device unless a
     * look at the new share finds them again.
     */
    suspend fun changeShare(serverId: String)

    /** Looks through the server with [serverId] soon, as how kendai reaches it has changed. */
    fun lookThrough(serverId: String)

    /**
     * The library's [folders] on a server, the [books] found in them, and how many of those are
     * [leaving] with them: the ones with no file anywhere else in the library. How many of its
     * books kept offline are on no other server, and leave the device with it, is [kept].
     */
    data class Held(val folders: Int, val books: Int, val leaving: Int, val kept: Int = 0)
}
