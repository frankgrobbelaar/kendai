package io.github.frankgrobbelaar.kendai.speech

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * The speech reader as a media player whose previous and next go a sentence [back] or [on], and
 * whose Play [plays] as the reader's does, from a notification or a headset as from the reader,
 * showing the book's [cover], a picture's bytes, if it's given one.
 */
@OptIn(UnstableApi::class)
internal class SentencePlayer(
    player: Player,
    private val cover: ByteArray?,
    private val back: () -> Unit,
    private val on: () -> Unit,
    private val plays: () -> Unit,
) : ForwardingPlayer(player) {
    /** What's being read, as the speech reader says, and as it's shown, with the [cover]. */
    private var read: MediaMetadata? = null
    private var shown: MediaMetadata = MediaMetadata.EMPTY

    // The cover goes as a picture, as Android's media controls can't read the file kendai keeps it
    // in, and only on what's being read: given to each part of the book, Media3 would keep a copy
    // of it for each. It's added once for each change, as Media3 asks for this often, and adding it
    // copies it.
    override fun getMediaMetadata(): MediaMetadata {
        val metadata = super.getMediaMetadata()
        if (cover == null) return metadata
        if (metadata != read) {
            read = metadata
            shown =
                metadata
                    .buildUpon()
                    .setArtworkData(cover, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    .build()
        }
        return shown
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

    override fun play() = plays()

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) plays() else super.setPlayWhenReady(false)
    }
}
