package com.nickbevers.iglomusic.playback.remote

import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayEnd
import com.nickbevers.iglomusic.playback.PlayKey
import com.nickbevers.iglomusic.playback.PlayRecorder
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.playback.PlaybackState
import com.nickbevers.iglomusic.playback.PlaybackStatus
import kotlin.math.abs

internal class PiPlayHistory(private val recorder: PlayRecorder, private val now: () -> Long) {
    private var previous: PlaybackState? = null
    private var sampledAt = 0L
    private var resume: PlayKey? = null
    private var resumeTrackId: String? = null
    val key: PlayKey? get() = recorder.key ?: resume

    fun replace(key: PlayKey? = null, trackId: String? = null, end: PlayEnd = PlayEnd.MOVED_ON) {
        finish(end)
        resume = key
        resumeTrackId = trackId
    }

    fun observe(state: PlaybackState, context: PlayContext?) {
        val time = now()
        val old = previous
        val changed = old != null && old.slot != state.slot
        val stopped = state.status == PlaybackStatus.STOPPED
        val elapsed = (time - sampledAt).coerceAtLeast(0)
        if (old?.status == PlaybackStatus.PLAYING) {
            val remaining = old.remaining
            val duration = old.currentTrack?.durationMs ?: 0
            val tolerance = minOf(END_TOLERANCE_MS, duration / 10)
            val loopCount = if (!changed && !stopped && remaining != null && old.repeat != PlaybackRepeat.OFF) {
                repeatCount(old, state.positionMs, elapsed, remaining, duration, tolerance)
            } else 0
            val completed = remaining != null && (changed || stopped || loopCount > 0) &&
                elapsed + tolerance >= remaining
            val heard = when {
                completed -> checkNotNull(remaining)
                changed || stopped -> elapsed
                else -> (state.positionMs - old.positionMs).coerceIn(0, elapsed)
            }
            recorder.listen(heard)
            if (completed) {
                recorder.finish(PlayEnd.COMPLETED)
                resume = null
                if (loopCount > 0) {
                    val track = checkNotNull(state.currentTrack)
                    repeat(loopCount - 1) {
                        recorder.start(track, context)
                        recorder.listen(duration)
                        recorder.finish(PlayEnd.COMPLETED)
                    }
                    if (state.status == PlaybackStatus.PLAYING) {
                        recorder.start(track, context)
                        recorder.listen(state.positionMs)
                    }
                }
            }
        }
        if (changed || stopped) {
            recorder.finish(if (changed && !stopped && old?.status != PlaybackStatus.STOPPED) {
                PlayEnd.MOVED_ON
            } else PlayEnd.STOPPED)
            if (old != null) resume = null
        }
        val track = state.currentTrack
        val continued = resume.takeIf { track?.id == resumeTrackId }
        val playing = state.status == PlaybackStatus.PLAYING
        if (track != null && !stopped && (playing || continued != null)) {
            if (playing && old?.status != PlaybackStatus.PLAYING) recorder.discardStale()
            recorder.start(track, context, continued, playing)
            resume = null
        }
        recorder.checkpoint()
        previous = state
        sampledAt = time
    }

    private fun repeatCount(
        old: PlaybackState,
        position: Long,
        elapsed: Long,
        remaining: Long,
        duration: Long,
        tolerance: Long,
    ): Int {
        val firstWrap = remaining + position
        if (elapsed + tolerance < firstWrap) return 0
        // Polls can span several repeats. The new position must agree with the time heard.
        val extra = if (old.repeat == PlaybackRepeat.ONE) (elapsed - firstWrap + tolerance) / duration else 0
        val expected = firstWrap + extra * duration
        if (abs(elapsed - expected) <= tolerance) return (1 + extra).toInt()
        return if (position < old.positionMs) 1 else 0
    }

    fun finish(end: PlayEnd) {
        accountUntil(now())
        recorder.finish(end)
        previous = null
        resume = null
    }

    fun seek(positionMs: Long) {
        val old = previous ?: return
        val time = now()
        accountUntil(time)
        previous = old.copy(positionMs = positionMs)
        sampledAt = time
    }

    fun pause() {
        val time = now()
        accountUntil(time)
        recorder.checkpoint(force = true)
        previous = previous?.copy(status = PlaybackStatus.PAUSED)
        sampledAt = time
    }

    fun disconnect() {
        recorder.checkpoint(force = true)
        previous = previous?.copy(status = PlaybackStatus.PAUSED)
    }

    private fun accountUntil(time: Long) {
        val old = previous ?: return
        if (old.status == PlaybackStatus.PLAYING) {
            val elapsed = (time - sampledAt).coerceAtLeast(0)
            recorder.listen(old.remaining?.let { minOf(it, elapsed) } ?: elapsed)
        }
    }

    private val PlaybackState.slot get() = queueSlots.getOrNull(currentIndex)
    private val PlaybackState.remaining get() =
        currentTrack?.durationMs?.takeIf { it > 0 }?.let { (it - positionMs).coerceAtLeast(0) }

    private companion object {
        const val END_TOLERANCE_MS = 1_200L
    }
}
