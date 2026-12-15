package com.nickbevers.iglomusic.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.app.NotificationManagerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.MainActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

internal val queueCommand = SessionCommand("iglo.queue", Bundle.EMPTY)
internal const val EXTRA_HANDOFF = "iglo.handoff"
internal const val EXTRA_PLAY_CONTEXT = "iglo.playContext"
internal const val EXTRA_PLAY_KEY = "iglo.playKey"
internal const val EXTRA_EDIT = "iglo.edit"
internal const val EXTRA_TRACKS = "iglo.tracks"
internal const val EXTRA_INDEX = "iglo.index"
internal const val EXTRA_TO = "iglo.to"
internal const val EXTRA_NEXT = "iglo.next"
internal const val EXTRA_POSITION = "iglo.position"
internal const val EXTRA_REPEAT = "iglo.repeat"
internal const val EXTRA_PAUSED = "iglo.paused"
internal const val EXTRA_STOP_COMPLETION = "iglo.stopCompletion"
internal const val EXTRA_QUEUE_LIMIT = "iglo.queueLimit"
internal const val EXTRA_MOVED_SLOT = "iglo.movedSlot"
internal const val EXTRA_MOVED_FROM = "iglo.movedFrom"
internal const val EXTRA_MOVED_TO = "iglo.movedTo"

// The controller and service share a process. Large track lists stay out of the command parcel.
internal class QueueTracks(val tracks: List<PlaybackTrack>) : Binder()

internal class QueueStop : Binder() {
    val completed = CompletableDeferred<Unit>()
}

internal enum class QueueEdit { PLAY, ADD, REMOVE, MOVE, CLEAR, JUMP, SHUFFLE, PAUSE, RESUME, STOP }

internal fun PlaybackRepeat.mediaRepeat(): Int = when (this) {
    PlaybackRepeat.OFF -> Player.REPEAT_MODE_OFF
    PlaybackRepeat.ONE -> Player.REPEAT_MODE_ONE
    PlaybackRepeat.ALL -> Player.REPEAT_MODE_ALL
}

internal fun Player.playbackRepeat(): PlaybackRepeat = when (repeatMode) {
    Player.REPEAT_MODE_ONE -> PlaybackRepeat.ONE
    Player.REPEAT_MODE_ALL -> PlaybackRepeat.ALL
    else -> PlaybackRepeat.OFF
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var playbackScope: CoroutineScope? = null
    private val order = QueueOrder()
    private val skippedSlots = linkedSetOf<Int>()
    private val failedSlots = mutableSetOf<Int>()
    private var activePlayer: ExoPlayer? = null
    private val player: ExoPlayer get() = checkNotNull(activePlayer)
    private var session: MediaSession? = null
    private var idleTimeout: Job? = null
    private var restoring: Job? = null

    private val store get() = (application as IgloMusicApplication).queueStore
    private lateinit var history: PhonePlayHistory
    private var context: PlayContext? = null
    private var checkpoint: QueueCheckpoint? = null
    private var entries: List<QueueEntry>? = null
    private var explicitlyStopping = false
    private var stopped = false
    private var editingQueue = false
    private var queueEditor: QueueEditor? = null
    @Volatile private var trackMoves: QueueTrackMoves? = null

    override fun onCreate() {
        super.onCreate()
        val provider = DefaultMediaNotificationProvider.Builder(applicationContext).build()
        setMediaNotificationProvider(object : MediaNotification.Provider by provider {
            override fun createNotification(
                mediaSession: MediaSession,
                mediaButtonPreferences: ImmutableList<CommandButton>,
                actionFactory: MediaNotification.ActionFactory,
                onNotificationChangedCallback: MediaNotification.Provider.Callback,
            ): MediaNotification =
                provider.createNotification(mediaSession, mediaButtonPreferences, actionFactory) { notification ->
                    if (canPostNotification(mediaSession)) onNotificationChangedCallback.onNotificationChanged(notification)
                }
        })
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
    }

    override fun onUpdateNotificationAsync(
        session: MediaSession,
        startInForegroundRequired: Boolean,
    ): ListenableFuture<Void?> =
        if (canPostNotification(session)) super.onUpdateNotificationAsync(session, startInForegroundRequired)
        else Futures.immediateVoidFuture()

    private fun canPostNotification(active: MediaSession): Boolean =
        session === active && !explicitlyStopping

    private fun createSession(): MediaSession {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        playbackScope = scope
        val app = application as IgloMusicApplication
        val listeningHistory = app.listeningHistory
        history = PhonePlayHistory(
            PlayRecorder(PlayOutput.PHONE, System::currentTimeMillis, listeningHistory::canResume, listeningHistory::record),
            SystemClock::elapsedRealtime,
        )
        val resolver = TrackSourceResolver(
            downloadedFile = { id ->
                app.offlineRepository.downloadedFile(id) ?: trackMoves?.replacementSource(id)?.let {
                    app.offlineRepository.downloadedFile(it)
                }
            },
            reachableEndpoint = app.streamingAccess::streamEndpoint,
        )
        val mediaSources = DefaultMediaSourceFactory(
            DataSource.Factory {
                TrackDataSource(resolver) { id ->
                    app.phoneMusic.uri(id)?.let { androidx.media3.datasource.ContentDataSource(app) to it }
                }
            },
            DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true),
        ).setLoadErrorHandlingPolicy(PlaybackLoadPolicy())
        val player = ExoPlayer.Builder(this, mediaSources)
            // Media3 creates and posts notifications inline when both handlers use the main looper.
            .setLooper(Looper.getMainLooper())
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build().apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                    .build()
            }
        activePlayer = player
        trackMoves = QueueTrackMoves(player)
        queueEditor = QueueEditor(
            player, order, skippedSlots, failedSlots,
            slotAt = { player.getMediaItemAt(it).queueSlot() },
            playAt = ::playAt,
            markStopped = { stopped = true },
        )
        val controls = object : ForwardingSimpleBasePlayer(player) {
            override fun getState(): State {
                val state = super.getState()
                val hasQueue = player.mediaItemCount > 0
                val commands = state.availableCommands.buildUpon()
                    .addIf(Player.COMMAND_SEEK_TO_NEXT, hasQueue)
                    .addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, hasQueue)
                    .addIf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, hasQueue)
                    .build()
                return state.buildUpon()
                    .setAvailableCommands(commands)
                    .setMaxSeekToPreviousPositionMs(PREVIOUS_RESTART_MS)
                    .build()
            }

            override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
                if (explicitlyStopping && playWhenReady) return Futures.immediateVoidFuture()
                if (playWhenReady && player.mediaItemCount > 0) {
                    if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                    if (stopped) {
                        stopped = false
                        publishQueueDetails()
                    }
                    player.prepare()
                }
                return super.handleSetPlayWhenReady(playWhenReady)
            }

            override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
                if (explicitlyStopping) return Futures.immediateVoidFuture()
                when (seekCommand) {
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> previousTrack()
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> nextTrack()
                    else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
                }
                return Futures.immediateVoidFuture()
            }
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val active = MediaSession.Builder(this, controls)
            .setSessionActivity(openApp)
            .setBitmapLoader(PlaybackArtwork(scope, app.offlineRepository, app.streamingAccess, app.phoneMusic::cover))
            .setCallback(SessionCallback())
            .build()
        session = active
        val restoring = scope.launch { restoreQueue() }
        this.restoring = restoring
        scope.launch {
            restoring.join()
            while (true) {
                delay(1_000)
                if (player.isPlaying) saveQueue()
            }
        }
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (session !== active || editingQueue) return
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                ) history.finish(PlayEnd.COMPLETED)
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (session !== active || editingQueue) return
                val priorKey = history.key
                val ended = player.playbackState == Player.STATE_ENDED
                if (ended) history.finish(PlayEnd.COMPLETED)
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
                    player.playbackState == Player.STATE_IDLE && player.playerError == null
                ) history.finish(PlayEnd.STOPPED)
                observeHistory()
                if (priorKey != history.key || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    publishQueueDetails()
                }
                if (trackMoves?.readyToReplace() == true) remapQueueTracks(emptyMap())
                if (player.isPlaying) failedSlots.clear()
                if (player.playbackState == Player.STATE_ENDED && player.playWhenReady) {
                    // Adding to a finished queue must leave it stopped.
                    stopAtCurrentTrack()
                }
                updateIdleTimeout()
                val paused = events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !player.isPlaying
                if (paused || events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_REPEAT_MODE_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                    )
                ) {
                    saveQueue(forcePosition = paused || events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    ))
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                scope.launch {
                    if (session === active && player.playerError === error) skipFailedTrack()
                }
            }
        })
        return active
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        if (explicitlyStopping) return null
        if (!isOwnController(controllerInfo)) {
            if (!controllerInfo.isTrusted) return null
            val app = application as IgloMusicApplication
            if (session == null && app.playbackRouter.mode.value == PlaybackMode.REMOTE) return null
        }
        return session ?: createSession()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (hasPlaybackIntent() && isPlaybackOngoing) return
        stopPlaybackService()
    }

    override fun onDestroy() {
        explicitlyStopping = true
        releasePlayback()
        super.onDestroy()
        cancelPlaybackNotification()
    }

    private fun hasPlaybackIntent(): Boolean =
        session != null && player.playWhenReady &&
            (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY)

    private suspend fun restoreQueue() {
        val saved = store.load()
        val restored = try {
            saved.entries.map { it.track.mediaItem(it.slot) }
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
        val snapshot = saved.takeIf { restored.size == saved.entries.size } ?: QueueSnapshot.empty
        context = snapshot.context
        order.restore(snapshot.shuffle, snapshot.original, snapshot.entries.map(QueueEntry::slot))
        skippedSlots.clear()
        failedSlots.clear()
        stopped = snapshot.entries.isEmpty()
        editingQueue = true
        try {
            snapshot.restorePaused(
                pause = player::pause,
                setQueue = { _, index, position -> player.setMediaItems(restored, index, position) },
                setRepeat = { player.repeatMode = it.mediaRepeat() },
            )
        } finally {
            editingQueue = false
        }
        val key = snapshot.playKey?.let { (application as IgloMusicApplication).listeningHistory.restore(it) }
        history.restore(snapshot.entries.getOrNull(snapshot.index)?.slot, key)
        observeHistory()
        entries = snapshot.entries
        checkpoint = QueueCheckpoint(snapshot)
        store.onTracksRemapped = ::remapQueueTracks
        updateIdleTimeout()
    }

    private fun observeHistory(end: PlayEnd = PlayEnd.MOVED_ON) {
        val item = player.currentMediaItem
        history.observe(item?.queueSlot(), item?.playbackTrack(), context, player.isPlaying, end)
    }

    private fun saveQueue(forcePosition: Boolean = false) {
        val checkpoint = checkpoint ?: return
        history.checkpoint(force = forcePosition && !player.isPlaying)
        val queue = entries ?: List(player.mediaItemCount) { index ->
            val item = player.getMediaItemAt(index)
            val slot = item.queueSlot()
            val track = item.playbackTrack()
            QueueEntry(slot, track.copy(id = trackMoves?.savedId(slot, track.id) ?: track.id))
        }.also { entries = it }
        val snapshot = QueueSnapshot(
            queue, order.original, player.currentMediaItemIndex.takeIf { queue.isNotEmpty() } ?: -1,
            if (queue.isEmpty() || stopped) 0 else player.currentPosition,
            order.shuffled, player.playbackRepeat(), context, history.key,
        )
        checkpoint.update(snapshot, player.playWhenReady, forcePosition, SystemClock.elapsedRealtime())?.let(store::save)
    }

    private fun remapQueueTracks(ids: Map<String, String>) {
        editingQueue = true
        try {
            trackMoves?.remap(ids)
        } finally {
            editingQueue = false
        }
        entries = null
        publishQueueDetails()
        saveQueue()
    }

    private fun updateIdleTimeout() {
        val active = session ?: return
        if (hasPlaybackIntent() || active.connectedControllers.any(::isOwnController)) {
            idleTimeout?.cancel()
            idleTimeout = null
        } else if (idleTimeout == null) {
            idleTimeout = playbackScope?.launch {
                delay(DEFAULT_FOREGROUND_SERVICE_TIMEOUT_MS)
                if (!hasPlaybackIntent() && active.connectedControllers.none(::isOwnController)) stopPlaybackService()
            }
        }
    }

    private fun stopPlaybackService() {
        explicitlyStopping = true
        releasePlayback()
        pauseAllPlayersAndStopSelf()
        cancelPlaybackNotification()
        explicitlyStopping = false
    }

    private fun cancelPlaybackNotification() {
        NotificationManagerCompat.from(this).cancel(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID)
    }

    private fun releasePlayback() {
        val active = session ?: return
        if (active in sessions) removeSession(active)
        // The removed session takes Media3's synchronous removal path.
        super.onUpdateNotificationAsync(active, false)
        saveQueue(forcePosition = true)
        history.finish(PlayEnd.STOPPED)
        checkpoint = null
        store.onTracksRemapped = null
        trackMoves = null
        entries = null
        session = null
        idleTimeout = null
        restoring = null
        playbackScope?.cancel()
        playbackScope = null
        active.release()
        activePlayer?.release()
        activePlayer = null
        queueEditor = null
    }

    private fun previousTrack() {
        if (player.mediaItemCount == 0) return
        playAt(previousIndex(player.currentMediaItemIndex, player.currentPosition))
    }

    private fun nextTrack() {
        if (player.mediaItemCount == 0) return
        val next = nextIndex(player.currentMediaItemIndex, player.mediaItemCount, player.repeatMode == Player.REPEAT_MODE_ALL)
        if (next == null || next == player.currentMediaItemIndex) history.finish(PlayEnd.MOVED_ON)
        if (next == null) stopAtCurrentTrack() else playAt(next)
    }

    private fun playAt(index: Int) {
        player.seekToDefaultPosition(index)
        startPlayback()
    }

    private fun startPlayback() {
        val wasStopped = stopped
        stopped = false
        player.prepare()
        player.play()
        if (wasStopped && !editingQueue) publishQueueDetails()
    }

    private fun stopAtCurrentTrack() {
        stopped = true
        player.pause()
        player.stop()
        player.seekToDefaultPosition()
        if (!editingQueue) publishQueueDetails()
    }

    private fun skipFailedTrack() {
        val slot = player.currentMediaItem?.queueSlot() ?: return
        history.finish(PlayEnd.STOPPED)
        failedSlots.add(slot)
        skippedSlots.add(slot)
        publishQueueDetails()
        val next = nextPlayableIndex(
            player.currentMediaItemIndex, player.mediaItemCount, player.repeatMode == Player.REPEAT_MODE_ALL,
        ) { player.getMediaItemAt(it).queueSlot() in failedSlots }
        if (next == null) {
            failedSlots.clear()
            stopAtCurrentTrack()
        } else {
            // Keep the play intent if an error arrived while the listener had paused.
            player.seekToDefaultPosition(next)
            player.prepare()
        }
    }

    private fun shuffle(enabled: Boolean) {
        val items = List(player.mediaItemCount, player::getMediaItemAt)
        order.shuffle(items, player.currentMediaItemIndex, enabled, MediaItem::queueSlot, player::replaceMediaItems)
    }

    private fun queueDetails(): Bundle = Bundle().apply {
        putBoolean(EXTRA_SHUFFLE, order.shuffled)
        putString(EXTRA_PLAY_CONTEXT, context?.encode()?.toString())
        putString(EXTRA_PLAY_KEY, history.key?.encode()?.toString())
        putBoolean(EXTRA_STOPPED, stopped)
        putIntArray(EXTRA_SKIPPED, skippedSlots.toIntArray())
        player.currentMediaItem?.let { item ->
            val slot = item.queueSlot()
            val old = item.mediaId
            val new = trackMoves?.savedId(slot, old)
            if (new != null && new != old) {
                putInt(EXTRA_MOVED_SLOT, slot)
                putString(EXTRA_MOVED_FROM, old)
                putString(EXTRA_MOVED_TO, new)
            }
        }
    }

    private fun publishQueueDetails() {
        val active = session ?: return
        for (controller in active.connectedControllers.filter(::isOwnController)) {
            active.setSessionExtras(controller, queueDetails())
        }
    }

    private fun isOwnController(controller: MediaSession.ControllerInfo): Boolean =
        controller.uid == applicationInfo.uid

    private fun editQueue(edit: QueueEdit, args: Bundle) {
        val index = args.getInt(EXTRA_INDEX)
        val count = player.mediaItemCount
        when (edit) {
            QueueEdit.PLAY, QueueEdit.ADD -> {
                val tracks = requireNotNull(args.getBinder(EXTRA_TRACKS) as? QueueTracks).tracks
                if (tracks.isEmpty()) return
                checkNotNull(queueEditor).checkCapacity(edit, tracks.size)
                tracks.forEach(PlaybackTrack::validateSource)
                if (edit == QueueEdit.PLAY) {
                    val start = index.coerceIn(tracks.indices)
                    val slots = order.newOrder(tracks.size, start, args.getBoolean(EXTRA_SHUFFLE))
                    val firstSlot = slots.min()
                    val items = slots.map { slot -> tracks[slot - firstSlot].mediaItem(slot) }
                    val selected = slots.indexOf(firstSlot + start)
                    skippedSlots.clear()
                    failedSlots.clear()
                    history.finish(if (args.getBoolean(EXTRA_HANDOFF)) PlayEnd.STOPPED else PlayEnd.MOVED_ON)
                    context = args.getString(EXTRA_PLAY_CONTEXT)?.let { PlayContext.decode(JSONObject(it)) }
                    val key = args.getString(EXTRA_PLAY_KEY)?.let { PlayKey.decode(JSONObject(it)) }
                    history.restore(slots[selected], key)
                    val paused = args.getBoolean(EXTRA_PAUSED)
                    if (paused) player.pause()
                    player.setMediaItems(items, selected, args.getLong(EXTRA_POSITION).coerceAtLeast(0))
                    if (args.containsKey(EXTRA_REPEAT)) player.repeatMode = args.getInt(EXTRA_REPEAT)
                    if (paused) {
                        stopped = false
                        player.prepare()
                    } else startPlayback()
                } else {
                    val next = args.getBoolean(EXTRA_NEXT)
                    val at = queueInsertIndex(count, player.currentMediaItemIndex, next)
                    val after = if (next) player.currentMediaItem?.queueSlot() else null
                    val slots = order.add(tracks.size, after)
                    player.addMediaItems(at, tracks.zip(slots) { track, slot -> track.mediaItem(slot) })
                }
            }
            QueueEdit.REMOVE -> checkNotNull(queueEditor).removeAt(index)
            QueueEdit.MOVE -> {
                val to = args.getInt(EXTRA_TO)
                require(index in 0 until count && to in 0 until count)
                // The Pi only moves the entry in playback order.
                if (index != to) player.moveMediaItem(index, to)
            }
            QueueEdit.CLEAR -> {
                history.finish(PlayEnd.STOPPED)
                context = null
                checkNotNull(queueEditor).clear()
            }
            QueueEdit.JUMP -> {
                require(index in 0 until count)
                playAt(index)
            }
            QueueEdit.SHUFFLE -> shuffle(args.getBoolean(EXTRA_SHUFFLE))
            QueueEdit.PAUSE -> {
                player.pause()
                observeHistory()
                history.checkpoint(force = true)
            }
            QueueEdit.RESUME -> if (count > 0) startPlayback() else Unit
            QueueEdit.STOP -> {
                history.finish(PlayEnd.STOPPED)
                explicitlyStopping = true
                stopAtCurrentTrack()
            }
        }
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val result = SettableFuture.create<MediaSession.ConnectionResult>()
            val job = checkNotNull(playbackScope).launch {
                restoring?.join()
                val own = isOwnController(controller)
                val playerCommands = Player.Commands.Builder().addAllCommands()
                    .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                    .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                    .remove(Player.COMMAND_SET_MEDIA_ITEM)
                    .build()
                val connection = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                    .setAvailablePlayerCommands(playerCommands)
                if (own) {
                    connection.setAvailableSessionCommands(
                        MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(queueCommand).build(),
                    ).setSessionExtras(queueDetails())
                }
                result.set(connection.build())
            }
            job.invokeOnCompletion { error -> if (error != null) result.setException(error) }
            return result
        }

        override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
            updateIdleTimeout()
        }

        override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
            playbackScope?.launch { updateIdleTimeout() }
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (explicitlyStopping || !isOwnController(controller) || customCommand != queueCommand) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            }
            editingQueue = true
            val edit = try {
                QueueEdit.valueOf(args.getString(EXTRA_EDIT).orEmpty()).also { editQueue(it, args) }
            } catch (_: QueueLimitExceeded) {
                val extras = Bundle().apply { putBoolean(EXTRA_QUEUE_LIMIT, true) }
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE, extras))
            } catch (_: IllegalArgumentException) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
            } finally {
                editingQueue = false
            }
            observeHistory()
            if (edit != QueueEdit.JUMP) entries = null
            if (trackMoves?.readyToReplace() == true) remapQueueTracks(emptyMap())
            publishQueueDetails()
            updateIdleTimeout()
            saveQueue(forcePosition = edit in setOf(QueueEdit.PLAY, QueueEdit.JUMP, QueueEdit.PAUSE, QueueEdit.STOP))
            if (edit == QueueEdit.STOP) {
                val completion = args.getBinder(EXTRA_STOP_COMPLETION) as? QueueStop
                Handler(Looper.getMainLooper()).post {
                    stopPlaybackService()
                    completion?.completed?.complete(Unit)
                }
            }
            val extras = if (edit == QueueEdit.PAUSE) queueDetails() else Bundle.EMPTY
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, extras))
        }
    }
}
