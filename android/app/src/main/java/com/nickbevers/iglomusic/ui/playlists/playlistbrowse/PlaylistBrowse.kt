package com.nickbevers.iglomusic.ui.playlists.playlistbrowse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PlaylistSummary
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.albumgrid.fullWidthItems
import com.nickbevers.iglomusic.ui.library.browserow.BrowseRow
import com.nickbevers.iglomusic.ui.library.emptyMessage
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel
import com.nickbevers.iglomusic.ui.playlists.playlistconflictnotice.PlaylistConflictNotice

internal fun LazyGridScope.playlistBrowse(
    summaries: List<PlaylistSummary>,
    model: PlaylistViewModel,
    completePins: Set<Pair<PinKind, String>>,
    onOpen: (String) -> Unit,
) {
    fullWidth("playlist-new") {
        FilledTonalButton(onClick = { model.newPlaylist() }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.playlist_new))
        }
    }
    if (summaries.isEmpty()) emptyMessage(R.string.library_no_playlists)
    fullWidthItems(summaries, key = { "playlist:${it.playlist.localId}" }) { summary ->
        val playlist = summary.playlist
        Column {
            BrowseRow(
                playlist.name, summary.trackCount, downloaded = (PinKind.PLAYLIST to playlist.localId) in completePins,
            ) {
                if (playlist.deleted) model.conflict(playlist) else onOpen(playlist.localId)
            }
            playlist.conflict?.let { conflict ->
                PlaylistConflictNotice(conflict) { model.conflict(playlist) }
            }
        }
    }
}
