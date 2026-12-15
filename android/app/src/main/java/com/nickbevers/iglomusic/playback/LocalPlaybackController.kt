package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.SessionResult
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.nickbevers.iglomusic.R
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

@OptIn(UnstableApi::class)
internal class LocalPlaybackController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val downloadedIds: Flow<Set<String>>,
    private val streamingReady: Flow<Boolean>,
    libraryTrackIds: suspend (Set<String>) -> Set<String>?,
) : PlaybackController, Handoff.Phone {
    private val mutableState = MutableStateFlow(PlaybackState())
    override val state = mutableState.asStateFlow()

    private class Pending(val run: (MediaController) -> Unit, val unavailable: () -> Unit)

    private val pending = ArrayDeque<Pending>()
    private var handoffUsers = 0
    private var waitingForUnsubscribe = false
    private var connection: ListenableFuture<MediaController>? = null
    private var client: MediaController? = null
    private var positionSampler: Job? = null
    private var queue: List<PlaybackTrack> = emptyList()
    private var queueSlots: List<Int> = emptyList()
    private var tracksBySlot: Map<Int, PlaybackTrack> = emptyMap()
    private var skippedSlots: IntArray? = null
    private var skipped: List<SkippedTrack> = emptyList()

    private val listener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (client !== controller) return
            disconnect()
            mutableState.value = PlaybackState()
            if (pending.isNotEmpty() || (mutableState.subscriptionCount.value > 0 && !waitingForUnsubscribe)) connect()
        }

        override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
            if (client === controller) readState(controller, extras)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val controller = client ?: return
            val timelineChanged = events.contains(Player.EVENT_TIMELINE_CHANGED)
            if (timelineChanged) readQueue(controller)
            readState(controller, queueChanged = timelineChanged)
        }
    }

    init {
        scope.launch {
            mutableState.subscriptionCount.map { it > 0 }.distinctUntilChanged().collect { observing ->
                if (observing) {
                    if (!waitingForUnsubscribe) connect()
                } else {
                    waitingForUnsubscribe = false
                    if (handoffUsers == 0 && pending.isEmpty()) disconnect()
                }
            }
        }
    }

    override fun playableTracks(tracks: List<PlaybackTrack>): Flow<Set<String>> =
        playableTracks(tracks, downloadedIds, streamingReady)

    override val unavailableQueueIds = QueueAvailability(libraryTrackIds, SystemClock::elapsedRealtime).observe(
        state.map { it.queue }.distinctUntilChanged().map { tracks ->
            tracks.filter { it.id.isPhoneId() || supportsPlaybackFormat(it.extension) }.mapTo(mutableSetOf()) { it.id }
        }.distinctUntilChanged(),
        downloadedIds,
        streamingReady,
    )

    private val editErrors = MutableSharedFlow<String>(extraBufferCapacity = 1)
    override val queueErrors: Flow<String> = editErrors

    override fun play(
        tracks: List<PlaybackTrack>,
        startIndex: Int,
        shuffle: Boolean,
        startPositionMs: Long?,
        context: PlayContext?,
    ) {
        if (tracks.isEmpty()) clear() else editTracks(QueueEdit.PLAY, tracks) {
            putInt(EXTRA_INDEX, startIndex)
            putBoolean(EXTRA_SHUFFLE, shuffle)
            putString(EXTRA_PLAY_CONTEXT, context?.encode()?.toString())
            if (startPositionMs != null) putLong(EXTRA_POSITION, startPositionMs)
        }
    }

    override fun addToQueue(tracks: List<PlaybackTrack>, next: Boolean, onAdded: () -> Unit) {
        if (tracks.isNotEmpty()) editTracks(QueueEdit.ADD, tracks, onAdded) { putBoolean(EXTRA_NEXT, next) }
    }

    override fun removeAt(index: Int) = editQueue(QueueEdit.REMOVE) { putInt(EXTRA_INDEX, index) }
    override fun move(from: Int, to: Int) = editQueue(QueueEdit.MOVE) {
        putInt(EXTRA_INDEX, from)
        putInt(EXTRA_TO, to)
    }

    override fun clear() = editQueue(QueueEdit.CLEAR)
    override fun jumpTo(index: Int) = editQueue(QueueEdit.JUMP) { putInt(EXTRA_INDEX, index) }

    private fun editTracks(
        edit: QueueEdit,
        tracks: List<PlaybackTrack>,
        onSuccess: () -> Unit = {},
        arguments: Bundle.() -> Unit,
    ) {
        if (tracks.size > MAX_QUEUE_TRACKS) {
            editErrors.tryEmit(context.getString(R.string.local_queue_limit))
            return
        }
        try {
            tracks.forEach(PlaybackTrack::validateSource)
        } catch (_: IllegalArgumentException) {
            editErrors.tryEmit(context.getString(R.string.playback_invalid_track))
            return
        }
        editQueue(edit, onSuccess) {
            putBinder(EXTRA_TRACKS, QueueTracks(tracks.toList()))
            arguments()
        }
    }

    private fun editQueue(edit: QueueEdit, onSuccess: () -> Unit = {}, arguments: Bundle.() -> Unit = {}) =
        command { controller ->
            val args = Bundle().apply {
                putString(EXTRA_EDIT, edit.name)
                arguments()
            }
            val result = controller.sendCustomCommand(queueCommand, args)
            result.addListener({
                if (!result.isCancelled && client === controller) {
                    val response = try {
                        Futures.getDone(result)
                    } catch (_: ExecutionException) {
                        null
                    }
                    when {
                        response?.resultCode == SessionResult.RESULT_SUCCESS -> onSuccess()
                        response?.extras?.getBoolean(EXTRA_QUEUE_LIMIT) == true ->
                            editErrors.tryEmit(context.getString(R.string.local_queue_limit))
                        else -> editErrors.tryEmit(context.getString(R.string.local_queue_edit_failed))
                    }
                }
            }, ContextCompat.getMainExecutor(context))
        }

    override fun playPause() = command { controller ->
        if (controller.mediaItemCount == 0) return@command
        if (controller.playWhenReady && controller.playbackState != Player.STATE_ENDED) {
            controller.pause()
        } else {
            if (controller.playbackState == Player.STATE_ENDED) controller.seekToDefaultPosition()
            controller.prepare()
            controller.play()
        }
    }

    override fun stop() = editQueue(QueueEdit.STOP)

    override suspend fun pauseForHandoff(): PlaybackState = handoffController { controller ->
        readState(controller)
        val before = state.value
        val extras = controller.handoffEdit(QueueEdit.PAUSE)
        before.copy(
            context = extras.getString(EXTRA_PLAY_CONTEXT)?.let { PlayContext.decode(JSONObject(it)) },
            playKey = extras.getString(EXTRA_PLAY_KEY)?.let { PlayKey.decode(JSONObject(it)) },
        )
    }

    override suspend fun playForHandoff(queue: Handoff.Queue, repeat: PlaybackRepeat, paused: Boolean) =
        handoffController { controller ->
            controller.handoffEdit(QueueEdit.PLAY) {
                putBinder(EXTRA_TRACKS, QueueTracks(queue.tracks))
                putInt(EXTRA_INDEX, queue.index)
                putLong(EXTRA_POSITION, queue.positionMs)
                putInt(EXTRA_REPEAT, repeat.mediaRepeat())
                putBoolean(EXTRA_PAUSED, paused)
                putBoolean(EXTRA_HANDOFF, true)
                putString(EXTRA_PLAY_CONTEXT, queue.context?.encode()?.toString())
                putString(EXTRA_PLAY_KEY, queue.playKey?.encode()?.toString())
            }
            Unit
        }

    override suspend fun resumeForHandoff() {
        handoffController { it.handoffEdit(QueueEdit.RESUME) }
    }

    override suspend fun stopForHandoff() = handoffController { controller ->
        val stop = QueueStop()
        waitingForUnsubscribe = mutableState.subscriptionCount.value > 0
        try {
            controller.sendCustomCommand(queueCommand, Bundle().apply {
                putString(EXTRA_EDIT, QueueEdit.STOP.name)
                putBinder(EXTRA_STOP_COMPLETION, stop)
            })
            stop.completed.await()
        } finally {
            if (!stop.completed.isCompleted) waitingForUnsubscribe = false
        }
    }

    private suspend fun <T : Any> handoffController(action: suspend (MediaController) -> T): T =
        withContext(Dispatchers.Main.immediate) {
            handoffUsers++
            try {
                withTimeoutOrNull(5_000) {
                    val controller = suspendCancellableCoroutine<MediaController?> { ready ->
                        command(onFailure = { ready.resume(null) }) { ready.resume(it) }
                    } ?: throw Handoff.Failed(Handoff.Problem.PHONE)
                    action(controller)
                } ?: throw Handoff.Failed(Handoff.Problem.PHONE)
            } finally {
                handoffUsers--
                if (handoffUsers == 0 && mutableState.subscriptionCount.value == 0 && pending.isEmpty()) disconnect()
            }
        }

    private suspend fun MediaController.handoffEdit(edit: QueueEdit, arguments: Bundle.() -> Unit = {}): Bundle {
        val result = sendCustomCommand(queueCommand, Bundle().apply {
            putString(EXTRA_EDIT, edit.name)
            arguments()
        })
        return suspendCancellableCoroutine<Bundle?> { ready ->
            result.addListener({
                val response = try {
                    if (result.isCancelled) null else Futures.getDone(result)
                } catch (_: ExecutionException) {
                    null
                }
                ready.resume(response?.takeIf { it.resultCode == SessionResult.RESULT_SUCCESS }?.extras)
            }, ContextCompat.getMainExecutor(context))
        } ?: throw Handoff.Failed(Handoff.Problem.PHONE)
    }

    override fun next() = command(action = MediaController::seekToNext)
    override fun previous() = command(action = MediaController::seekToPrevious)
    override fun previousTrack() = command { controller ->
        val count = controller.mediaItemCount
        if (count < 2) return@command
        val index = controller.currentMediaItemIndex
        val previous = when {
            index > 0 -> index - 1
            index == 0 && controller.repeatMode == Player.REPEAT_MODE_ALL -> count - 1
            else -> return@command
        }
        controller.seekToDefaultPosition(previous)
        controller.prepare()
        controller.play()
    }

    override fun seekTo(positionMs: Long) = command { it.seekTo(positionMs.coerceAtLeast(0)) }

    override fun setShuffle(enabled: Boolean) = editQueue(QueueEdit.SHUFFLE) {
        putBoolean(EXTRA_SHUFFLE, enabled)
    }

    override fun setRepeat(repeat: PlaybackRepeat) = command { it.repeatMode = repeat.mediaRepeat() }

    private fun command(onFailure: () -> Unit = {}, action: (MediaController) -> Unit) {
        scope.launch {
            val connected = client
            if (connected?.isConnected == true) {
                action(connected)
            } else {
                pending.addLast(Pending(action, onFailure))
                if (connected != null) disconnect()
                connect()
            }
        }
    }

    private fun connect(retry: Boolean = true) {
        if (connection != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).setListener(listener).buildAsync()
        connection = future
        future.addListener({
            if (connection === future) completeConnection(future, retry)
        }, ContextCompat.getMainExecutor(context))
    }

    private fun completeConnection(future: ListenableFuture<MediaController>, retry: Boolean) {
        val controller = try {
            Futures.getDone(future)
        } catch (_: ExecutionException) {
            null
        }
        if (controller?.isConnected != true) {
            disconnect()
            if (retry) connect(retry = false)
            else {
                mutableState.value = state.value.copy(error = context.getString(R.string.playback_session_unavailable))
                while (pending.isNotEmpty()) pending.removeFirst().unavailable()
            }
            return
        }
        client = controller
        controller.addListener(playerListener)
        readQueue(controller)
        readState(controller, queueChanged = true)
        while (controller.isConnected && pending.isNotEmpty()) pending.removeFirst().run(controller)
        if (pending.isNotEmpty()) {
            disconnect()
            if (retry) connect(retry = false)
        } else if (handoffUsers == 0 && mutableState.subscriptionCount.value == 0) disconnect()
    }

    private fun disconnect() {
        val future = connection
        connection = null
        client?.removeListener(playerListener)
        client = null
        positionSampler?.cancel()
        positionSampler = null
        queue = emptyList()
        queueSlots = emptyList()
        tracksBySlot = emptyMap()
        skippedSlots = null
        skipped = emptyList()
        if (future != null) MediaController.releaseFuture(future)
    }

    private fun readQueue(controller: MediaController) {
        val bySlot = mutableMapOf<Int, PlaybackTrack>()
        queue = List(controller.mediaItemCount) { index ->
            val item = controller.getMediaItemAt(index)
            item.playbackTrack().also { bySlot[item.queueSlot()] = it }
        }
        queueSlots = bySlot.keys.toList()
        tracksBySlot = bySlot
    }

    private fun readState(
        controller: MediaController,
        extras: Bundle = controller.sessionExtras,
        queueChanged: Boolean = false,
    ) {
        val slots = extras.getIntArray(EXTRA_SKIPPED)
        if (queueChanged || !skippedSlots.contentEquals(slots)) {
            skippedSlots = slots
            skipped = buildList {
                slots?.forEach { slot ->
                    tracksBySlot[slot]?.let { add(SkippedTrack(it.id, it.title, slot)) }
                }
            }
        }
        val movedTo = extras.getString(EXTRA_MOVED_TO)
        val movedFrom = extras.getString(EXTRA_MOVED_FROM)
        val movedSlot = extras.getInt(EXTRA_MOVED_SLOT, -1)
        val displayQueue = if (movedTo == null) queue else queue.mapIndexed { index, track ->
            if (queueSlots[index] == movedSlot && track.id == movedFrom) track.copy(id = movedTo) else track
        }
        val displaySkipped = if (movedTo == null) skipped else skipped.map { track ->
            if (track.slot == movedSlot && track.id == movedFrom) track.copy(id = movedTo) else track
        }
        val status = when {
            queue.isEmpty() || extras.getBoolean(EXTRA_STOPPED) ||
                controller.playbackState == Player.STATE_ENDED -> PlaybackStatus.STOPPED
            controller.isPlaying -> PlaybackStatus.PLAYING
            controller.playWhenReady && controller.playbackState == Player.STATE_BUFFERING -> PlaybackStatus.BUFFERING
            else -> PlaybackStatus.PAUSED
        }
        mutableState.value = PlaybackState(
            status = status,
            context = extras.getString(EXTRA_PLAY_CONTEXT)?.let { PlayContext.decode(JSONObject(it)) },
            playKey = extras.getString(EXTRA_PLAY_KEY)?.let { PlayKey.decode(JSONObject(it)) },
            positionMs = if (status == PlaybackStatus.STOPPED) 0 else controller.currentPosition,
            queue = displayQueue,
            queueSlots = queueSlots,
            currentIndex = if (queue.isEmpty()) -1 else controller.currentMediaItemIndex,
            shuffle = extras.getBoolean(EXTRA_SHUFFLE),
            repeat = controller.playbackRepeat(),
            skipped = displaySkipped,
            error = if (status == PlaybackStatus.STOPPED && skipped.isNotEmpty()) {
                context.getString(skippedMessage(skipped.size, queue.size))
            } else null,
        )
        if (controller.isPlaying && positionSampler == null) {
            positionSampler = scope.launch {
                while (true) {
                    delay(250)
                    mutableState.value = state.value.copy(positionMs = controller.currentPosition)
                }
            }
        } else if (!controller.isPlaying) {
            positionSampler?.cancel()
            positionSampler = null
        }
    }
}

internal fun skippedMessage(skippedCount: Int, queueSize: Int): Int =
    if (skippedCount == queueSize) R.string.playback_all_skipped else R.string.playback_skipped
