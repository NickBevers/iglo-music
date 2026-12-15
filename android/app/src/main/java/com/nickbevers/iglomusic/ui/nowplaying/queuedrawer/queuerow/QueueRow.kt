package com.nickbevers.iglomusic.ui.nowplaying.queuedrawer.queuerow

import com.nickbevers.iglomusic.ui.upload.uploadActions
import com.nickbevers.iglomusic.ui.upload.uploadFailure
import com.nickbevers.iglomusic.offline.phone.isPhoneId
import com.nickbevers.iglomusic.ui.phonemark.PhoneMark
import androidx.compose.material3.ripple
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.indication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.itemsheet.ItemSheet
import com.nickbevers.iglomusic.ui.itemsheet.itemLongPress
import com.nickbevers.iglomusic.ui.itemsheet.itemSubtitle
import com.nickbevers.iglomusic.ui.itemsheet.saveToPlaylistAction
import com.nickbevers.iglomusic.ui.itemsheet.songDetailActions
import com.nickbevers.iglomusic.ui.library.trackrow.trackCover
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
    downloaded: Boolean,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    onJump: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    onPlaylistAdd: () -> Unit,
    onOpenAlbum: (() -> Unit)?,
    onOpenArtist: (() -> Unit)?,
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
    // The press and focus highlight covers the whole row, the dots included.
    val interactions = remember { MutableInteractionSource() }
    val actions = if (row.playable) {
        Modifier.combinedClickable(
            interactionSource = interactions, indication = null,
            role = Role.Button, onClick = onJump, onLongClick = { onMenu(true) }, onLongClickLabel = more,
        )
    } else {
        Modifier.itemLongPress(more) { onMenu(true) }
    }
    Row(
        Modifier.fillMaxWidth().background(if (row.current) colors.raisedHover else colors.sheet)
            .indication(interactions, ripple())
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
            if (row.track.id.isPhoneId()) PhoneMark(row.track.id)
            val seconds = (row.track.durationMs / 1000).coerceAtLeast(0)
            Text(
                stringResource(R.string.library_duration, seconds / 60, seconds % 60),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = { onMenu(true) }) {
            Icon(painterResource(R.drawable.ic_more_vert), more, Modifier.size(20.dp))
        }
    }
    if (menuOpen) {
        val track = row.track
        ItemSheet(
            track.title, { onMenu(false) }, itemSubtitle(track.artist, track.album), downloaded,
            cover = trackCover(covers, client, track.albumId, offline, 56.dp),
            tiles = queueRowTiles(row, onMove, onPlaylistAdd) + uploadActions(listOf(row.track.id)),
            actions = uploadFailure(row.track.id) + songDetailActions(onOpenAlbum, onOpenArtist) + queueRowActions(row, onMove, onRemove),
        )
    }
}

internal fun queueRowTiles(row: QueueRowState, onMove: (Int) -> Unit, onSave: () -> Unit) = listOfNotNull(
    ItemAction(R.string.local_play_next, R.drawable.ic_item_play_next, run = row.playNext?.let { { onMove(it) } }),
    saveToPlaylistAction(onSave).takeUnless { row.track.id.isPhoneId() },
)

internal fun queueRowActions(row: QueueRowState, onMove: (Int) -> Unit, onRemove: () -> Unit) = listOf(
    ItemAction(R.string.local_queue_move_up, R.drawable.ic_item_move_up, run = row.up?.let { { onMove(it) } }),
    ItemAction(R.string.local_queue_move_down, R.drawable.ic_item_move_down, run = row.down?.let { { onMove(it) } }),
    ItemAction(R.string.local_queue_remove, R.drawable.ic_sheet_delete, destructive = true, run = onRemove),
)

private fun moveAction(label: String, target: Int?, onMove: (Int) -> Unit): CustomAccessibilityAction? =
    target?.let {
        CustomAccessibilityAction(label) {
            onMove(it)
            true
        }
    }
