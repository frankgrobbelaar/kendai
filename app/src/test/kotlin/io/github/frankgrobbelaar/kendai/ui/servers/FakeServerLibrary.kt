package io.github.frankgrobbelaar.kendai.ui.servers

import io.github.frankgrobbelaar.kendai.library.ServerLibrary

/**
 * The library's side of the servers, in memory: what it holds on each, and the servers taken out.
 */
class FakeServerLibrary(
    var held: ServerLibrary.Held = ServerLibrary.Held(folders = 0, books = 0, leaving = 0)
) : ServerLibrary {
    val removed = mutableListOf<String>()
    val looked = mutableListOf<String>()

    override suspend fun heldOn(serverId: String) = held

    override suspend fun removeServer(serverId: String) {
        removed += serverId
    }

    override fun lookThrough(serverId: String) {
        looked += serverId
    }
}
