package com.nickbevers.iglomusic.playback.remote

import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.library.model.decimal
import com.nickbevers.iglomusic.library.model.flag
import com.nickbevers.iglomusic.library.model.integer
import com.nickbevers.iglomusic.library.model.objects
import com.nickbevers.iglomusic.library.model.optionalArray
import com.nickbevers.iglomusic.library.model.optionalText
import com.nickbevers.iglomusic.library.model.text
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.playback.PlaybackState
import com.nickbevers.iglomusic.playback.PlaybackStatus
import com.nickbevers.iglomusic.playback.PlaybackTrack
import org.json.JSONObject

internal class PlayerSnapshot(val playback: PlaybackState, val volume: Int) {
    companion object {
        fun fromJson(json: JSONObject): PlayerSnapshot {
            val tracks = json.optionalArray("queue").objects { PlaybackTrack.from(Track.fromJson(it)) }
            val status = when (json.text("state")) {
                "playing" -> PlaybackStatus.PLAYING
                "paused" -> PlaybackStatus.PAUSED
                "loading" -> PlaybackStatus.BUFFERING
                else -> PlaybackStatus.STOPPED
            }
            val repeat = when (json.text("repeat")) {
                "one" -> PlaybackRepeat.ONE
                "all" -> PlaybackRepeat.ALL
                else -> PlaybackRepeat.OFF
            }
            val index = json.integer("index")
            val position = (json.decimal("position") * 1000).toLong().coerceAtLeast(0)
            return PlayerSnapshot(
                PlaybackState(
                    status = status,
                    positionMs = tracks.getOrNull(index)?.let { position.cappedAtDuration(it.durationMs) } ?: 0,
                    queue = tracks,
                    currentIndex = index,
                    shuffle = json.flag("shuffle"),
                    repeat = repeat,
                    error = json.optionalText("error"),
                ),
                json.integer("volume"),
            )
        }
    }
}

/** The Pi exposes track IDs but keeps its queue entry keys private. */
internal class PlayerQueueSlots {
    private data class Entry(val id: String, val occurrence: Int)

    private var slots = emptyMap<Entry, Int>()
    private var next = 0

    fun update(queue: List<PlaybackTrack>): List<Int> {
        val counts = mutableMapOf<String, Int>()
        val updated = mutableMapOf<Entry, Int>()
        val order = queue.map { track ->
            val occurrence = counts.getOrDefault(track.id, 0)
            counts[track.id] = occurrence + 1
            val entry = Entry(track.id, occurrence)
            val slot = slots[entry] ?: next++
            updated[entry] = slot
            slot
        }
        slots = updated
        return order
    }
}

internal fun Long.cappedAtDuration(durationMs: Long?): Long =
    if (durationMs != null && durationMs > 0) coerceAtMost(durationMs) else this
