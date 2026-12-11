package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.songExtension
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Track details shared by local and remote playback. Times are in milliseconds. */
data class PlaybackTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: String,
    val durationMs: Long,
    val extension: String,
) {
    companion object {
        /** Converts a library result without retaining its path. */
        fun from(track: Track): PlaybackTrack = with(track) {
            PlaybackTrack(id, title, artist, album, albumId, (duration * 1000).toLong(), songExtension(path))
        }

        /** Converts a track from the offline index. */
        fun from(track: TrackEntity): PlaybackTrack = with(track) {
            PlaybackTrack(id, title, artist, album, albumId, (durationSec * 1000).toLong(), extension)
        }
    }
}

enum class PlaybackStatus { PLAYING, PAUSED, BUFFERING, STOPPED }

enum class PlaybackRepeat { OFF, ONE, ALL }

/** A queue entry that playback could not open or decode. */
data class SkippedTrack(val id: String, val title: String)

data class PlaybackState(
    val status: PlaybackStatus = PlaybackStatus.STOPPED,
    val positionMs: Long = 0,
    val queue: List<PlaybackTrack> = emptyList(),
    val currentIndex: Int = -1,
    val shuffle: Boolean = false,
    val repeat: PlaybackRepeat = PlaybackRepeat.OFF,
    val skipped: List<SkippedTrack> = emptyList(),
    val error: String? = null,
) {
    /** The selected track, if any. A stopped queue can still have a selected track. */
    val currentTrack: PlaybackTrack? get() = queue.getOrNull(currentIndex)
}

/** Playback commands and state for the screens. Commands return before playback changes. */
interface PlaybackController {
    /**
     * The queue in playback order, with an index into that order. Position updates while playing.
     * Skips remain visible until the queue is replaced. Stop can retain the queue until the session closes.
     */
    val state: StateFlow<PlaybackState>

    /** Emits the IDs from [tracks] that can currently play. Use this to dim unavailable rows. */
    fun playableTracks(tracks: List<PlaybackTrack>): Flow<Set<String>>

    /** Replaces the queue and starts at [startIndex], with [shuffle] applied to the new queue. */
    fun play(tracks: List<PlaybackTrack>, startIndex: Int = 0, shuffle: Boolean = false)

    /** Pauses or resumes the selected track. */
    fun playPause()

    /** Plays the next track, wraps with repeat all, or stops at the end. */
    fun next()

    /** Plays the previous track, or restarts this track after three seconds or at the first track. */
    fun previous()

    /** Plays the preceding item regardless of elapsed time. Wraps with repeat all. */
    fun previousTrack()

    /** Seeks within the current track. Negative positions are clamped to zero. */
    fun seekTo(positionMs: Long)

    /** Shuffles after the current track. Turning shuffle off restores the original order. */
    fun setShuffle(enabled: Boolean)

    /** Sets the rule for automatic advancement at the end of a track. */
    fun setRepeat(repeat: PlaybackRepeat)
}
