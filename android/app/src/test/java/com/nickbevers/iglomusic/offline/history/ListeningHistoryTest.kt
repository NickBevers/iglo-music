package com.nickbevers.iglomusic.offline.history

import com.nickbevers.iglomusic.offline.db.PlayEvent
import com.nickbevers.iglomusic.playback.PhonePlayHistory
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlayEnd
import com.nickbevers.iglomusic.playback.PlayOutput
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.playback.QueuePosition
import com.nickbevers.iglomusic.playback.PlayRecorder
import com.nickbevers.iglomusic.playback.PlaybackTrack
import java.time.LocalDate
import org.json.JSONObject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListeningHistoryTest {
    @Test
    fun recentSongsAreDistinctAndDropOnlySongsWithMoreRecentSkips() = runTest {
        val history = Fixture(this)
        history.seed(
            event("good", 1), event("good", 2),
            event("bad", 0), event("bad", 1, skipped = true), event("bad", 2, skipped = true),
            event("even", 2), event("even", 3, skipped = true),
            event("old", 50), event("old", 31, skipped = true),
            event("stopped", 0).copy(listenedMs = 5_000),
            event("short", 4).copy(durationMs = 20_000, listenedMs = 10_000),
        )
        assertEquals(listOf("good", "even", "short", "old"), history.repository.recentSongs().map { it.trackId })
        assertEquals(listOf("short"), history.repository.recentSongs(setOf("short", "bad")).map { it.trackId })
        assertTrue(history.repository.recentSongs(emptySet()).isEmpty())
    }

    @Test
    fun jumpBackInUsesEachContextOnceAndFallsBackToTheAlbum() = runTest {
        val history = Fixture(this)
        history.seed(
            event("a", 0).copy(contextKind = PlayContextKind.ARTIST, contextId = "artist"),
            event("b", 1).copy(contextKind = PlayContextKind.ARTIST, contextId = "artist"),
            event("c", 2).copy(contextKind = PlayContextKind.PLAYLIST, contextId = "mix"),
            event("d", 3).copy(contextKind = PlayContextKind.SONGS, albumId = "album"),
            event("e", 4).copy(albumId = "album"),
            event("f", 5).copy(contextKind = PlayContextKind.ALBUM, contextId = "other"),
            event("skip", 0, skipped = true).copy(contextKind = PlayContextKind.PLAYLIST, contextId = "skipped"),
        )
        assertEquals(
            listOf(
                PlayContext(PlayContextKind.ARTIST, "artist"), PlayContext(PlayContextKind.PLAYLIST, "mix"),
                PlayContext(PlayContextKind.ALBUM, "album"), PlayContext(PlayContextKind.ALBUM, "other"),
            ),
            history.repository.jumpBackIn().map { it.context },
        )
        assertEquals(
            listOf("b", "e"),
            history.repository.jumpBackIn(setOf("b", "e")).map { it.lastPlay.trackId },
        )
    }

    @Test
    fun mostPlayedFadesPenalizesSkipsAndUsesRecentPlaysToBreakTies() = runTest {
        val history = Fixture(this)
        history.seed(
            event("fresh", 0), event("old", 28), event("old", 29),
            event("penalty", 0), event("penalty", 0, skipped = true),
            event("tie", 14),
            event("negative", 14), event("negative", 0, skipped = true),
            event("tooOld", 91), event("skipOnly", 2, skipped = true),
        )
        assertEquals(
            listOf("fresh", "penalty", "tie", "old"),
            history.repository.mostPlayed().map { it.trackId },
        )
        assertEquals(listOf("tie"), history.repository.mostPlayed(setOf("tie", "negative")).map { it.trackId })
    }

    @Test
    fun rediscoverUsesTheDateAndRespectsRecentPlaysSkipsAndDownloads() = runTest {
        val history = Fixture(this)
        history.seed(
            event("recent", 30),
            event("oftenSkipped", 45), event("oftenSkipped", 40, skipped = true),
            event("oftenSkipped", 41, skipped = true),
            event("even", 31), event("even", 40, skipped = true),
            event("oldSkip", 91, skipped = true), event("neutral", 0).copy(listenedMs = 10_000),
        )
        val candidates = (listOf("recent", "oftenSkipped", "even", "oldSkip", "neutral") +
            List(25) { "song$it" }).map(::track)
        val day = LocalDate.of(2026, 12, 13)
        val first = history.repository.rediscover(candidates, day)
        assertEquals(16, first.size)
        assertEquals(first, history.repository.rediscover(candidates.reversed(), day))
        assertNotEquals(first, history.repository.rediscover(candidates, day.plusDays(1)))
        assertFalse(first.any { it.id == "recent" || it.id == "oftenSkipped" })
        assertEquals(
            setOf("even", "oldSkip", "neutral"),
            history.repository.rediscover(candidates, day, candidates.take(5).map { it.id }.toSet()).map { it.id }.toSet(),
        )
    }

    @Test
    fun pruningAgesRowsOncePerDayAndKeepsTheNewestAtCapacity() = runTest {
        val history = Fixture(this)
        history.seed(event("expired", 366), event("boundary", 365))
        repeat(HISTORY_LIMIT) { index -> history.seed(event("song$index", 1)) }
        runCurrent()
        assertEquals(1, history.dao.prunes)
        assertEquals(HISTORY_LIMIT, history.dao.rows.size)
        assertFalse(history.dao.rows.values.any { it.trackId == "expired" || it.trackId == "boundary" })
        history.record(event("new", 0))
        assertEquals(1, history.dao.prunes)
        assertEquals(HISTORY_LIMIT, history.dao.rows.size)
        assertTrue(history.dao.rows.values.any { it.trackId == "new" })
        history.now += HISTORY_DAY_MS
        history.record(event("another", 0))
        assertEquals(2, history.dao.prunes)
        assertEquals(HISTORY_LIMIT, history.dao.rows.size)
        val cleared = async { history.repository.clear() }
        runCurrent()
        cleared.await()
        assertTrue(history.dao.rows.isEmpty())
        assertEquals(1, history.reclaims)
        history.record(event("inFlight", 1))
        assertTrue(history.dao.rows.isEmpty())
    }

    @Test
    fun agePruneKeepsTheBoundaryAndRunsAgainTheNextDay() = runTest {
        val history = Fixture(this)
        history.seed(event("expired", 366), event("boundary", 365))
        runCurrent()
        assertEquals(listOf("boundary"), history.dao.rows.values.map { it.trackId })
        history.now += HISTORY_DAY_MS
        history.record(event("another", 0))
        assertEquals(listOf("another"), history.dao.rows.values.map { it.trackId })
    }

    @Test
    fun handoffAndServiceRestartContinueOneEvent() = runTest {
        val history = Fixture(this)
        var elapsed = 0L
        val phone = PhonePlayHistory(
            history.recorder(), { elapsed },
        )
        val song = track("a")
        val context = PlayContext(PlayContextKind.ALBUM, "album")
        phone.observe(1, song, context, true, PlayEnd.MOVED_ON)
        elapsed += 10_000
        phone.observe(1, song, context, false, PlayEnd.MOVED_ON)
        val key = phone.key
        phone.finish(PlayEnd.STOPPED)

        val restored = PhonePlayHistory(
            history.recorder(), { elapsed },
        )
        restored.restore(1, key)
        restored.observe(1, song, context, false, PlayEnd.MOVED_ON)
        assertEquals(key, restored.key)
        restored.observe(1, song, context, true, PlayEnd.MOVED_ON)
        elapsed += 8_000
        assertEquals(key, restored.key)
        restored.finish(PlayEnd.STOPPED)

        val pi = history.recorder(PlayOutput.PI)
        pi.start(song, context, key)
        pi.listen(13_000)
        pi.finish(PlayEnd.MOVED_ON)
        runCurrent()

        val event = history.dao.rows.values.single()
        assertEquals(31_000L, event.listenedMs)
        assertEquals(PlayOutput.PHONE, event.output)
        assertEquals(context.kind, event.contextKind)
        assertTrue(event.played)
        assertFalse(event.completed)
        assertFalse(event.skipped)
    }

    @Test
    fun afterProcessDeathNextKeepsTwoMinutesUnderOneEvent() = runTest {
        val history = Fixture(this)
        var elapsed = 0L
        fun player() = PhonePlayHistory(
            history.recorder(), { elapsed },
        )
        val track = track("long").copy(durationMs = 240_000)
        val before = player()
        before.observe(1, track, null, true, PlayEnd.MOVED_ON)
        repeat(12) {
            elapsed += 10_000
            before.checkpoint()
            runCurrent()
        }
        val savedPosition = QueuePosition(0, elapsed, PlaybackRepeat.OFF, before.key).encode("queue")
        val persisted = checkNotNull(QueuePosition.decode(JSONObject(savedPosition)).playKey)
        assertEquals(120_000L, persisted.listenedMs)
        val after = player()
        after.restore(1, persisted)
        after.observe(1, track, null, false, PlayEnd.MOVED_ON)
        after.observe(2, track("next"), null, true, PlayEnd.MOVED_ON)
        runCurrent()

        val event = history.dao.rows.values.single()
        assertEquals(120_000L, event.listenedMs)
        assertTrue(event.played)
        assertFalse(event.skipped)
    }

    @Test
    fun resumingTheSavedPhoneQueueAfterClearRecordsACheckpointAndCompletion() = runTest {
        val history = Fixture(this)
        var elapsed = 0L
        fun player() = PhonePlayHistory(history.recorder()) { elapsed }
        val song = track("variatio-2").copy(durationMs = 113_000)
        val before = player()
        before.observe(1, song, null, true, PlayEnd.MOVED_ON)
        elapsed += 10_000
        before.checkpoint()
        runCurrent()
        val saved = QueuePosition(0, elapsed, PlaybackRepeat.OFF, before.key).encode("queue")

        history.now += 60_000
        history.repository.clear()
        history.now += 60_000
        val playStartedAt = history.now
        val after = player()
        val savedKey = checkNotNull(QueuePosition.decode(JSONObject(saved)).playKey)
        after.restore(1, history.repository.restore(savedKey))
        after.observe(1, song, null, false, PlayEnd.MOVED_ON)
        after.observe(1, song, null, true, PlayEnd.MOVED_ON)
        elapsed += 10_000
        after.checkpoint()
        runCurrent()

        val checkpoint = history.dao.rows.values.singleOrNull()
        assertEquals(10_000L, checkpoint?.listenedMs)
        assertEquals(playStartedAt, checkpoint?.playedAt)
        assertNotEquals(savedKey.id, checkpoint?.id)
        elapsed += 103_000
        after.finish(PlayEnd.COMPLETED)
        runCurrent()
        val completed = history.dao.rows.values.single()
        assertEquals(checkpoint?.id, completed.id)
        assertEquals(113_000L, completed.listenedMs)
        assertTrue(completed.completed)
    }

    @Test
    fun resumingAnAlreadyPausedPhoneQueueAfterClearStartsANewPlay() = runTest {
        val history = Fixture(this)
        var elapsed = 0L
        val phone = PhonePlayHistory(history.recorder()) { elapsed }
        val song = track("paused")
        phone.observe(1, song, null, true, PlayEnd.MOVED_ON)
        elapsed += 20_000
        phone.observe(1, song, null, false, PlayEnd.MOVED_ON)
        phone.checkpoint(force = true)
        runCurrent()
        val old = history.dao.rows.values.single()

        history.now += 60_000
        history.repository.clear()
        history.now += 60_000
        phone.observe(1, song, null, true, PlayEnd.MOVED_ON)
        elapsed += 10_000
        phone.checkpoint()
        runCurrent()

        val resumed = history.dao.rows.values.single()
        assertNotEquals(old.id, resumed.id)
        assertEquals(10_000L, resumed.listenedMs)
    }

    @Test
    fun ignoresUnknownSubsecondPlaysAndKeepsShortUpdatesForExistingPlays() = runTest {
        val history = Fixture(this)
        history.tracks += "known"
        val unknown = event("unknown", 0).copy(listenedMs = 999, completed = true)
        val known = event("known", 0, skipped = true).copy(listenedMs = 999)
        history.record(unknown)
        history.record(known)
        assertEquals(listOf(known), history.dao.rows.values.toList())

        history.record(unknown.copy(listenedMs = 1_000, completed = false))
        history.record(unknown.copy(listenedMs = 100))
        val recorded = history.dao.rows.getValue(unknown.id)
        assertEquals(1_100L, recorded.listenedMs)
        assertTrue(recorded.completed)
    }

    @Test
    fun mergedShortSongStopsBeingASkipWhenItBecomesAPlay() = runTest {
        val history = Fixture(this)
        val segment = event("short", 0).copy(durationMs = 40_000, listenedMs = 10_000)
        history.record(segment)
        history.record(segment.copy(listenedMs = 15_000, skipped = true))
        val merged = history.dao.rows.values.single()
        assertEquals(25_000L, merged.listenedMs)
        assertTrue(merged.played)
        assertFalse(merged.skipped)
    }

    private class Fixture(private val scope: TestScope) {
        val dao = MemoryPlayEventDao()
        val tracks = mutableSetOf<String>()
        var now = NOW
        private var pruned: Long? = null
        private var cleared: Long? = null
        var reclaims = 0
        val repository = ListeningHistory(
            dao, { it() }, scope.backgroundScope, { now }, { pruned }, { pruned = it },
            lastCleared = { cleared },
            markCleared = { cleared = it },
            reclaimSpace = { reclaims++ },
            hasTrack = { it in tracks },
            io = StandardTestDispatcher(scope.testScheduler),
            warn = { throw it },
        )

        fun recorder(output: PlayOutput = PlayOutput.PHONE) =
            PlayRecorder(output, { now }, repository::canResume, repository::record)

        fun seed(vararg events: PlayEvent) {
            for (event in events) dao.rows[event.id] = event
        }

        fun record(event: PlayEvent) {
            repository.record(event)
            scope.runCurrent()
        }
    }

    private companion object {
        const val NOW = 400 * HISTORY_DAY_MS

        fun track(id: String) = PlaybackTrack(id, "Song", "Artist", "Album", "album", 90_000, "flac")

        fun event(id: String, daysAgo: Int, skipped: Boolean = false) = PlayEvent(
            "$id:$daysAgo:$skipped", id, NOW - daysAgo * HISTORY_DAY_MS, if (skipped) 5_000 else 31_000,
            false, skipped, PlayOutput.PHONE, null, null, "Song", "Artist", "Album", "album", 90_000,
        )
    }
}
