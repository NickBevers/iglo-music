package com.nickbevers.iglomusic.ui.playback

import androidx.lifecycle.ViewModel
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.playback.PlaybackState
import com.nickbevers.iglomusic.playback.PlaybackStatus
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.playback.SkippedTrack
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal data class PlaybackUiState(
    val track: PlaybackTrack?,
    val next: PlaybackTrack?,
    val positionMs: Long,
    val durationMs: Long,
    val showPause: Boolean,
    val canSeek: Boolean,
    val canGoBackOnCover: Boolean,
    val shuffle: Boolean,
    val repeat: PlaybackRepeat,
    val hasQueue: Boolean,
) {
    val canToggle get() = track != null
    val canPrevious get() = track != null
    val canNext get() = next != null
    val progress get() = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f
    val remainingMs get() = durationMs - positionMs

    companion object {
        fun from(state: PlaybackState): PlaybackUiState {
            val track = state.currentTrack
            val wrap = state.repeat == PlaybackRepeat.ALL
            val next = if (track == null) null else state.queue.getOrNull(state.currentIndex + 1)
                ?: state.queue.firstOrNull().takeIf { wrap }
            val duration = (track?.durationMs ?: 0L).coerceAtLeast(0)
            return PlaybackUiState(
                track = track,
                next = next,
                positionMs = state.positionMs.coerceIn(0L, duration),
                durationMs = duration,
                showPause = state.status == PlaybackStatus.PLAYING || state.status == PlaybackStatus.BUFFERING,
                canSeek = duration > 0 && state.status != PlaybackStatus.STOPPED,
                canGoBackOnCover = track != null &&
                    (state.currentIndex > 0 || (wrap && state.queue.size > 1)),
                shuffle = state.shuffle,
                repeat = state.repeat,
                hasQueue = state.queue.isNotEmpty(),
            )
        }
    }
}

internal class PlaybackViewModel(val controller: PlaybackController) : ViewModel() {
    val ui = controller.state.map(PlaybackUiState::from).distinctUntilChanged()

    fun snapshot() = PlaybackUiState.from(controller.state.value)
    private var seenSkips = emptySet<SkippedTrack>()
    private var seenError: String? = null

    data class Notice(val error: String? = null, val skippedTitle: String? = null)

    fun takeNotice(state: PlaybackState): Notice? {
        val newError = state.error?.takeIf { it != seenError }
        val newSkip = state.skipped.lastOrNull { it !in seenSkips }
        seenError = state.error
        seenSkips = state.skipped.toSet()
        return when {
            newError != null -> Notice(error = newError)
            newSkip != null -> Notice(skippedTitle = newSkip.title)
            else -> null
        }
    }

    fun cycleRepeat(repeat: PlaybackRepeat) {
        controller.setRepeat(when (repeat) {
            PlaybackRepeat.OFF -> PlaybackRepeat.ALL
            PlaybackRepeat.ALL -> PlaybackRepeat.ONE
            PlaybackRepeat.ONE -> PlaybackRepeat.OFF
        })
    }
}
