package com.nickbevers.iglomusic.ui.nowplaying.queuedrawer

import com.nickbevers.iglomusic.playback.PlaybackState
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.playback.supportsPlaybackFormat

internal data class QueueDrawerState(
    val tracks: List<PlaybackTrack>,
    val slots: List<Int>,
    val currentIndex: Int,
    val failedSlots: Set<Int>,
) {
    fun row(index: Int, unavailableIds: Set<String>): QueueRowState {
        val track = tracks[index]
        val current = index == currentIndex
        val playable = supportsPlaybackFormat(track.extension) && track.id !in unavailableIds && slots[index] !in failedSlots
        val next = if (index < currentIndex) currentIndex else currentIndex + 1
        return QueueRowState(
            track, current, playable,
            up = (index - 1).takeIf { it >= 0 },
            down = (index + 1).takeIf { it < tracks.size },
            playNext = next.takeIf { playable && !current && it != index && it in tracks.indices },
        )
    }

    companion object {
        fun from(state: PlaybackState) = QueueDrawerState(
            state.queue, state.queueSlots, state.currentIndex.takeIf { it in state.queue.indices } ?: -1,
            state.skipped.mapNotNullTo(mutableSetOf()) { it.slot },
        )
    }
}

internal data class QueueRowState(
    val track: PlaybackTrack,
    val current: Boolean,
    val playable: Boolean,
    val up: Int?,
    val down: Int?,
    val playNext: Int?,
)

internal fun queuePreviewAlpha(position: Float) = (2f * position - 1f).coerceIn(0f, 1f)

internal fun queueContentAlpha(position: Float) = (1f - 2f * position).coerceIn(0f, 1f)

internal fun queueWidthInsetFraction(position: Float) = (position / 0.35f).coerceIn(0f, 1f)
