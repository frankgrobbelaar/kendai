package io.github.frankgrobbelaar.kendai.speech

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The speech reader as the media session, its notification and headsets play it. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class SentencePlayerTest {
    @Test
    fun `Play from outside kendai plays as the reader's Play does`() {
        var played = 0
        val player =
            SentencePlayer(Reading(), cover = null, back = {}, on = {}, plays = { played++ })
        player.play()
        player.playWhenReady = true

        assertEquals(2, played)
    }

    /** A book being read, which stands still. */
    private class Reading : SimpleBasePlayer(Looper.getMainLooper()) {
        override fun getState(): State =
            State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                .build()
    }
}
