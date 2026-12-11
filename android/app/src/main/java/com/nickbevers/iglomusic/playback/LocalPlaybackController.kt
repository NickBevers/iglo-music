package com.nickbevers.iglomusic.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.nickbevers.iglomusic.R
import java.util.concurrent.ExecutionException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
internal class LocalPlaybackController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val downloadedIds: Flow<Set<String>>,
    private val streamingReady: Flow<Boolean>,
) : PlaybackController {
    private val mutableState = MutableStateFlow(PlaybackState())
    override val state = mutableState.asStateFlow()

    private val pending = ArrayDeque<(MediaController) -> Unit>()
    private var connection: ListenableFuture<MediaController>? = null
    private var client: MediaController? = null
    private var positionSampler: Job? = null
    private var queue: List<PlaybackTrack> = emptyList()
    private var tracksBySlot: Map<Int, PlaybackTrack> = emptyMap()
    private var skippedSlots: IntArray? = null
    private var skipped: List<SkippedTrack> = emptyList()

    private val listener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (client !== controller) return
            disconnect()
            mutableState.value = PlaybackState()
            if (pending.isNotEmpty()) connect()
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
                if (observing) connect() else if (pending.isEmpty()) disconnect()
            }
        }
    }

    override fun playableTracks(tracks: List<PlaybackTrack>): Flow<Set<String>> =
        playableTracks(tracks, downloadedIds, streamingReady)

    override fun play(tracks: List<PlaybackTrack>, startIndex: Int, shuffle: Boolean) {
        val queue = tracks.toList()
        command { controller ->
            val items = try {
                queue.mapIndexed { slot, track -> track.mediaItem(slot, shuffle.takeIf { slot == 0 }) }
            } catch (_: IllegalArgumentException) {
                mutableState.value = state.value.copy(error = context.getString(R.string.playback_invalid_track))
                return@command
            }
            if (items.isEmpty()) {
                controller.stop()
                controller.setMediaItems(emptyList())
            } else {
                controller.setMediaItems(items, startIndex.coerceIn(items.indices), 0)
                controller.prepare()
                controller.play()
            }
        }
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

    override fun next() = command(MediaController::seekToNext)
    override fun previous() = command(MediaController::seekToPrevious)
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

    override fun setShuffle(enabled: Boolean) = command { controller ->
        val args = Bundle().apply { putBoolean(EXTRA_SHUFFLE, enabled) }
        controller.sendCustomCommand(shuffleCommand, args)
    }

    override fun setRepeat(repeat: PlaybackRepeat) = command {
        it.repeatMode = when (repeat) {
            PlaybackRepeat.OFF -> Player.REPEAT_MODE_OFF
            PlaybackRepeat.ONE -> Player.REPEAT_MODE_ONE
            PlaybackRepeat.ALL -> Player.REPEAT_MODE_ALL
        }
    }

    private fun command(action: (MediaController) -> Unit) {
        scope.launch {
            val connected = client
            if (connected?.isConnected == true) {
                action(connected)
            } else {
                pending.addLast(action)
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
            else mutableState.value = state.value.copy(error = context.getString(R.string.playback_session_unavailable))
            return
        }
        client = controller
        controller.addListener(playerListener)
        readQueue(controller)
        readState(controller, queueChanged = true)
        while (controller.isConnected && pending.isNotEmpty()) pending.removeFirst()(controller)
        if (pending.isNotEmpty()) {
            disconnect()
            if (retry) connect(retry = false)
        } else if (mutableState.subscriptionCount.value == 0) disconnect()
    }

    private fun disconnect() {
        val future = connection
        connection = null
        client?.removeListener(playerListener)
        client = null
        positionSampler?.cancel()
        positionSampler = null
        queue = emptyList()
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
                    tracksBySlot[slot]?.let { add(SkippedTrack(it.id, it.title)) }
                }
            }
        }
        val status = when {
            queue.isEmpty() || controller.playbackState == Player.STATE_IDLE ||
                controller.playbackState == Player.STATE_ENDED -> PlaybackStatus.STOPPED
            controller.isPlaying -> PlaybackStatus.PLAYING
            controller.playWhenReady && controller.playbackState == Player.STATE_BUFFERING -> PlaybackStatus.BUFFERING
            else -> PlaybackStatus.PAUSED
        }
        mutableState.value = PlaybackState(
            status = status,
            positionMs = if (status == PlaybackStatus.STOPPED) 0 else controller.currentPosition,
            queue = queue,
            currentIndex = if (queue.isEmpty()) -1 else controller.currentMediaItemIndex,
            shuffle = extras.getBoolean(EXTRA_SHUFFLE),
            repeat = when (controller.repeatMode) {
                Player.REPEAT_MODE_ONE -> PlaybackRepeat.ONE
                Player.REPEAT_MODE_ALL -> PlaybackRepeat.ALL
                else -> PlaybackRepeat.OFF
            },
            skipped = skipped,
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
