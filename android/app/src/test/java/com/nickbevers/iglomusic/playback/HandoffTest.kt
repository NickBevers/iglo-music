package com.nickbevers.iglomusic.playback

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffTest {
    @Test
    fun movesCurrentOrderAndStartsAtTheNextKeptSongWhenCurrentIsMissing() = runTest {
        val rig = Rig(confirmed = setOf("a", "c"))
        val result = rig.handoff.move(PlaybackMode.REMOTE)

        assertNull(result.problem)
        assertEquals(listOf("b"), result.skipped)
        assertEquals(Handoff.Queue(listOf(handoffTrack("a"), handoffTrack("c")), 1, 0), rig.piQueue)
        assertEquals(
            listOf("read Pi", "pause phone", "play Pi", "mode REMOTE", "repeat ALL", "stop phone"),
            rig.calls,
        )
    }

    @Test
    fun adjustsIndexAndKeepsPositionWhenSongsBeforeCurrentAreMissing() = runTest {
        val rig = Rig(confirmed = setOf("b", "c"))
        val result = rig.handoff.move(PlaybackMode.REMOTE)
        assertEquals(listOf("a"), result.skipped)
        assertEquals(Handoff.Queue(listOf(handoffTrack("b"), handoffTrack("c")), 0, 9_000), rig.piQueue)
        assertTrue("seek Pi 9000" in rig.calls)
    }

    @Test
    fun keepsContextInBothDirectionsAndOnlyTransfersTheCurrentPlayIfItIsKept() = runTest {
        val context = PlayContext(PlayContextKind.PLAYLIST, "mix")
        val key = PlayKey("event", 500L, PlayOutput.PHONE)
        val away = Rig(context = context, playKey = key)
        val back = Rig(context = context, playKey = key)
        val missing = Rig(confirmed = setOf("a", "c"), context = context, playKey = key)

        assertNull(away.handoff.move(PlaybackMode.REMOTE).problem)
        assertNull(back.handoff.move(PlaybackMode.LOCAL).problem)
        assertNull(missing.handoff.move(PlaybackMode.REMOTE).problem)
        assertEquals(context, away.piQueue?.context)
        assertEquals(context, back.phoneQueue?.context)
        assertEquals(context, missing.piQueue?.context)
        assertEquals(key, away.piQueue?.playKey)
        assertEquals(key, back.phoneQueue?.playKey)
        assertNull(missing.piQueue?.playKey)
    }

    @Test
    fun nothingPlayableLeavesTheModeAloneInEitherDirection() = runTest {
        val away = Rig(confirmed = emptySet())
        val phoneResult = away.handoff.move(PlaybackMode.REMOTE)
        assertEquals(Handoff.Problem.NOTHING_PLAYABLE, phoneResult.problem)
        assertEquals(listOf("a", "b", "c"), phoneResult.skipped)
        assertEquals(listOf("read Pi", "pause phone", "resume phone"), away.calls)

        val home = Rig(phoneIds = emptySet())
        val piResult = home.handoff.move(PlaybackMode.LOCAL)
        assertEquals(Handoff.Problem.NOTHING_PLAYABLE, piResult.problem)
        assertEquals(listOf("a", "b", "c"), piResult.skipped)
        assertEquals(listOf("read Pi", "pause Pi", "read Pi", "resume Pi"), home.calls)
    }

    @Test
    fun aPiTimeoutLeavesThePhonePlayingAndAnUnreachablePlayResumesIt() = runTest {
        val preflight = Rig(readDelay = 5_001)
        assertEquals(Handoff.Problem.PI_UNREACHABLE, preflight.handoff.move(PlaybackMode.REMOTE).problem)
        assertEquals(listOf("read Pi"), preflight.calls)

        val duringPlay = Rig(playError = Handoff.Failed(Handoff.Problem.PI_UNREACHABLE))
        assertEquals(Handoff.Problem.PI_UNREACHABLE, duringPlay.handoff.move(PlaybackMode.REMOTE).problem)
        assertEquals(listOf("read Pi", "pause phone", "play Pi", "stop Pi", "resume phone"), duringPlay.calls)
    }

    @Test
    fun aFailedSeekReportsTheRestartAndStillMovesAnUnconfirmedQueue() = runTest {
        val rig = Rig(seekError = true, confirmed = null, status = PlaybackStatus.PAUSED)
        val result = rig.handoff.move(PlaybackMode.REMOTE)
        assertNull(result.problem)
        assertTrue(result.startedFromBeginning)
        assertTrue(result.skipped.isEmpty())
        assertEquals(rig.source.queue, rig.piQueue?.tracks)
        assertEquals(
            listOf("read Pi", "pause phone", "play Pi", "mode REMOTE", "seek Pi 9000", "repeat ALL", "pause Pi", "stop phone"),
            rig.calls,
        )
    }

    @Test
    fun pausesPiBeforeReadingThePositionThatWillMoveToThePhone() = runTest {
        val rig = Rig(phoneIds = setOf("b", "c"), pausedPosition = 12_500)
        val result = rig.handoff.move(PlaybackMode.LOCAL)
        assertNull(result.problem)
        assertEquals(listOf("a"), result.skipped)
        assertEquals(Handoff.Queue(listOf(handoffTrack("b"), handoffTrack("c")), 0, 12_500), rig.phoneQueue)
        assertEquals(listOf("read Pi", "pause Pi", "read Pi", "play phone ALL false", "mode LOCAL", "stop Pi"), rig.calls)
    }

    @Test
    fun aStalledAvailabilityReadResumesThePiWithoutStartingThePhone() = runTest {
        val rig = Rig(availabilityDelay = 5_001)
        assertEquals(Handoff.Problem.AVAILABILITY_TIMEOUT, rig.handoff.move(PlaybackMode.LOCAL).problem)
        assertEquals(listOf("read Pi", "pause Pi", "read Pi", "resume Pi"), rig.calls)
    }

    @Test
    fun callerCancellationDoesNotInterruptAStartedHandoff() = runTest {
        val playing = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val rig = Rig(onPiPlay = { playing.complete(Unit); finish.await() })
        val caller = launch { rig.handoff.move(PlaybackMode.REMOTE) }
        playing.await()
        caller.cancel()
        finish.complete(Unit)
        caller.join()
        assertTrue(caller.isCancelled)
        assertEquals(PlaybackMode.REMOTE, rig.mode)
        assertEquals("stop phone", rig.calls.last())
    }

    @Test
    fun callerCancellationStillRunsRollbackWhenTheTargetFails() = runTest {
        val playing = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val rig = Rig(onPiPlay = {
            playing.complete(Unit)
            finish.await()
            throw IOException("The play reply was lost.")
        })
        val caller = launch { rig.handoff.move(PlaybackMode.REMOTE) }
        playing.await()
        caller.cancel()
        finish.complete(Unit)
        caller.cancelAndJoin()
        assertEquals(listOf("play Pi", "stop Pi", "resume phone"), rig.calls.takeLast(3))
        assertNull(rig.mode)
    }

    @Test
    fun anUnconfirmedPiStopLeavesThePhonePausedWhenThePlayReplyWasLost() = runTest {
        val rig = Rig(
            onPiPlay = { throw IOException("The play reply was lost.") },
            onPiStop = { throw IOException() },
            onPiPause = { throw IOException() },
        )
        val result = rig.handoff.move(PlaybackMode.REMOTE)
        assertTrue(result.sourceLeftPaused)
        assertEquals(rig.source.queue, rig.piQueue?.tracks)
        assertEquals(listOf("read Pi", "pause phone", "play Pi", "stop Pi", "pause Pi"), rig.calls)
        assertNull(rig.mode)
    }

    @Test
    fun anUnconfirmedPhoneStopLeavesThePiPausedWhenThePlayReplyWasLost() = runTest {
        val rig = Rig(
            onPhonePlay = { throw IOException("The play reply was lost.") },
            onPhoneStop = { throw IOException() },
            onPhonePause = { throw IOException() },
        )
        val result = rig.handoff.move(PlaybackMode.LOCAL)
        assertTrue(result.sourceLeftPaused)
        assertEquals(rig.source.queue, rig.phoneQueue?.tracks)
        assertEquals(listOf("read Pi", "pause Pi", "read Pi", "play phone ALL false", "stop phone", "pause phone"), rig.calls)
        assertNull(rig.mode)
    }

    @Test
    fun savesTheNewModeBeforeSourceCleanupAndRestoresItIfCleanupFails() = runTest {
        val away = Rig(onPhoneStop = { throw IOException() })
        assertEquals(Handoff.Problem.TRANSFER, away.handoff.move(PlaybackMode.REMOTE).problem)
        assertEquals(
            listOf("mode REMOTE", "seek Pi 9000", "repeat ALL", "stop phone", "stop Pi", "mode LOCAL", "resume phone"),
            away.calls.takeLast(7),
        )
        assertEquals(PlaybackMode.LOCAL, away.mode)

        val home = Rig(onPiStop = { throw IOException() })
        assertEquals(Handoff.Problem.TRANSFER, home.handoff.move(PlaybackMode.LOCAL).problem)
        assertEquals(
            listOf("play phone ALL false", "mode LOCAL", "stop Pi", "stop phone", "mode REMOTE", "resume Pi"),
            home.calls.takeLast(6),
        )
        assertEquals(PlaybackMode.REMOTE, home.mode)
    }

    @Test
    fun keepsBothQueuesByChangingOnlyTheMode() = runTest {
        val rig = Rig()
        rig.handoff.keepBoth(PlaybackMode.REMOTE)
        rig.handoff.keepBoth(PlaybackMode.LOCAL)
        assertEquals(listOf("mode REMOTE", "mode LOCAL"), rig.calls)
        assertFalse(rig.calls.any { it.contains("play") })
    }

    @Test
    fun handoffUsesSavedIdAndKeepsPosition() = runTest {
        val rig = Rig(ids = listOf("local:x", "local:y", "c"), uploaded = mapOf("local:y" to "b"))
        val result = rig.handoff.move(PlaybackMode.REMOTE)
        assertTrue(result.skippedPhone)
        assertEquals(listOf("b", "c"), rig.piQueue?.tracks?.map { it.id })
        assertEquals(0, rig.piQueue?.index)
        assertEquals(9_000L, rig.piQueue?.positionMs)
    }

    @Test
    fun unconfirmedTransferStillExcludesPhoneSongs() = runTest {
        val rig = Rig(confirmed = null, ids = listOf("a", "local:b", "c"))
        val result = rig.handoff.move(PlaybackMode.REMOTE)
        assertTrue(result.skippedPhone)
        assertEquals(Handoff.Queue(listOf(handoffTrack("a"), handoffTrack("c")), 1, 0), rig.piQueue)
    }

    private class Rig(
        ids: List<String> = listOf("a", "b", "c"),
        confirmed: Set<String>? = setOf("a", "b", "c"),
        context: PlayContext? = null,
        playKey: PlayKey? = null,
        uploaded: Map<String, String> = emptyMap(),
        phoneIds: Set<String> = setOf("a", "b", "c"),
        status: PlaybackStatus = PlaybackStatus.PLAYING,
        readDelay: Long = 0,
        playError: IOException? = null,
        seekError: Boolean = false,
        pausedPosition: Long = 9_000,
        availabilityDelay: Long = 0,
        onPiPlay: suspend () -> Unit = {},
        onPiStop: suspend () -> Unit = {},
        onPiPause: suspend () -> Unit = {},
        onPhonePlay: suspend () -> Unit = {},
        onPhoneStop: suspend () -> Unit = {},
        onPhonePause: suspend () -> Unit = {},
    ) {
        val calls = mutableListOf<String>()
        val source = PlaybackState(
            status, 9_000, ids.map(::handoffTrack),
            currentIndex = 1, shuffle = true, repeat = PlaybackRepeat.ALL, context = context, playKey = playKey,
        )
        var mode: PlaybackMode? = null
        private var piPaused = false
        var piQueue: Handoff.Queue? = null
        var phoneQueue: Handoff.Queue? = null
        private val phone = object : Handoff.Phone {
            override suspend fun pauseForHandoff(): PlaybackState {
                calls += "pause phone"
                onPhonePause()
                return source
            }
            override fun playableTracks(tracks: List<PlaybackTrack>) = flow {
                delay(availabilityDelay)
                emit(phoneIds)
            }
            override suspend fun playForHandoff(queue: Handoff.Queue, repeat: PlaybackRepeat, paused: Boolean) {
                calls += "play phone $repeat $paused"
                phoneQueue = queue
                onPhonePlay()
            }
            override suspend fun resumeForHandoff() { calls += "resume phone" }
            override suspend fun stopForHandoff() {
                calls += "stop phone"
                onPhoneStop()
            }
        }
        private val pi = object : Handoff.Pi {
            override suspend fun freshState(): PlaybackState {
                calls += "read Pi"
                delay(readDelay)
                return if (piPaused) source.copy(status = PlaybackStatus.PAUSED, positionMs = pausedPosition) else source
            }
            override suspend fun pause() {
                calls += "pause Pi"
                onPiPause()
                piPaused = true
            }
            override suspend fun play(queue: Handoff.Queue) {
                calls += "play Pi"
                playError?.let { throw it }
                piQueue = queue
                onPiPlay()
            }
            override suspend fun seek(positionMs: Long) {
                calls += "seek Pi $positionMs"
                if (seekError) throw IOException()
            }
            override suspend fun repeat(repeat: PlaybackRepeat) { calls += "repeat $repeat" }
            override suspend fun resume() { calls += "resume Pi" }
            override suspend fun stop() {
                calls += "stop Pi"
                onPiStop()
            }
        }
        val handoff = Handoff(phone, { it(pi) }, { confirmed }, { uploaded }) {
            mode = it
            calls += "mode $it"
        }
    }
}

internal fun handoffTrack(id: String) = PlaybackTrack(id, id, "", "", "", 60_000, "flac")
