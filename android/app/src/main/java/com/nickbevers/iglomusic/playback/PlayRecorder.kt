package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.offline.db.PlayEvent
import java.util.UUID

internal const val PLAY_CHECKPOINT_MS = 10_000L

internal enum class PlayEnd { COMPLETED, MOVED_ON, STOPPED }

internal class PlayRecorder(
    private val output: PlayOutput,
    private val clock: () -> Long,
    private val write: (PlayEvent) -> Unit,
) {
    private var event: PlayEvent? = null
    private var savedMs = 0L
    val key: PlayKey? get() = event?.let { PlayKey(it.id, it.playedAt, it.output, savedMs) }

    fun start(track: PlaybackTrack, context: PlayContext?, resume: PlayKey? = null) {
        if (event != null) return
        val key = resume ?: PlayKey(UUID.randomUUID().toString(), clock(), output)
        savedMs = key.listenedMs
        event = PlayEvent(
            key.id, track.id, key.playedAt, key.listenedMs, false, false, key.output,
            context?.kind, context?.id, track.title, track.artist, track.album, track.albumId, track.durationMs,
        )
    }

    fun listen(ms: Long) {
        event = event?.let { it.copy(listenedMs = it.listenedMs + ms.coerceAtLeast(0)) }
    }

    fun checkpoint(force: Boolean = false) {
        val played = event ?: return
        val pending = played.listenedMs - savedMs
        if (pending == 0L || (!force && pending < PLAY_CHECKPOINT_MS)) return
        write(played.copy(listenedMs = pending))
        savedMs = played.listenedMs
    }

    fun finish(end: PlayEnd) {
        val played = event ?: return
        event = null
        write(played.copy(
            listenedMs = played.listenedMs - savedMs,
            completed = end == PlayEnd.COMPLETED,
            skipped = end == PlayEnd.MOVED_ON && !played.played,
        ))
    }
}

internal class PhonePlayHistory(
    private val recorder: PlayRecorder,
    private val now: () -> Long,
) {
    private var playingSince: Long? = null
    private var slot: Int? = null
    private var resume: PlayKey? = null
    val key: PlayKey? get() = recorder.key ?: resume

    fun restore(slot: Int?, key: PlayKey?) {
        this.slot = slot
        resume = key
    }

    fun observe(slot: Int?, track: PlaybackTrack?, context: PlayContext?, playing: Boolean, end: PlayEnd) {
        if (this.slot != slot) finish(end)
        this.slot = slot
        val time = now()
        if (track != null && (playing || resume != null)) {
            recorder.start(track, context, resume)
            resume = null
        }
        if (playing && track != null) {
            if (playingSince == null) playingSince = time
        } else pause(time)
    }

    fun checkpoint(force: Boolean = false) {
        val time = now()
        playingSince?.let {
            recorder.listen(time - it)
            playingSince = time
        }
        recorder.checkpoint(force)
    }

    fun finish(end: PlayEnd) {
        pause(now())
        recorder.finish(end)
        resume = null
    }

    private fun pause(time: Long) {
        playingSince?.let { recorder.listen(time - it) }
        playingSince = null
    }
}
