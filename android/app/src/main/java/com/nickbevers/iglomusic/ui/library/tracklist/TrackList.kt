package com.nickbevers.iglomusic.ui.library.tracklist

import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.TrackDownloadMenu
import com.nickbevers.iglomusic.ui.library.trackrow.TrackRow

internal fun LazyGridScope.trackList(
    tracks: List<Track>,
    downloads: DownloadsViewModel,
    trackDownloads: TrackDownloads?,
    numbered: Boolean = true,
    showAlbum: Boolean = false,
    uniqueIds: Boolean = false,
) {
    if (tracks.isEmpty()) {
        fullWidth("empty-tracks") {
            Text(stringResource(R.string.library_no_tracks), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    itemsIndexed(
        tracks,
        key = { index, track -> if (uniqueIds) "track:${track.id}" else "track:$index" },
        span = { _, _ -> GridItemSpan(maxLineSpan) },
    ) { index, track ->
        TrackRow(
            title = track.title,
            artist = track.artist,
            album = track.album.takeIf { showAlbum },
            duration = track.duration,
            downloaded = trackDownloads?.downloadedIds?.contains(track.id) == true,
            number = (index + 1).takeIf { numbered },
            first = index == 0,
            last = index == tracks.lastIndex,
        ) {
            TrackDownloadMenu(track.id, track.title, track.artist, downloads, trackDownloads)
        }
    }
}
