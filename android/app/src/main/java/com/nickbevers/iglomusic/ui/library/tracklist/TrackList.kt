package com.nickbevers.iglomusic.ui.library.tracklist

import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.TrackDownloadMenu
import com.nickbevers.iglomusic.ui.library.trackrow.TrackRow
import com.nickbevers.iglomusic.ui.playback.PlaybackList

internal fun LazyGridScope.trackList(
    playback: PlaybackList,
    downloads: DownloadsViewModel,
    trackDownloads: TrackDownloads?,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    numbered: Boolean = true,
    showAlbum: Boolean = false,
    uniqueIds: Boolean = false,
    allowDownload: Boolean = true,
    localCovers: CoverLoader? = null,
) {
    val tracks = playback.tracks
    if (tracks.isEmpty()) {
        fullWidth("empty-tracks") {
            Text(stringResource(R.string.library_no_tracks), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    itemsIndexed(
        tracks,
        key = { index, track -> if (uniqueIds && track != null) "track:${track.id}" else "track:$index" },
        span = { _, _ -> GridItemSpan(maxLineSpan) },
    ) { index, track ->
        if (track == null) return@itemsIndexed
        TrackRow(
            title = track.title,
            artist = track.artist,
            album = track.album.takeIf { showAlbum },
            duration = track.durationMs / 1000.0,
            playback = playback.row(index),
            downloaded = !allowDownload || trackDownloads?.downloadedIds?.contains(track.id) == true,
            cover = localCovers?.let { covers ->
                {
                    AlbumCover(
                        covers, client = null, albumId = track.albumId.takeIf(String::isNotBlank),
                        description = null, modifier = Modifier.width(40.dp), offline = downloads.repository,
                    )
                }
            },
            number = (index + 1).takeIf { numbered },
            first = index == 0,
            last = index == tracks.lastIndex,
        ) {
            TrackDownloadMenu(
                track.id, track.title, track.artist, downloads, trackDownloads,
                onQueueAdd = { next -> playback.add(next, index) },
                onPlaylistAdd = { onPlaylistAdd(track) },
                allowDownload = allowDownload,
            )
        }
    }
}
