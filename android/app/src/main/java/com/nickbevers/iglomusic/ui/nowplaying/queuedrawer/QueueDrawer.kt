package com.nickbevers.iglomusic.ui.nowplaying.queuedrawer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.nickbevers.iglomusic.ui.hiddenlayer.hiddenLayer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val previewHandleHeight = 24.dp
private val queueHandleHeight = 48.dp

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
    queueFocus: FocusRequester,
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
    val previewFocus = remember { FocusRequester() }

    BackHandler(enabled = active, onBack = close)
    LaunchedEffect(active, queue.currentIndex) {
        if (!active) list.requestScrollToItem(queue.currentIndex.coerceAtLeast(0))
    }

    val colors = LocalIgloColors.current
    val bottomInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
    BoxWithConstraints(modifier.clipToBounds()) {
        val density = LocalDensity.current
        val bottomInset = bottomInsets.getBottom(density)
        val travel = (with(density) { maxHeight.toPx() } - bottomInset - cardHeight).coerceAtLeast(1f)
        val sheetWidth = Modifier.graphicsLayer {
            val inset = IgloSpacing.pageMargin.toPx() * queueWidthInsetFraction(drawer.position)
            scaleX = 1f - 2f * inset / size.width.coerceAtLeast(1f)
        }

        // Clip the moving sheet to the screen. Its bottom stays behind the navigation bar.
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { translationY = drawer.position * travel }
                .drawWithCache {
                    val margin = IgloSpacing.pageMargin.toPx()
                    val radius = CornerRadius(IgloRadii.xl.toPx())
                    val handleSize = Size(36.dp.toPx(), 4.dp.toPx())
                    val previewHeight = previewHandleHeight.toPx()
                    val queueHeight = queueHandleHeight.toPx()
                    val path = Path()
                    onDrawWithContent {
                        val position = drawer.position
                        val inset = margin * queueWidthInsetFraction(position)
                        val previewAlpha = queuePreviewAlpha(position)
                        path.rewind()
                        path.addRoundRect(
                            RoundRect(
                                rect = Rect(inset, previewHeight * previewAlpha, size.width - inset, size.height),
                                topLeft = radius,
                                topRight = radius,
                            ),
                        )
                        clipPath(path) {
                            drawRect(colors.sheet)
                            clipRect(bottom = size.height - bottomInset - position * travel) {
                                this@onDrawWithContent.drawContent()
                            }
                        }
                        val handleCenter = (queueHeight + (previewHeight - queueHeight) * previewAlpha) / 2f
                        drawRoundRect(
                            colors.outline,
                            topLeft = Offset((size.width - handleSize.width) / 2f, handleCenter - handleSize.height / 2f),
                            size = handleSize,
                            cornerRadius = CornerRadius(handleSize.height / 2f),
                        )
                    }
                }
                .semantics { if (expanded) paneTitle = title },
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                Column(
                    Modifier.fillMaxSize().windowInsetsPadding(bottomInsets),
                ) {
                    Box(Modifier.fillMaxWidth().verticalSurfaceDrag(drawer, travel, onSettled)) {
                        Column(
                            sheetWidth.graphicsLayer { alpha = queueContentAlpha(drawer.position) }
                                .hiddenLayer(!expanded, previewFocus),
                        ) {
                            Box(
                                Modifier.fillMaxWidth().height(queueHandleHeight)
                                    .clickable(
                                        enabled = expanded,
                                        role = Role.Button,
                                        onClickLabel = collapseLabel,
                                        onClick = close,
                                    )
                                    .semantics { contentDescription = collapseLabel },
                            )
                            QueueHeader(title, queue.tracks.size, expanded, clear::open, close)
                        }
                        UpNext(
                            next, covers, client, offline,
                            Modifier.padding(horizontal = IgloSpacing.pageMargin)
                                .onSizeChanged { onCardHeight(it.height) }
                                .graphicsLayer { alpha = queuePreviewAlpha(drawer.position) }
                                .focusRequester(previewFocus)
                                .then(
                                    if (active) Modifier.hiddenLayer(true, queueFocus) else Modifier
                                        .clickable(role = Role.Button, onClick = open)
                                        .semantics {
                                            customActions = listOf(CustomAccessibilityAction(expandLabel) {
                                                open()
                                                true
                                            })
                                        },
                                )
                                .padding(top = previewHandleHeight),
                        )
                    }
                    val queueContent = sheetWidth.hiddenLayer(!expanded, previewFocus)
                    if (queue.tracks.isEmpty()) {
                        Text(
                            stringResource(R.string.local_queue_empty),
                            queueContent.padding(IgloSpacing.lg),
                        )
                    } else {
                        LazyColumn(
                            Modifier.fillMaxWidth().weight(1f)
                                .dragOnPull(drawer, travel, onSettled)
                                .then(queueContent)
                                .focusRequester(queueFocus),
                            state = list,
                            contentPadding = PaddingValues(bottom = IgloSpacing.sm),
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
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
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
