package com.nickbevers.iglomusic.ui.playback

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import com.nickbevers.iglomusic.playback.PlaybackRouter
import com.nickbevers.iglomusic.playback.PlaybackMode
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.playback.PlayContext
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

internal data class QueueAddResult(val next: Boolean, val added: Int, val skipped: Int, val skippedPhone: Boolean = false) {
    fun message(resources: Resources): String {
        if (skippedPhone) return resources.getString(R.string.phone_pi)
        val confirmation = resources.getString(if (next) R.string.local_plays_next else R.string.local_added_to_queue)
        val skipText = resources.getQuantityString(R.plurals.local_queue_skipped, skipped, skipped)
        return when {
            added == 0 -> skipText
            skipped == 0 -> confirmation
            else -> resources.getString(R.string.local_queue_add_with_skips, confirmation, skipText)
        }
    }
}

internal class PlaybackList(
    private val controller: PlaybackController,
    val tracks: List<PlaybackTrack?>,
    private val playableIds: Set<String>,
    private val currentId: String?,
    private val context: PlayContext? = null,
    private val onQueueAdd: (QueueAddResult) -> Unit = {},
) {
    fun withTracks(newTracks: List<PlaybackTrack>, context: PlayContext): PlaybackList =
        PlaybackList(controller, newTracks, playableIds, currentId, context, onQueueAdd)

    private fun canPlay(track: PlaybackTrack?) = track != null && track.id in playableIds

    val canStart: Boolean = tracks.any(::canPlay)

    fun row(index: Int): TrackPlayback {
        val track = tracks[index]
        val unavailable = when {
            canPlay(track) -> null
            track == null -> R.string.local_track_unavailable
            track.id.isPhoneId() && (controller as? PlaybackRouter)?.mode?.value == PlaybackMode.REMOTE -> R.string.phone_pi
            !supportsPlaybackFormat(track.extension) -> R.string.local_track_format
            else -> R.string.local_track_stream_unavailable
        }
        return TrackPlayback(
            nowPlaying = track != null && track.id == currentId,
            unavailable = unavailable,
            play = when (unavailable) {
                null -> ({ playFrom(index) })
                R.string.phone_pi -> ({ controller.play(listOf(checkNotNull(track)), 0, false) })
                else -> null
            },
        )
    }

    fun start(shuffle: Boolean) {
        val index = if (shuffle) tracks.indices.filter { canPlay(tracks[it]) }.randomOrNull()
            else tracks.indexOfFirst(::canPlay).takeIf { it >= 0 }
        if (index != null) playFrom(index, shuffle)
    }

    fun add(next: Boolean, index: Int? = null, missing: Int = 0) {
        val selection = if (index == null) tracks else listOf(tracks[index])
        val playable = selection.filter(::canPlay).filterNotNull()
        val skippedPhone = (controller as? PlaybackRouter)?.mode?.value == PlaybackMode.REMOTE &&
            selection.any { it?.id?.isPhoneId() == true && !canPlay(it) }
        val result = QueueAddResult(next, playable.size, selection.size - playable.size + missing, skippedPhone)
        if (playable.isNotEmpty()) {
            controller.addToQueue(playable, next) { onQueueAdd(result) }
        } else if (result.skipped > 0) {
            onQueueAdd(result)
        }
    }

    private fun playFrom(index: Int, shuffle: Boolean = false) {
        if (!canPlay(tracks[index])) return
        val queue = tracks.filterNotNull()
        val start = (0 until index).count { tracks[it] != null }
        controller.play(queue, start, shuffle, context = context)
    }
}

@Composable
internal fun rememberPlaybackList(
    controller: PlaybackController,
    tracks: List<PlaybackTrack?>,
    onQueueAdd: (QueueAddResult) -> Unit,
    context: PlayContext? = null,
): PlaybackList {
    val availability = remember(controller, tracks) { controller.playableTracks(tracks.filterNotNull()) }
    val playable by availability.collectAsStateWithLifecycle(emptySet())
    val current = remember(controller) {
        controller.state.map { it.currentTrack?.id }.distinctUntilChanged()
    }
    val currentId by current.collectAsStateWithLifecycle(null)
    return remember(controller, tracks, playable, currentId, onQueueAdd, context) {
        PlaybackList(controller, tracks, playable, currentId, context, onQueueAdd)
    }
}
