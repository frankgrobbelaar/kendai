package io.github.frankgrobbelaar.kendai.ui.servers

import io.github.frankgrobbelaar.kendai.library.ServerLibrary
import kotlinx.coroutines.CompletableDeferred

/**
 * The library's side of the servers, in memory: what it holds on each, the servers taken out, and
 * those whose share changed.
 */
class FakeServerLibrary(
    var held: ServerLibrary.Held = ServerLibrary.Held(folders = 0, books = 0, leaving = 0)
) : ServerLibrary {
    val removed = mutableListOf<String>()
    val sharesChanged = mutableListOf<String>()
    val looked = mutableListOf<String>()

    /** Holds a server's removal, or its share's change, part-way until it's completed, if set. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun heldOn(serverId: String) = held

    override suspend fun removeServer(serverId: String) {
        gate?.await()
        removed += serverId
    }

    override suspend fun changeShare(serverId: String) {
        gate?.await()
        sharesChanged += serverId
    }

    override fun lookThrough(serverId: String) {
        looked += serverId
    }
}
