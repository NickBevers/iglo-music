package com.nickbevers.iglomusic.ui.nowplaying

import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.nowplaying.queuedrawer.QueueDrawer
import com.nickbevers.iglomusic.ui.nowplaying.seekbar.PlaybackSeekBar
import com.nickbevers.iglomusic.ui.nowplaying.upnext.UpNext
import com.nickbevers.iglomusic.ui.output.outputbutton.OutputButton
import com.nickbevers.iglomusic.ui.output.volumekeys.BindPiVolumeKeys
import com.nickbevers.iglomusic.ui.playback.PlaybackUiState
import com.nickbevers.iglomusic.ui.playback.PlaybackViewModel
import com.nickbevers.iglomusic.ui.playback.playbackSwipe
import com.nickbevers.iglomusic.ui.playbackbutton.PlaybackButton
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun NowPlaying(
    state: PlaybackUiState,
    model: PlaybackViewModel,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
    snackbar: SnackbarHostState,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    remote: Boolean,
    onOutput: () -> Unit,
    onCollapse: () -> Unit,
    onDetail: (DetailKind, String) -> Unit,
) {
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    Dialog(
        onDismissRequest = onCollapse,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BindPiVolumeKeys()
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
        SideEffect { window?.setPlaybackBars(light) }
        val controller = model.controller
        val scheme = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize().background(scheme.background).safeDrawingPadding()) {
            Column(Modifier.fillMaxSize()) {
                val track = state.track
                Column(Modifier.fillMaxWidth().weight(1f)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = IgloSpacing.md)
                            .playbackSwipe(horizontal = false) { down -> if (down) onCollapse() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
                    ) {
                        PlaybackButton(
                            R.drawable.ic_playback_collapse,
                            stringResource(R.string.local_close_player),
                            onCollapse,
                        )
                        Text(
                            stringResource(R.string.local_now_playing),
                            modifier = Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        OutputButton(remote, onOutput)
                    }
                    if (track == null) {
                        Text(
                            stringResource(R.string.local_no_selected_track),
                            Modifier.padding(IgloSpacing.pageMargin),
                        )
                    } else {
                        val scroll = rememberScrollState()
                        Column(
                            Modifier.fillMaxWidth().weight(1f).clipToBounds()
                                .collapseOnPull(onCollapse)
                                .verticalScroll(scroll)
                                .padding(horizontal = IgloSpacing.pageMargin, vertical = IgloSpacing.lg),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(IgloSpacing.lg),
                        ) {
                            AlbumCover(
                                covers,
                                client,
                                track.albumId.takeIf(String::isNotBlank),
                                stringResource(R.string.local_artwork, track.album.ifBlank { track.title }),
                                Modifier.widthIn(max = 360.dp).fillMaxWidth()
                                    .playbackSwipe(horizontal = true) { right ->
                                        if (right && state.canGoBackOnCover) controller.previousTrack()
                                        if (!right && state.canNext) controller.next()
                                    },
                                offline,
                            )
                            Column(
                                Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
                            ) {
                                Text(
                                    track.title,
                                    Modifier.semantics { heading() },
                                    style = MaterialTheme.typography.headlineMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (track.artist.isNotBlank()) {
                                    Text(
                                        track.artist,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (track.album.isNotBlank()) {
                                    val albumLink = if (track.albumId.isBlank()) Modifier else Modifier.clickable(
                                        onClickLabel = stringResource(R.string.local_open_album),
                                        role = Role.Button,
                                        onClick = { onDetail(DetailKind.ALBUM, track.albumId) },
                                    )
                                    Box(albumLink.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                                        Text(
                                            track.album,
                                            color = if (track.albumId.isBlank()) scheme.onSurfaceVariant else scheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (track != null) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = IgloSpacing.pageMargin),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // The seek bar stays outside the scrolling area, so the
                        // times show even when the cover fills the screen.
                        Box(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                            PlaybackSeekBar(state, controller::seekTo)
                        }
                        Row(
                            Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            PlaybackButton(
                                R.drawable.ic_playback_shuffle,
                                stringResource(if (state.shuffle) R.string.local_shuffle_on else R.string.local_shuffle_off),
                                { controller.setShuffle(!state.shuffle) },
                                filled = state.shuffle,
                            )
                            PlaybackButton(
                                R.drawable.ic_playback_previous,
                                stringResource(R.string.local_previous),
                                controller::previous,
                                enabled = state.canPrevious,
                            )
                            PlaybackButton(
                                if (state.showPause) R.drawable.ic_playback_pause else R.drawable.ic_playback_play,
                                stringResource(if (state.showPause) R.string.local_pause else R.string.local_play),
                                controller::playPause,
                                enabled = state.canToggle,
                                filled = true,
                                size = 60.dp,
                            )
                            PlaybackButton(
                                R.drawable.ic_playback_next,
                                stringResource(R.string.local_next),
                                controller::next,
                                enabled = state.canNext,
                            )
                            val repeatLabel = when (state.repeat) {
                                PlaybackRepeat.OFF -> R.string.local_repeat_off
                                PlaybackRepeat.ALL -> R.string.local_repeat_all
                                PlaybackRepeat.ONE -> R.string.local_repeat_one
                            }
                            PlaybackButton(
                                if (state.repeat == PlaybackRepeat.ONE) R.drawable.ic_playback_repeat_one
                                else R.drawable.ic_playback_repeat,
                                stringResource(repeatLabel),
                                { model.cycleRepeat(state.repeat) },
                                filled = state.repeat != PlaybackRepeat.OFF,
                            )
                        }
                    }
                    UpNext(state.next, covers, client, offline) { queueOpen = true }
                }
            }
            if (!queueOpen) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
        if (queueOpen) {
            QueueDrawer(controller, covers, client, offline, snackbar, onPlaylistAdd, onDetail) { queueOpen = false }
        }
    }
}

private fun Window.setPlaybackBars(light: Boolean) {
    WindowCompat.getInsetsController(this, decorView).apply {
        isAppearanceLightStatusBars = light
        isAppearanceLightNavigationBars = light
    }
}

@Composable
private fun Modifier.collapseOnPull(onCollapse: () -> Unit): Modifier {
    val collapse by rememberUpdatedState(onCollapse)
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }
    val connection = remember(threshold) {
        object : NestedScrollConnection {
            private var pull = 0f

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y <= 0f) {
                    pull = 0f
                    return Offset.Zero
                }
                pull += available.y
                if (pull >= threshold) {
                    pull = 0f
                    collapse()
                }
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                pull = 0f
                return Velocity.Zero
            }
        }
    }
    return nestedScroll(connection)
}
