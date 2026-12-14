package com.nickbevers.iglomusic.ui.playlists.playlisttrackrow

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.offline.db.PlaylistEntryEntity
import com.nickbevers.iglomusic.offline.playlists.playbackTrack
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.detail.detailAction
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.TrackDownloadMenu
import com.nickbevers.iglomusic.ui.library.trackrow.TrackRow
import com.nickbevers.iglomusic.ui.library.trackrow.trackCover
import com.nickbevers.iglomusic.ui.playback.PlaybackList
import com.nickbevers.iglomusic.ui.playback.TrackPlayback
import com.nickbevers.iglomusic.ui.playlists.PlaylistMoves
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel

@Composable
internal fun PlaylistTrackRow(
    entry: PlaylistEntryEntity,
    count: Int,
    playback: PlaybackList,
    downloads: DownloadsViewModel,
    covers: CoverLoader,
    client: LibraryClient?,
    trackDownloads: TrackDownloads?,
    model: PlaylistViewModel,
    editable: Boolean,
    onMove: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onDetail: (DetailKind, String) -> Unit,
) {
    val index = entry.position
    val menu = remember(entry) { mutableStateOf(false) }
    val track = entry.playbackTrack()
    val moves = PlaylistMoves.at(index, count)
    val moveUp = stringResource(R.string.local_queue_move_up)
    val moveDown = stringResource(R.string.local_queue_move_down)
    val remove = stringResource(R.string.playlist_remove_track)
    val actions = if (editable) buildList {
        if (moves.up != null) add(playlistAction(moveUp) { onMove(false) })
        if (moves.down != null) add(playlistAction(moveDown) { onMove(true) })
        add(playlistAction(remove, onRemove))
    } else emptyList()
    val play = if (entry.unavailable) TrackPlayback(false, R.string.playlist_not_in_library, null)
        else playback.row(index)
    TrackRow(
        title = entry.title,
        artist = entry.artist,
        album = entry.album.takeIf { it.isNotBlank() },
        duration = entry.durationSec,
        downloaded = track != null && trackDownloads?.downloadedIds?.contains(track.id) == true,
        number = index + 1,
        first = index == 0,
        last = index == count - 1,
        playback = play,
        cover = trackCover(covers, client, entry.albumId, downloads.repository),
        status = if (entry.unavailable) {
            {
                Text(
                    stringResource(R.string.playlist_not_in_library),
                    modifier = Modifier.clearAndSetSemantics {},
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        } else null,
        onOpenMenu = { menu.value = true },
        accessibilityActions = actions,
    ) {
        TrackDownloadMenu(
            entry.trackId, entry.title, entry.artist, entry.album, downloads, trackDownloads,
            menuState = menu,
            showButton = false,
            cover = trackCover(covers, client, entry.albumId, downloads.repository, 56.dp),
            onQueueAdd = if (track != null) ({ next -> playback.add(next, index) }) else null,
            onPlaylistAdd = track?.let { { model.add(it) } },
            showDownloadActions = track != null,
            onOpenAlbum = detailAction(onDetail, DetailKind.ALBUM, entry.albumId),
            onOpenArtist = detailAction(onDetail, DetailKind.ARTIST, track?.artistId),
            extraItems = playlistTrackActions(editable, moves, onMove, onRemove),
        )
    }
}

private fun playlistAction(label: String, run: () -> Unit) = CustomAccessibilityAction(label) {
    run()
    true
}

internal fun playlistTrackActions(
    editable: Boolean,
    moves: PlaylistMoves,
    onMove: (Boolean) -> Unit,
    onRemove: () -> Unit,
): List<ItemAction> {
    if (!editable) return emptyList()
    return listOf(
        ItemAction(R.string.local_queue_move_up, R.drawable.ic_item_move_up, run = moves.up?.let { { onMove(false) } }),
        ItemAction(R.string.local_queue_move_down, R.drawable.ic_item_move_down, run = moves.down?.let { { onMove(true) } }),
        ItemAction(R.string.playlist_remove_track, R.drawable.ic_sheet_delete, destructive = true, run = onRemove),
    )
}
