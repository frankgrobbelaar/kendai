package io.github.frankgrobbelaar.kendai.speech

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * The speech reader as a media player whose previous and next go a sentence [back] or [on], from a
 * notification or a headset as from the reader, showing the book's [cover], a picture's bytes, if
 * it's given one.
 */
@OptIn(UnstableApi::class)
internal class SentencePlayer(
    player: Player,
    private val cover: ByteArray?,
    private val back: () -> Unit,
    private val on: () -> Unit,
) : ForwardingPlayer(player) {
    // The cover goes as a picture, as Android's media controls can't read the file kendai keeps it
    // in, and only on what's being read: given to each part of the book, Media3 would keep a copy
    // of it for each.
    override fun getMediaMetadata(): MediaMetadata {
        val metadata = super.getMediaMetadata()
        return cover?.let {
            metadata.buildUpon().setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        } ?: metadata
    }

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
