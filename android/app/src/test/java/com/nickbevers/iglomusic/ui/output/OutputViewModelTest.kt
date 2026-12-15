package com.nickbevers.iglomusic.ui.output

import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.connection.PlayerConnectionTest.MemoryPreferences
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.playback.Handoff
import com.nickbevers.iglomusic.playback.PlaybackMode
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.playback.PlaybackRouter
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.playback.remote.RemotePlaybackController
import com.nickbevers.iglomusic.secure.FakeTokenStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputViewModelTest {
    @Test
    fun pairAgainOpensPairingAndKeepsTheSavedPiWhenClosed() = runTest {
        val tokenStore = FakeTokenStore()
        val preferences = MemoryPreferences(commitSucceeds = true)
        val legacy = MemoryPreferences("player_origin" to "pi.local")
        val player = PlayerConnection(preferences.prefs, legacy.prefs, tokenStore)
        val remote = RemotePlaybackController(
            backgroundScope, player.targets, { error("Unexpected Pi connection.") }, now = { 0L },
        )
        val router = PlaybackRouter(backgroundScope, remote, remote, PlaybackMode.LOCAL) {
            error("Unexpected output change.")
        }
        val handoff = Handoff(UnusedPhone, { error("Unexpected queue move.") }, { null }, selectMode = router::select)
        val model = OutputViewModel(router, player, handoff, remote)

        assertFalse(model.hasPairing.first())
        val origin = PlayerOrigin.parseForPairing("pi.local")
        val token = "private_player_test_token"
        player.save(origin, token, LIBRARY_PIN)
        assertTrue(model.hasPairing.first())

        model.open()
        model.pairAgain()
        assertEquals(OutputViewModel.Sheet(pairing = true), model.sheet.value)
        model.close()
        assertEquals(OutputViewModel.Sheet(), model.sheet.value)
        assertEquals(PlaybackMode.LOCAL, model.mode.value)
        val reopened = PlayerConnection(preferences.prefs, legacy.prefs, tokenStore)
        assertEquals(PlayerConnection.Settings(origin, LIBRARY_PIN), reopened.settings())
        assertEquals(token, tokenStore.read())
    }

    private object UnusedPhone : Handoff.Phone {
        override suspend fun pauseForHandoff() = error("Unexpected pause.")
        override fun playableTracks(tracks: List<PlaybackTrack>) = error("Unexpected track lookup.")
        override suspend fun playForHandoff(queue: Handoff.Queue, repeat: PlaybackRepeat, paused: Boolean) =
            error("Unexpected playback.")
        override suspend fun resumeForHandoff() = error("Unexpected resume.")
        override suspend fun stopForHandoff() = error("Unexpected stop.")
    }
}
