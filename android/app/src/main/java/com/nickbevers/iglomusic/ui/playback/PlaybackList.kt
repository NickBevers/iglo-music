package com.nickbevers.iglomusic.ui.playback

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.playback.supportsPlaybackFormat
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal data class TrackPlayback(
    val nowPlaying: Boolean,
    @param:StringRes val unavailable: Int?,
    val play: (() -> Unit)?,
)

internal class PlaybackList(
    private val controller: PlaybackController,
    val tracks: List<PlaybackTrack?>,
    private val playableIds: Set<String>,
    private val currentId: String?,
) {
    private fun canPlay(track: PlaybackTrack?) = track != null && track.id in playableIds

    val canStart: Boolean = tracks.any(::canPlay)

    fun row(index: Int): TrackPlayback {
        val track = tracks[index]
        val unavailable = when {
            canPlay(track) -> null
            track == null -> R.string.local_track_unavailable
            !supportsPlaybackFormat(track.extension) -> R.string.local_track_format
            else -> R.string.local_track_stream_unavailable
        }
        return TrackPlayback(
            nowPlaying = track != null && track.id == currentId,
            unavailable = unavailable,
            play = if (unavailable == null) ({ playFrom(index) }) else null,
        )
    }

    fun start(shuffle: Boolean) {
        val index = if (shuffle) tracks.indices.filter { canPlay(tracks[it]) }.randomOrNull()
            else tracks.indexOfFirst(::canPlay).takeIf { it >= 0 }
        if (index != null) playFrom(index, shuffle)
    }

    private fun playFrom(index: Int, shuffle: Boolean = false) {
        if (!canPlay(tracks[index])) return
        val queue = tracks.filterNotNull()
        val start = (0 until index).count { tracks[it] != null }
        controller.play(queue, start, shuffle)
    }
}

@Composable
internal fun rememberPlaybackList(
    controller: PlaybackController,
    tracks: List<PlaybackTrack?>,
): PlaybackList {
    val availability = remember(controller, tracks) { controller.playableTracks(tracks.filterNotNull()) }
    val playable by availability.collectAsStateWithLifecycle(emptySet())
    val current = remember(controller) {
        controller.state.map { it.currentTrack?.id }.distinctUntilChanged()
    }
    val currentId by current.collectAsStateWithLifecycle(null)
    return remember(controller, tracks, playable, currentId) {
        PlaybackList(controller, tracks, playable, currentId)
    }
}
