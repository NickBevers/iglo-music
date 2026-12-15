package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class Handoff(
    private val phone: Phone,
    private val withPi: suspend (suspend (Pi) -> Result) -> Result,
    private val libraryTrackIds: suspend (Set<String>) -> Set<String>?,
    private val phoneIds: () -> Map<String, String> = { emptyMap() },
    private val selectMode: suspend (PlaybackMode) -> Unit,
) {
    interface Phone {
        suspend fun pauseForHandoff(): PlaybackState
        fun playableTracks(tracks: List<PlaybackTrack>): Flow<Set<String>>
        suspend fun playForHandoff(queue: Queue, repeat: PlaybackRepeat, paused: Boolean)
        suspend fun resumeForHandoff()
        suspend fun stopForHandoff()
    }

    interface Pi {
        suspend fun freshState(): PlaybackState
        suspend fun pause()
        suspend fun play(queue: Queue)
        suspend fun seek(positionMs: Long)
        suspend fun repeat(repeat: PlaybackRepeat)
        suspend fun resume()
        suspend fun stop()
    }

    data class Queue(
        val tracks: List<PlaybackTrack>,
        val index: Int,
        val positionMs: Long,
        val context: PlayContext? = null,
        val playKey: PlayKey? = null,
    )

    enum class Problem { PI_UNREACHABLE, PI_TOKEN, PI_QUEUE, NOTHING_PLAYABLE, AVAILABILITY_TIMEOUT, PHONE, TRANSFER }
    class Failed(val problem: Problem) : IOException()

    data class Result(
        val problem: Problem? = null,
        val skipped: List<String> = emptyList(),
        val startedFromBeginning: Boolean = false,
        val sourceLeftPaused: Boolean = false,
        val skippedPhone: Boolean = false,
    )

    private data class Selection(val queue: Queue, val skipped: List<String>)
    private val switching = Mutex()

    suspend fun keepBoth(to: PlaybackMode) = switching.withLock {
        withContext(NonCancellable) { selectMode(to) }
    }

    suspend fun move(to: PlaybackMode): Result = switching.withLock {
        withContext(NonCancellable) {
            try {
                withPi { pi ->
                    val fresh = pi.readForHandoff()
                    if (to == PlaybackMode.REMOTE) moveToPi(pi) else moveToPhone(pi, fresh)
                }
            } catch (error: IOException) {
                Result(problem(error))
            }
        }
    }

    private suspend fun Pi.readForHandoff(): PlaybackState =
        withTimeoutOrNull(5_000) { freshState() } ?: throw Failed(Problem.PI_UNREACHABLE)

    private suspend fun moveToPi(pi: Pi): Result {
        val local = phone.pauseForHandoff()
        val idsByPhone = phoneIds()
        val source = local.copy(queue = local.queue.map { it.forPi(idsByPhone) ?: it })
        val skippedPhone = source.queue.any { it.id.isPhoneId() }
        val playing = source.isPlaying()
        var mayHaveStarted = false
        var modeChanged = false
        var skipped = emptyList<String>()
        try {
            val ids = source.queue.filterNot { it.id.isPhoneId() }.mapTo(mutableSetOf()) { it.id }
            val selection = source.select(if (ids.isEmpty()) ids else libraryTrackIds(ids)?.intersect(ids) ?: ids)
            skipped = selection.skipped
            if (selection.queue.tracks.isEmpty()) throw Failed(Problem.NOTHING_PLAYABLE)
            mayHaveStarted = true
            pi.play(selection.queue)
            selectMode(PlaybackMode.REMOTE)
            modeChanged = true
            val seekFailed = if (selection.queue.positionMs > 0) !attempt { pi.seek(selection.queue.positionMs) }
                else false
            pi.repeat(source.repeat)
            if (!playing) pi.pause()
            phone.stopForHandoff()
            return Result(skipped = skipped, startedFromBeginning = seekFailed, skippedPhone = skippedPhone)
        } catch (error: IOException) {
            val piQuiet = !mayHaveStarted || attempt { pi.stop() } || attempt { pi.pause() }
            val restored = !modeChanged || attempt { selectMode(PlaybackMode.LOCAL) }
            val resumed = playing && restored && piQuiet && attempt { phone.resumeForHandoff() }
            return Result(problem(error), skipped, skippedPhone = skippedPhone, sourceLeftPaused = !piQuiet || (playing && !resumed))
        }
    }

    private suspend fun moveToPhone(pi: Pi, beforePause: PlaybackState): Result {
        val playing = beforePause.isPlaying()
        var paused = false
        var mayHaveStarted = false
        var modeChanged = false
        var skipped = emptyList<String>()
        try {
            pi.pause()
            paused = true
            val source = pi.readForHandoff()
            val playable = withTimeoutOrNull(5_000) { phone.playableTracks(source.queue).first() }
                ?: throw Failed(Problem.AVAILABILITY_TIMEOUT)
            val selection = source.select(playable)
            skipped = selection.skipped
            if (selection.queue.tracks.isEmpty()) throw Failed(Problem.NOTHING_PLAYABLE)
            mayHaveStarted = true
            phone.playForHandoff(selection.queue, source.repeat, paused = !playing)
            selectMode(PlaybackMode.LOCAL)
            modeChanged = true
            pi.stop()
            return Result(skipped = skipped)
        } catch (error: IOException) {
            val phoneQuiet = !mayHaveStarted || attempt { phone.stopForHandoff() } || attempt { phone.pauseForHandoff() }
            val restored = !modeChanged || attempt { selectMode(PlaybackMode.REMOTE) }
            val resumed = playing && paused && restored && phoneQuiet && attempt { pi.resume() }
            return Result(problem(error), skipped, sourceLeftPaused = !phoneQuiet || (playing && paused && !resumed))
        }
    }

    private fun PlaybackState.isPlaying() = status == PlaybackStatus.PLAYING || status == PlaybackStatus.BUFFERING

    private fun PlaybackState.select(ids: Set<String>): Selection {
        val (kept, dropped) = queue.withIndex().partition { it.value.id in ids }
        val index = kept.indexOfFirst { it.index >= currentIndex }.coerceAtLeast(0)
        val position = positionMs.takeIf { kept.getOrNull(index)?.index == currentIndex } ?: 0
        val key = playKey.takeIf { kept.getOrNull(index)?.index == currentIndex }
        return Selection(Queue(kept.map { it.value }, index, position, context, key), dropped.map { it.value.title })
    }

    private fun problem(error: IOException) = (error as? Failed)?.problem ?: Problem.TRANSFER

    private suspend fun attempt(action: suspend () -> Unit): Boolean = try {
        action()
        true
    } catch (_: IOException) {
        false
    }
}
