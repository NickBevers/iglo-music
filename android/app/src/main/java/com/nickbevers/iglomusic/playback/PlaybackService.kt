package com.nickbevers.iglomusic.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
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
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val shuffleCommand = SessionCommand("iglo.setShuffle", Bundle.EMPTY)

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

    private var pausedQueue: PausedQueue? = null

    private data class PausedQueue(
        val items: List<MediaItem>,
        val index: Int,
        val positionMs: Long,
        val repeatMode: Int,
    )

    private fun createSession(): MediaSession {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        playbackScope = scope
        val app = application as IgloMusicApplication
        val resolver = TrackSourceResolver(app.offlineRepository::downloadedFile, app.streamingAccess::streamEndpoint)
        val mediaSources = DefaultMediaSourceFactory(
            DataSource.Factory { TrackDataSource(resolver) },
            DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true),
        ).setLoadErrorHandlingPolicy(PlaybackLoadPolicy())
        val player = ExoPlayer.Builder(this, mediaSources)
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
        pausedQueue?.let {
            player.setMediaItems(it.items, it.index, it.positionMs)
            player.repeatMode = it.repeatMode
        }
        pausedQueue = null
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

            override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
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
            .setBitmapLoader(CacheBitmapLoader(PlaybackArtwork(scope, app.offlineRepository, app.streamingAccess)))
            .setCallback(SessionCallback())
            .build()
        session = active
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (session !== active) return
                if (player.isPlaying) failedSlots.clear()
                updateIdleTimeout()
            }

            override fun onPlayerError(error: PlaybackException) {
                scope.launch {
                    if (session === active && player.playerError === error) skipFailedTrack()
                }
            }
        })
        updateIdleTimeout()
        return active
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        if (!isOwnController(controllerInfo) && !controllerInfo.isTrusted) return null
        return session ?: createSession()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (hasPlaybackIntent() && isPlaybackOngoing) return
        stopPlaybackService()
    }

    override fun onDestroy() {
        releasePlayback()
        super.onDestroy()
    }

    private fun hasPlaybackIntent(): Boolean =
        session != null && player.playWhenReady &&
            (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY)

    private fun updateIdleTimeout() {
        if (hasPlaybackIntent()) {
            idleTimeout?.cancel()
            idleTimeout = null
        } else if (idleTimeout == null && session != null) {
            // Keep the queue available for a short break, then free the player and notification.
            idleTimeout = playbackScope?.launch {
                delay(DEFAULT_FOREGROUND_SERVICE_TIMEOUT_MS)
                if (hasPlaybackIntent()) return@launch
                if (player.mediaItemCount > 0) {
                    pausedQueue = PausedQueue(
                        List(player.mediaItemCount, player::getMediaItemAt),
                        player.currentMediaItemIndex,
                        player.currentPosition,
                        player.repeatMode,
                    )
                }
                stopPlaybackService()
            }
        }
    }

    private fun stopPlaybackService() {
        val active = session
        pauseAllPlayersAndStopSelf()
        if (active != null && active in sessions) removeSession(active)
        releasePlayback()
    }

    private fun releasePlayback() {
        val active = session ?: return
        session = null
        idleTimeout = null
        playbackScope?.cancel()
        playbackScope = null
        active.release()
        activePlayer?.release()
        activePlayer = null
    }

    private fun previousTrack() {
        if (player.mediaItemCount == 0) return
        playAt(previousIndex(player.currentMediaItemIndex, player.currentPosition))
    }

    private fun nextTrack() {
        if (player.mediaItemCount == 0) return
        val next = nextIndex(player.currentMediaItemIndex, player.mediaItemCount, player.repeatMode == Player.REPEAT_MODE_ALL)
        if (next == null) stopAtCurrentTrack() else playAt(next)
    }

    private fun playAt(index: Int) {
        player.seekToDefaultPosition(index)
        player.prepare()
        player.play()
    }

    private fun stopAtCurrentTrack() {
        player.pause()
        player.stop()
        player.seekToDefaultPosition()
    }

    private fun skipFailedTrack() {
        val slot = player.currentMediaItem?.queueSlot() ?: return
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
        publishQueueDetails()
    }

    private fun queueDetails(): Bundle = Bundle().apply {
        putBoolean(EXTRA_SHUFFLE, order.shuffled)
        putIntArray(EXTRA_SKIPPED, skippedSlots.toIntArray())
    }

    private fun publishQueueDetails() {
        val active = session ?: return
        for (controller in active.connectedControllers.filter(::isOwnController)) {
            active.setSessionExtras(controller, queueDetails())
        }
    }

    private fun isOwnController(controller: MediaSession.ControllerInfo): Boolean =
        controller.uid == applicationInfo.uid

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val own = isOwnController(controller)
            val playerCommands = Player.Commands.Builder().addAllCommands()
                .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                .removeIf(Player.COMMAND_CHANGE_MEDIA_ITEMS, !own)
                .removeIf(Player.COMMAND_SET_MEDIA_ITEM, !own)
                .build()
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailablePlayerCommands(playerCommands)
            if (own) {
                result.setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(shuffleCommand).build(),
                ).setSessionExtras(queueDetails())
            }
            return Futures.immediateFuture(result.build())
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if (!isOwnController(controller)) return Futures.immediateFailedFuture(SecurityException())
            val start = if (mediaItems.isEmpty()) 0 else startIndex.coerceIn(mediaItems.indices)
            val shuffle = mediaItems.firstOrNull()?.mediaMetadata?.extras?.getBoolean(EXTRA_SHUFFLE) ?: false
            val slots = order.newOrder(mediaItems.size, start, shuffle)
            val items = try {
                slots.map { slot -> mediaItems[slot].playbackTrack().mediaItem(slot) }
            } catch (_: IllegalArgumentException) {
                return Futures.immediateFailedFuture(IllegalArgumentException("Invalid playback track."))
            }
            order.startQueue(shuffle)
            failedSlots.clear()
            skippedSlots.clear()
            publishQueueDetails()
            val selected = if (items.isEmpty()) C.INDEX_UNSET else slots.indexOf(start)
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items, selected, startPositionMs))
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (!isOwnController(controller) || customCommand != shuffleCommand) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            }
            shuffle(args.getBoolean(EXTRA_SHUFFLE))
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }
}
