package com.nickbevers.iglomusic.ui.nowplaying.queuedrawer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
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
import com.nickbevers.iglomusic.ui.nowplaying.upnext.UpNext
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors
import com.nickbevers.iglomusic.ui.verticaldrag.VerticalDragState
import com.nickbevers.iglomusic.ui.verticaldrag.dragOnPull
import com.nickbevers.iglomusic.ui.verticaldrag.verticalSurfaceDrag
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun QueueDrawer(
    drawer: VerticalDragState,
    next: PlaybackTrack?,
    controller: PlaybackController,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    onDetail: (DetailKind, String) -> Unit,
    cardHeight: Int,
    onCardHeight: (Int) -> Unit,
    onSettled: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val queueFlow = remember(controller) { controller.state.map(QueueDrawerState::from).distinctUntilChanged() }
    val initial = remember(controller) { QueueDrawerState.from(controller.state.value) }
    val queue by queueFlow.collectAsStateWithLifecycle(initial)
    val downloadedIds by offline.downloadedTrackIds.collectAsStateWithLifecycle(emptySet())
    val unavailable by controller.unavailableQueueIds.collectAsStateWithLifecycle(emptySet())
    val list = rememberLazyListState(initial.currentIndex.coerceAtLeast(0))
    var menu by remember { mutableStateOf<Int?>(null) }
    val clear = rememberConfirmationSheetState()
    val expanded = drawer.settledAnchor == 0f
    val active = expanded || drawer.moving
    val open = { drawer.animateTo(0f, onSettled = onSettled) }
    val close = { drawer.animateTo(1f, onSettled = onSettled) }
    val title = stringResource(R.string.local_queue)
    val expandLabel = stringResource(R.string.local_queue_expand)
    val collapseLabel = stringResource(R.string.local_queue_collapse)
    val hidden = Modifier.clearAndSetSemantics { hideFromAccessibility() }

    BackHandler(enabled = active, onBack = close)
    LaunchedEffect(active, queue.currentIndex) {
        if (!active) list.requestScrollToItem(queue.currentIndex.coerceAtLeast(0))
    }

    BoxWithConstraints(
        modifier.padding(start = IgloSpacing.pageMargin, end = IgloSpacing.pageMargin, bottom = IgloSpacing.sm)
            .clip(MaterialTheme.shapes.large),
    ) {
        val travel = with(LocalDensity.current) { (maxHeight.toPx() - cardHeight).coerceAtLeast(1f) }
        // The clipped viewport stays fixed while the full queue moves beneath it.
        Surface(
            Modifier.fillMaxSize()
                .graphicsLayer { translationY = drawer.position * travel }
                .semantics { if (expanded) paneTitle = title },
            shape = MaterialTheme.shapes.large,
            color = LocalIgloColors.current.sheet,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column {
                Box(Modifier.fillMaxWidth().verticalSurfaceDrag(drawer, travel, onSettled)) {
                    UpNext(
                        next, covers, client, offline,
                        Modifier.onSizeChanged { onCardHeight(it.height) }
                            .zIndex(if (expanded) 0f else 1f)
                            .graphicsLayer { alpha = drawer.position }
                            .then(
                                if (expanded) hidden else Modifier.semantics {
                                    customActions = listOf(CustomAccessibilityAction(expandLabel) {
                                        open()
                                        true
                                    })
                                },
                            )
                            .clickable(enabled = !expanded, role = Role.Button, onClick = open),
                    )
                    QueueHeader(
                        title = title,
                        count = queue.tracks.size,
                        expanded = expanded,
                        collapseLabel = collapseLabel,
                        onClear = clear::open,
                        onClose = close,
                        modifier = Modifier.graphicsLayer { alpha = 1f - drawer.position }
                            .then(if (expanded) Modifier else hidden),
                    )
                }
                if (queue.tracks.isEmpty()) {
                    Text(
                        stringResource(R.string.local_queue_empty),
                        Modifier.padding(IgloSpacing.lg).then(if (expanded) Modifier else hidden),
                    )
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f)
                            .dragOnPull(drawer, travel, onSettled)
                            .then(if (expanded) Modifier else hidden),
                        state = list,
                        contentPadding = PaddingValues(top = IgloSpacing.sm, bottom = IgloSpacing.md),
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

@Composable
private fun QueueHeader(
    title: String,
    count: Int,
    expanded: Boolean,
    collapseLabel: String,
    onClear: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().height(48.dp)
                .clickable(enabled = expanded, role = Role.Button, onClickLabel = collapseLabel, onClick = onClose)
                .semantics {
                    contentDescription = collapseLabel
                    customActions = listOf(CustomAccessibilityAction(collapseLabel) {
                        onClose()
                        true
                    })
                },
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
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Text(
                    pluralStringResource(R.plurals.local_queue_count, count, count),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onClear, enabled = expanded && count != 0) {
                Text(stringResource(R.string.local_queue_clear))
            }
            TextButton(onClick = onClose, enabled = expanded) {
                Text(stringResource(R.string.local_queue_close))
            }
        }
    }
}
