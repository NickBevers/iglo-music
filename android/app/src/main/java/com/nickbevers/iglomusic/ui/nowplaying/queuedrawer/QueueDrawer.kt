package com.nickbevers.iglomusic.ui.nowplaying.queuedrawer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheet
import com.nickbevers.iglomusic.ui.confirmationsheet.rememberConfirmationSheetState
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.detail.detailAction
import com.nickbevers.iglomusic.ui.nowplaying.queuedrawer.queuerow.QueueRow
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val PARTIAL_HEIGHT = 0.55f

@Composable
internal fun QueueDrawer(
    controller: PlaybackController,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
    snackbar: SnackbarHostState,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    onDetail: (DetailKind, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val queueFlow = remember(controller) { controller.state.map(QueueDrawerState::from).distinctUntilChanged() }
    val initial = remember(controller) { QueueDrawerState.from(controller.state.value) }
    val queue by queueFlow.collectAsStateWithLifecycle(initial)
    val downloadedIds by offline.downloadedTrackIds.collectAsStateWithLifecycle(emptySet())
    val unavailable by controller.unavailableQueueIds.collectAsStateWithLifecycle(emptySet())
    val list = rememberLazyListState(initial.currentIndex.coerceAtLeast(0))
    var menu by remember { mutableStateOf<Int?>(null) }
    val clear = rememberConfirmationSheetState()
    var expanded by rememberSaveable { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
            val maxPx = with(LocalDensity.current) { maxHeight.toPx().coerceAtLeast(1f) }
            val threshold = with(LocalDensity.current) { 40.dp.toPx() }
            val fling = with(LocalDensity.current) { 400.dp.toPx() }
            var dragging by remember { mutableStateOf(false) }
            var distance by remember { mutableFloatStateOf(0f) }
            val anchor = if (expanded) 1f else PARTIAL_HEIGHT
            val drag = rememberDraggableState { delta ->
                distance = (distance + delta).coerceIn((anchor - 1f) * maxPx, anchor * maxPx)
            }
            val fraction by animateFloatAsState(
                if (dragging) (anchor - distance / maxPx).coerceIn(0f, 1f) else anchor,
                animationSpec = if (dragging) snap() else tween(180),
                label = "Queue height",
            )
            val height = maxHeight * fraction
            val toggle = stringResource(if (expanded) R.string.local_queue_collapse else R.string.local_queue_expand)
            val outside = stringResource(R.string.local_queue_close)
            Box(
                Modifier.fillMaxSize().clickable(
                    interactionSource = null, indication = null, role = Role.Button, onClick = onDismiss,
                ).semantics { contentDescription = outside },
            )
            Surface(
                Modifier.fillMaxWidth().height(height),
                shape = RoundedCornerShape(topStart = IgloRadii.xxl, topEnd = IgloRadii.xxl),
                color = LocalIgloColors.current.sheet,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Column {
                    Box(
                        Modifier.fillMaxWidth().height(48.dp)
                            .draggable(
                                drag, Orientation.Vertical,
                                onDragStarted = { distance = 0f; dragging = true },
                                onDragStopped = { velocity ->
                                    when {
                                        distance >= threshold || velocity >= fling -> {
                                            if (expanded && distance < maxPx * (1f - PARTIAL_HEIGHT / 2f)) expanded = false
                                            else onDismiss()
                                        }
                                        distance <= -threshold || velocity <= -fling -> expanded = true
                                    }
                                    dragging = false
                                },
                            )
                            .clickable(role = Role.Button) { expanded = !expanded }
                            .semantics { contentDescription = toggle },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(36.dp, 4.dp).clip(IgloRadii.full).background(LocalIgloColors.current.outline))
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = IgloSpacing.lg),
                        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.local_queue),
                                Modifier.semantics { heading() },
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                pluralStringResource(R.plurals.local_queue_count, queue.tracks.size, queue.tracks.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = clear::open, enabled = queue.tracks.isNotEmpty()) {
                            Text(stringResource(R.string.local_queue_clear))
                        }
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.local_queue_close)) }
                    }
                    if (queue.tracks.isEmpty()) {
                        Text(stringResource(R.string.local_queue_empty), Modifier.padding(IgloSpacing.lg))
                    } else {
                        LazyColumn(
                            Modifier.fillMaxWidth().weight(1f),
                            state = list,
                            contentPadding = PaddingValues(
                                top = IgloSpacing.sm,
                                bottom = IgloSpacing.md,
                            ),
                        ) {
                            itemsIndexed(queue.tracks, key = { index, _ -> queue.slots[index] }) { index, track ->
                                val slot = queue.slots[index]
                                QueueRow(
                                    index, queue.row(index, unavailable), covers, client, offline,
                                    downloaded = track.id in downloadedIds,
                                    menuOpen = menu == slot,
                                    onOpenAlbum = detailAction(onDetail, DetailKind.ALBUM, track.albumId),
                                    onOpenArtist = detailAction(onDetail, DetailKind.ARTIST, track.artistId),
                                    onMenu = { open -> menu = slot.takeIf { open } },
                                    onJump = { controller.jumpTo(index) },
                                    onMove = { target ->
                                        menu = null
                                        controller.move(index, target)
                                    },
                                    onRemove = {
                                        menu = null
                                        controller.removeAt(index)
                                    },
                                    onPlaylistAdd = {
                                        menu = null
                                        onPlaylistAdd(track)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            SnackbarHost(snackbar)
        }
        if (clear.visible) {
            ConfirmationSheet(
                title = R.string.local_queue_clear_title,
                message = stringResource(R.string.local_queue_clear_body),
                label = R.string.local_queue_clear,
                description = stringResource(R.string.sheet_queue_clear_description),
                onDismiss = clear::dismiss,
                onConfirm = { clear.confirm(controller::clear) },
            )
        }
    }
}
