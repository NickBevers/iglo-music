package com.nickbevers.iglomusic.playback.remote

import com.nickbevers.iglomusic.playback.PlaybackMode
import com.nickbevers.iglomusic.playback.remote.RemotePlaybackController.Connection
import com.nickbevers.iglomusic.ui.output.volumekeys.shouldHandlePiVolumeKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PiVolumeTest {
    @Test
    fun volumeKeysMoveThePiTargetByFiveAndRespectBothLimits() {
        val first = steppedPiVolume(63, 1)
        assertEquals(68, first)
        assertEquals(73, steppedPiVolume(first, 1))
        assertEquals(68, steppedPiVolume(73, -1))
        assertEquals(100, steppedPiVolume(98, 1))
        assertEquals(0, steppedPiVolume(2, -1))
    }

    @Test
    fun takesKeysOnlyForLiveRemotePlaybackWithoutTouchExploration() {
        for (connection in Connection.entries) {
            assertEquals(
                connection == Connection.Live,
                shouldHandlePiVolumeKeys(PlaybackMode.REMOTE, connection, touchExploration = false),
            )
            assertFalse(shouldHandlePiVolumeKeys(PlaybackMode.REMOTE, connection, touchExploration = true))
            assertFalse(shouldHandlePiVolumeKeys(PlaybackMode.LOCAL, connection, touchExploration = false))
        }
    }
}
