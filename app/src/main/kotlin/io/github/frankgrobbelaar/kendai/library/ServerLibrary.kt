package io.github.frankgrobbelaar.kendai.library

/** What the library holds on a server, as the server's form says when it's changed or removed. */
interface ServerLibrary {
    /** How much of the library is on the server with [serverId]. */
    suspend fun heldOn(serverId: String): Held

    /**
     * Takes the folders on the server with [serverId], and their books, out of the library: the
     * fingerprints of those of its books on no server now, whose copies kept offline can go.
     */
    suspend fun removeServer(serverId: String): Set<String>

    /** Looks through the server with [serverId] soon, as how kendai reaches it has changed. */
    fun lookThrough(serverId: String)

    /**
     * The library's [folders] on a server, the [books] found in them, and how many of those are
     * [leaving] with them: the ones with no file anywhere else in the library.
     */
    data class Held(val folders: Int, val books: Int, val leaving: Int)
}
