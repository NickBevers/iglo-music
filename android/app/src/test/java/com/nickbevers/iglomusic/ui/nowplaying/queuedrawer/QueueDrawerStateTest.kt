package com.nickbevers.iglomusic.ui.nowplaying.queuedrawer

import com.nickbevers.iglomusic.playback.PlaybackState
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.playback.SkippedTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueDrawerStateTest {
    private val first = PlaybackTrack("a", "A", "Artist", "Album", "album", 5_000, "flac")
    private val current = first.copy(id = "b", title = "B")
    private val last = first.copy(id = "c", title = "C")

    @Test
    fun fadesThePreviewOutBeforeShowingTheQueue() {
        for (step in 0..100) {
            val position = step / 100f
            assertEquals(0f, queuePreviewAlpha(position) * queueContentAlpha(position), 0f)
        }
        assertEquals(1f, queuePreviewAlpha(1f), 0f)
        assertEquals(1f, queueContentAlpha(0f), 0f)
    }

    @Test
    fun widensTheQueueAfterTheHeightHasGrown() {
        assertEquals(1f, queueWidthInsetFraction(1f), 0f)
        assertEquals(1f, queueWidthInsetFraction(0.5f), 0f)
        assertEquals(0.5f, queueWidthInsetFraction(0.175f), 0f)
        assertEquals(0f, queueWidthInsetFraction(0f), 0f)
    }

    @Test
    fun keepsHistoryAndUsesTheCurrentIndexEvenForDuplicates() {
        val queue = listOf(first, current, current, last)
        val state = PlaybackState(queue = queue, currentIndex = 2)
        val drawer = QueueDrawerState.from(state)
        val unavailable = emptySet<String>()
        assertEquals(queue, drawer.tracks)
        assertEquals(2, drawer.currentIndex)
        assertFalse(drawer.row(1, unavailable).current)
        assertTrue(drawer.row(2, unavailable).current)
        assertEquals(2, drawer.row(0, unavailable).playNext)
        assertNull(drawer.row(0, unavailable).up)
        assertNull(drawer.row(2, unavailable).playNext)
        assertTrue(drawer.row(3, unavailable).playable)
        assertNull(drawer.row(3, unavailable).playNext)
        assertNull(drawer.row(3, unavailable).down)
        assertEquals(drawer, QueueDrawerState.from(state.copy(positionMs = 2_500)))
    }

    @Test
    fun unavailableRowsStayInTheQueueAndCanStillMove() {
        val state = PlaybackState(
            queue = listOf(first, current, last, current), currentIndex = 0,
            queueSlots = listOf(9, 15, 16, 11),
            skipped = listOf(SkippedTrack(current.id, current.title, slot = 15)),
        )
        val drawer = QueueDrawerState.from(state)
        val unavailable = setOf(last.id)
        assertFalse(drawer.row(1, unavailable).playable)
        assertEquals(2, drawer.row(1, unavailable).down)
        assertFalse(drawer.row(2, unavailable).playable)
        assertNull(drawer.row(2, unavailable).playNext)
        assertTrue(drawer.row(3, unavailable).playable)
        val moved = QueueDrawerState.from(state.copy(
            queue = listOf(first, current, current, last),
            queueSlots = listOf(9, 11, 15, 16),
        ))
        assertTrue(moved.row(1, unavailable).playable)
        assertFalse(moved.row(2, unavailable).playable)
        assertEquals(-1, QueueDrawerState.from(PlaybackState()).currentIndex)
    }
}
