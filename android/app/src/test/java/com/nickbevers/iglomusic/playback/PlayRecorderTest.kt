package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.offline.db.PlayEvent
import com.nickbevers.iglomusic.playback.remote.PiPlayHistory
import com.nickbevers.iglomusic.playback.remote.PiQueueContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayRecorderTest {
    private var now = 0L
    private val events = mutableListOf<PlayEvent>()
    private val first = track("first")
    private val second = track("second")
    private val context = PlayContext(PlayContextKind.PLAYLIST, "mix")
    private val phone = PhonePlayHistory(recorder(PlayOutput.PHONE)) { now }

    @Test
    fun phoneCountsOnlyPlayingTimeAndASeekKeepsTheSameEvent() {
        phone.observe(1, first, context, true, PlayEnd.MOVED_ON)
        now += 10_000
        phone.observe(1, first, context, false, PlayEnd.MOVED_ON)
        now += 50_000
        phone.observe(1, first, context, true, PlayEnd.MOVED_ON)
        now += 1_000
        phone.observe(1, first, context, true, PlayEnd.MOVED_ON)
        now += 19_000
        phone.observe(2, second, context, true, PlayEnd.MOVED_ON)
        val played = events.single()
        assertEquals(30_000L, played.listenedMs)
        assertEquals("mix", played.contextId)
        assertTrue(played.played)
        assertFalse(played.skipped)
        assertFalse(played.completed)
    }

    @Test
    fun phoneStoresASkipAShortPlayAStopAndACompletion() {
        phone.observe(1, first, null, true, PlayEnd.MOVED_ON)
        now += 5_000
        val short = second.copy(durationMs = 20_000)
        phone.observe(2, short, null, true, PlayEnd.MOVED_ON)
        now += 10_000
        phone.finish(PlayEnd.STOPPED)
        phone.observe(2, short, null, true, PlayEnd.MOVED_ON)
        now += 2_000
        phone.finish(PlayEnd.STOPPED)
        phone.observe(2, short, null, true, PlayEnd.MOVED_ON)
        now += 1_000
        phone.finish(PlayEnd.COMPLETED)
        phone.finish(PlayEnd.STOPPED)
        assertEquals(listOf(5_000L, 10_000L, 2_000L, 1_000L), events.map { it.listenedMs })
        assertEquals(listOf(false, true, false, true), events.map { it.played })
        assertEquals(listOf(true, false, false, false), events.map { it.skipped })
        assertEquals(listOf(false, false, false, true), events.map { it.completed })
    }

    @Test
    fun piUsesOnlyObservedPlayingAndInfersTheEndAfterASeek() {
        val pi = PiPlayHistory(recorder(PlayOutput.PI)) { now }
        val state = PlaybackState(status = PlaybackStatus.PLAYING, queue = listOf(first, second), currentIndex = 0)
        pi.observe(state, context)
        now += 5_000
        pi.observe(state.copy(status = PlaybackStatus.PAUSED, positionMs = 5_000), context)
        now += 50_000
        pi.observe(state.copy(positionMs = 5_000), context)
        pi.seek(88_000)
        now += 2_000
        pi.observe(state.copy(currentIndex = 1), context)
        val completed = events.single()
        assertEquals(7_000L, completed.listenedMs)
        assertEquals(PlayOutput.PI, completed.output)
        assertTrue(completed.completed)
        assertFalse(completed.skipped)
    }

    @Test
    fun piDoesNotCountTimeWhileDisconnectedOrTurnAStopIntoASkip() {
        val pi = PiPlayHistory(recorder(PlayOutput.PI)) { now }
        val state = PlaybackState(status = PlaybackStatus.PLAYING, queue = listOf(first), currentIndex = 0)
        pi.observe(state, null)
        now += 5_000
        pi.observe(state.copy(positionMs = 5_000), null)
        pi.disconnect()
        now += 60_000
        pi.observe(state.copy(positionMs = 65_000), null)
        now += 1_000
        pi.finish(PlayEnd.STOPPED)
        assertEquals(listOf(5_000L, 1_000L), events.map { it.listenedMs })
        assertEquals(1, events.map { it.id }.distinct().size)
        assertFalse(events.any { it.skipped || it.completed })
    }

    @Test
    fun halfOfAFortySecondSongIsAPlayEvenWhenNextIsPressedEarly() {
        val short = first.copy(durationMs = 40_000)
        phone.observe(1, short, null, true, PlayEnd.MOVED_ON)
        now += 25_000
        phone.observe(2, second, null, true, PlayEnd.MOVED_ON)
        assertTrue(events.single().played)
        assertFalse(events.single().skipped)
    }

    @Test
    fun piRepeatOneFinishesEachLoopEvenWhenBothSamplesAreAtZero() {
        val pi = PiPlayHistory(recorder(PlayOutput.PI)) { now }
        val state = PlaybackState(
            status = PlaybackStatus.PLAYING, queue = listOf(first.copy(durationMs = 4_000)),
            currentIndex = 0, repeat = PlaybackRepeat.ONE,
        )
        pi.observe(state, context)
        repeat(2) {
            now += 4_000
            pi.observe(state, context)
        }
        assertEquals(listOf(4_000L, 4_000L), events.map { it.listenedMs })
        assertEquals(2, events.map { it.id }.distinct().size)
        assertTrue(events.all { it.completed && !it.skipped })
    }

    @Test
    fun piRepeatOneKeepsSeparatePlaysWhenSeveralLoopsFitBetweenPolls() {
        val pi = PiPlayHistory(recorder(PlayOutput.PI)) { now }
        val state = PlaybackState(
            status = PlaybackStatus.PLAYING, queue = listOf(first.copy(durationMs = 4_000)),
            currentIndex = 0, repeat = PlaybackRepeat.ONE,
        )
        pi.observe(state, context)
        now += 9_000
        pi.observe(state.copy(positionMs = 1_000), context)
        pi.finish(PlayEnd.STOPPED)
        assertEquals(listOf(4_000L, 4_000L, 1_000L), events.map { it.listenedMs })
        assertEquals(listOf(true, true, false), events.map { it.completed })
        assertEquals(3, events.map { it.id }.distinct().size)
    }

    @Test
    fun piPauseForHandoffStopsTheClockBeforeTheNextStateRead() {
        val pi = PiPlayHistory(recorder(PlayOutput.PI)) { now }
        val state = PlaybackState(status = PlaybackStatus.PLAYING, queue = listOf(first), currentIndex = 0)
        pi.observe(state, context)
        now += 6_000
        pi.pause()
        now += 50_000
        pi.observe(state.copy(status = PlaybackStatus.PAUSED, positionMs = 6_000), context)
        pi.finish(PlayEnd.STOPPED)
        assertEquals(6_000L, events.sumOf { it.listenedMs })
        assertFalse(events.any { it.skipped || it.completed })
    }

    @Test
    fun piCanRestoreItsCheckpointWithoutAnExplicitContext() {
        val saved = mutableMapOf<String, String?>()
        fun queueStore() = PiQueueContext(saved::get) { key, value -> saved[key] = value }
        val target = PlayerOrigin.parse("https://iglo-pi:8793")
        val track = first.copy(durationMs = 240_000)
        val state = PlaybackState(status = PlaybackStatus.PLAYING, queue = listOf(track), currentIndex = 0)
        val before = PiPlayHistory(recorder(PlayOutput.PI)) { now }
        before.observe(state, null)
        repeat(12) {
            now += 10_000
            before.observe(state.copy(positionMs = now), null)
        }
        queueStore().save(target, listOf(track.id), PiQueueContext.Saved(null, before.key, track.id, 0, now))

        assertNull(queueStore().load(target, listOf(second.id)))
        val restored = checkNotNull(queueStore().load(target, listOf(track.id)))
        val after = PiPlayHistory(recorder(PlayOutput.PI)) { now }
        after.replace(restored.playKey, restored.trackId, PlayEnd.STOPPED)
        after.observe(state.copy(positionMs = now), null)
        after.finish(PlayEnd.MOVED_ON)
        assertEquals(120_000L, events.sumOf { it.listenedMs })
        assertEquals(1, events.map { it.id }.distinct().size)
        assertFalse(events.any { it.skipped })
    }

    private fun recorder(output: PlayOutput) = PlayRecorder(output, { now }) { events.add(it) }

    private fun track(id: String) = PlaybackTrack(id, id, "Artist", "Album", "album", 90_000, "flac")
}
