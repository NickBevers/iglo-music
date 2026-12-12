package com.nickbevers.iglomusic.ui.nowplaying.queuedrawer.queuerow

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.nowplaying.queuedrawer.QueueRowState
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun QueueRow(
    index: Int,
    row: QueueRowState,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    onJump: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    onPlaylistAdd: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val current = stringResource(R.string.local_now_playing)
    val unavailable = stringResource(R.string.local_track_unavailable)
    val more = stringResource(R.string.download_song_more, row.track.title)
    val moveUp = stringResource(R.string.local_queue_move_up)
    val moveDown = stringResource(R.string.local_queue_move_down)
    val playNext = stringResource(R.string.local_play_next)
    val remove = stringResource(R.string.local_queue_remove)
    val colors = LocalIgloColors.current
    val menuAction by rememberUpdatedState(onMenu)
    val actions = if (row.playable) {
        Modifier.combinedClickable(
            role = Role.Button, onClick = onJump, onLongClick = { onMenu(true) }, onLongClickLabel = more,
        )
    } else {
        Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { menuAction(true) }) }
    }
    Row(
        Modifier.fillMaxWidth().background(if (row.current) colors.raisedHover else colors.sheet)
            .padding(start = IgloSpacing.lg, end = IgloSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .then(actions)
                .semantics(mergeDescendants = true) {
                    customActions = listOfNotNull(
                        moveAction(moveUp, row.up, onMove),
                        moveAction(moveDown, row.down, onMove),
                        moveAction(playNext, row.playNext, onMove),
                        CustomAccessibilityAction(remove) {
                            onRemove()
                            true
                        },
                    )
                    if (row.current || !row.playable) {
                        stateDescription = listOfNotNull(
                            current.takeIf { row.current }, unavailable.takeUnless { row.playable },
                        ).joinToString(". ")
                    }
                }
                .alpha(if (row.playable) 1f else 0.72f)
                .heightIn(min = 60.dp).padding(vertical = IgloSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                if (row.current) {
                    Icon(
                        painterResource(R.drawable.ic_playback_playing), null,
                        Modifier.size(18.dp), tint = scheme.primary,
                    )
                } else {
                    Text((index + 1).toString(), style = MaterialTheme.typography.labelSmall)
                }
            }
            AlbumCover(covers, client, row.track.albumId.takeIf(String::isNotBlank), null, Modifier.size(40.dp), offline)
            Column(Modifier.weight(1f)) {
                Text(row.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(
                    row.track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                )
            }
            val seconds = (row.track.durationMs / 1000).coerceAtLeast(0)
            Text(
                stringResource(R.string.library_duration, seconds / 60, seconds % 60),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { onMenu(true) }) {
                Icon(painterResource(R.drawable.ic_download_more), more)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(false) }) {
                QueueMoveItem(R.string.local_queue_move_up, row.up, onMove)
                QueueMoveItem(R.string.local_queue_move_down, row.down, onMove)
                QueueMoveItem(R.string.local_play_next, row.playNext, onMove)
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.playlist_add_to)) },
                    onClick = onPlaylistAdd,
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.local_queue_remove), color = scheme.error) },
                    onClick = onRemove,
                )
            }
        }
    }
}

@Composable
private fun QueueMoveItem(@StringRes label: Int, target: Int?, onMove: (Int) -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        enabled = target != null,
        onClick = { if (target != null) onMove(target) },
    )
}


private fun moveAction(label: String, target: Int?, onMove: (Int) -> Unit): CustomAccessibilityAction? =
    target?.let {
        CustomAccessibilityAction(label) {
            onMove(it)
            true
        }
    }
