package io.github.frankgrobbelaar.kendai.speech

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * The speech reader as a media player whose previous and next go a sentence [back] or [on], from a
 * notification or a headset as from the reader.
 */
@OptIn(UnstableApi::class)
internal class SentencePlayer(
    player: Player,
    private val back: () -> Unit,
    private val on: () -> Unit,
) : ForwardingPlayer(player) {
    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands()
            .buildUpon()
            .addAll(Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT)
            .build()

    override fun isCommandAvailable(command: Int): Boolean =
        command == Player.COMMAND_SEEK_TO_PREVIOUS ||
            command == Player.COMMAND_SEEK_TO_NEXT ||
            super.isCommandAvailable(command)

    override fun seekToPrevious() = back()

    override fun seekToNext() = on()
}
