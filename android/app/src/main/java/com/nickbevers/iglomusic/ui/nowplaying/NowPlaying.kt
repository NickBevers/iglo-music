package com.nickbevers.iglomusic.ui.nowplaying

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.focus.focusProperties
import com.nickbevers.iglomusic.ui.hiddenlayer.hiddenLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.nickbevers.iglomusic.ui.output.outputbutton.OutputButton
import com.nickbevers.iglomusic.ui.playback.PlaybackUiState
import com.nickbevers.iglomusic.ui.playback.PlaybackViewModel
import com.nickbevers.iglomusic.ui.playback.playbackSwipe
import com.nickbevers.iglomusic.ui.playbackbutton.PlaybackButton
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.verticaldrag.VerticalDragState
import com.nickbevers.iglomusic.ui.verticaldrag.dragOnPull
import com.nickbevers.iglomusic.ui.verticaldrag.rememberVerticalDragState
import com.nickbevers.iglomusic.ui.verticaldrag.verticalSurfaceDrag
import kotlinx.coroutines.awaitCancellation

private val queueAnchors = listOf(0f, 1f)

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
    player: VerticalDragState,
    travelPx: Float,
    onPlayerSettled: (Float) -> Unit,
    onCollapse: () -> Unit,
    onDetail: (DetailKind, String) -> Unit,
    focus: FocusRequester,
) {
    val queueFocus = remember { FocusRequester() }
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    val drawer = rememberVerticalDragState(if (queueOpen) 0f else 1f, queueAnchors)
    val queueActive = drawer.moving || drawer.settledAnchor == 0f
    var cardHeight by remember { mutableIntStateOf(0) }
    val track = state.track
    BackHandler(onBack = onCollapse)
    val title = stringResource(R.string.local_now_playing)
    val controller = model.controller
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize()
            .focusRequester(focus)
            .focusGroup()
            .graphicsLayer { translationY = player.position * travelPx }
            .semantics { if (player.settledAnchor == 0f) paneTitle = title }
            .pointerInput(Unit) { awaitCancellation() }
            .background(scheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                .hiddenLayer(queueActive, queueFocus),
        ) {
            Column(Modifier.fillMaxWidth().weight(1f)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = IgloSpacing.md)
                        .verticalSurfaceDrag(player, travelPx, onPlayerSettled),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
                ) {
                    PlaybackButton(
                        R.drawable.ic_playback_collapse,
                        stringResource(R.string.local_close_player),
                        onCollapse,
                    )
                    Text(
                        title,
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
                            .dragOnPull(player, travelPx, onPlayerSettled)
                            .verticalScroll(scroll)
                            .padding(horizontal = IgloSpacing.pageMargin, vertical = IgloSpacing.xs),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm, Alignment.Bottom),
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
                        Row(
                            Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier.weight(3f),
                                verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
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
                            }
                            if (track.album.isNotBlank()) {
                                val albumLink = if (track.albumId.isBlank()) Modifier else Modifier.clickable(
                                    onClickLabel = stringResource(R.string.local_open_album),
                                    role = Role.Button,
                                    onClick = { onDetail(DetailKind.ALBUM, track.albumId) },
                                ).heightIn(min = 48.dp)
                                Box(Modifier.weight(2f).then(albumLink), contentAlignment = Alignment.CenterEnd) {
                                    Text(
                                        track.album,
                                        color = if (track.albumId.isBlank()) scheme.onSurfaceVariant else scheme.primary,
                                        textAlign = TextAlign.End,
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
                Spacer(Modifier.height(with(LocalDensity.current) { cardHeight.toDp() }))
            }
        }
        if (queueActive) {
            Box(
                Modifier.matchParentSize()
                    .drawBehind { drawRect(scheme.scrim, alpha = 0.32f * (1f - drawer.position)) }
                    // A tap outside closes the queue. The keyboard uses Close queue or Back instead.
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = null, indication = null) {
                        drawer.animateTo(1f) { queueOpen = false }
                    }
                    .clearAndSetSemantics { hideFromAccessibility() },
            )
        }
        if (track != null || queueActive) {
            QueueDrawer(
                drawer, state.next, controller, covers, client, offline, onPlaylistAdd, onDetail,
                cardHeight = cardHeight,
                onCardHeight = { cardHeight = it },
                onSettled = { queueOpen = it == 0f },
                queueFocus = queueFocus,
                modifier = Modifier.matchParentSize(),
            )
        }
        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
        )
    }
}
