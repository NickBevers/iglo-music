package com.nickbevers.iglomusic.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

internal enum class PlaybackMode { LOCAL, REMOTE }

@OptIn(ExperimentalCoroutinesApi::class)
internal class PlaybackRouter(
    scope: CoroutineScope,
    private val local: PlaybackController,
    private val remote: PlaybackController,
    initialMode: PlaybackMode,
    private val saveMode: suspend (PlaybackMode) -> Unit,
) : PlaybackController {
    private val selectedMode = MutableStateFlow(initialMode)
    val mode: StateFlow<PlaybackMode> = selectedMode

    private val selectedController = MutableStateFlow(controller(initialMode))
    val active: StateFlow<PlaybackController> = selectedController

    private fun controller(mode: PlaybackMode) = if (mode == PlaybackMode.LOCAL) local else remote

    suspend fun select(mode: PlaybackMode) {
        if (mode == selectedMode.value) return
        saveMode(mode)
        selectedController.value = controller(mode)
        selectedMode.value = mode
    }

    override val state = active.flatMapLatest { it.state }
        .stateIn(scope, SharingStarted.WhileSubscribed(), active.value.state.value)
    override val unavailableQueueIds = active.flatMapLatest { it.unavailableQueueIds }
        .stateIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), emptySet())
    override val queueErrors = active.flatMapLatest { it.queueErrors }

    override fun playableTracks(tracks: List<PlaybackTrack>) = active.flatMapLatest { it.playableTracks(tracks) }
    override fun play(
        tracks: List<PlaybackTrack>, startIndex: Int, shuffle: Boolean, startPositionMs: Long?, context: PlayContext?,
    ) = active.value.play(tracks, startIndex, shuffle, startPositionMs, context)
    override fun stop() = active.value.stop()
    override fun addToQueue(tracks: List<PlaybackTrack>, next: Boolean, onAdded: () -> Unit) =
        active.value.addToQueue(tracks, next, onAdded)
    override fun removeAt(index: Int) = active.value.removeAt(index)
    override fun move(from: Int, to: Int) = active.value.move(from, to)
    override fun clear() = active.value.clear()
    override fun jumpTo(index: Int) = active.value.jumpTo(index)
    override fun playPause() = active.value.playPause()
    override fun next() = active.value.next()
    override fun previous() = active.value.previous()
    override fun previousTrack() = active.value.previousTrack()
    override fun seekTo(positionMs: Long) = active.value.seekTo(positionMs)
    override fun setShuffle(enabled: Boolean) = active.value.setShuffle(enabled)
    override fun setRepeat(repeat: PlaybackRepeat) = active.value.setRepeat(repeat)
}
