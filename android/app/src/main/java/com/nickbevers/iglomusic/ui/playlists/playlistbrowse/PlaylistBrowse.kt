package com.nickbevers.iglomusic.ui.playlists.playlistbrowse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.grid.LazyGridScope
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PlaylistSummary
import com.nickbevers.iglomusic.ui.albumgrid.fullWidthItems
import com.nickbevers.iglomusic.ui.library.browserow.BrowseRow
import com.nickbevers.iglomusic.ui.library.emptyMessage
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel
import com.nickbevers.iglomusic.ui.playlists.playlistconflictnotice.PlaylistConflictNotice

internal fun LazyGridScope.playlistBrowse(
    summaries: List<PlaylistSummary>,
    model: PlaylistViewModel,
    onOpen: (String) -> Unit,
) {
    if (summaries.isEmpty()) emptyMessage(R.string.library_no_playlists)
    fullWidthItems(summaries, key = { "playlist:${it.playlist.localId}" }) { summary ->
        val playlist = summary.playlist
        Column {
            BrowseRow(playlist.name, summary.trackCount) {
                if (playlist.deleted) model.conflict(playlist) else onOpen(playlist.localId)
            }
            playlist.conflict?.let { conflict ->
                PlaylistConflictNotice(conflict) { model.conflict(playlist) }
            }
        }
    }
}
