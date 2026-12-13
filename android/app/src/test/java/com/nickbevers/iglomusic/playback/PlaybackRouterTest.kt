package com.nickbevers.iglomusic.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackRouterTest {
    @Test
    fun switchesCommandsStateAndAvailabilityAndReleasesTheInactiveSide() = runTest {
        val local = TestController("phone")
        val remote = TestController("pi")
        val saved = mutableListOf<PlaybackMode>()
        val router = PlaybackRouter(backgroundScope, local, remote, PlaybackMode.LOCAL) { saved += it }
        val state = backgroundScope.launch { router.state.collect {} }
        val available = mutableListOf<Set<String>>()
        val availability = backgroundScope.launch {
            router.playableTracks(emptyList()).collect { available += it }
        }
        runCurrent()
        assertSame(local, router.active.value)
        assertEquals("phone", router.state.value.currentTrack?.id)
        assertEquals(1, local.state.subscriptionCount.value)
        assertEquals(0, remote.state.subscriptionCount.value)
        router.next()

        router.select(PlaybackMode.REMOTE)
        router.next()
        runCurrent()
        assertEquals(1, local.nextCalls)
        assertEquals(1, remote.nextCalls)
        assertSame(remote, router.active.value)
        assertEquals("pi", router.state.value.currentTrack?.id)
        assertEquals(listOf(setOf("phone"), setOf("pi")), available)
        assertEquals(listOf(PlaybackMode.REMOTE), saved)
        assertEquals(0, local.state.subscriptionCount.value)
        assertEquals(1, remote.state.subscriptionCount.value)

        state.cancel()
        availability.cancel()
        runCurrent()
        assertEquals(0, remote.state.subscriptionCount.value)
    }

    private class TestController(private val id: String) : PlaybackController {
        override val state = MutableStateFlow(PlaybackState(queue = listOf(handoffTrack(id)), currentIndex = 0))
        override val unavailableQueueIds = flowOf(emptySet<String>())
        var nextCalls = 0

        override fun playableTracks(tracks: List<PlaybackTrack>): Flow<Set<String>> = flowOf(setOf(id))
        override fun next() { nextCalls++ }
        override fun play(
            tracks: List<PlaybackTrack>, startIndex: Int, shuffle: Boolean, startPositionMs: Long?, context: PlayContext?,
        ) = Unit
        override fun stop() = Unit
        override fun addToQueue(tracks: List<PlaybackTrack>, next: Boolean, onAdded: () -> Unit) = Unit
        override fun removeAt(index: Int) = Unit
        override fun move(from: Int, to: Int) = Unit
        override fun clear() = Unit
        override fun jumpTo(index: Int) = Unit
        override fun playPause() = Unit
        override fun previous() = Unit
        override fun previousTrack() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun setShuffle(enabled: Boolean) = Unit
        override fun setRepeat(repeat: PlaybackRepeat) = Unit
    }
}
