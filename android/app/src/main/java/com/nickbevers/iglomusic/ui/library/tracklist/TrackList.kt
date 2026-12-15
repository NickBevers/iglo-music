package com.nickbevers.iglomusic.ui.library.tracklist

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.detail.detailAction
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.TrackDownloadMenu
import com.nickbevers.iglomusic.ui.library.trackrow.TrackRow
import com.nickbevers.iglomusic.ui.library.trackrow.trackCover
import com.nickbevers.iglomusic.ui.playback.PlaybackList

internal fun LazyGridScope.trackList(
    playback: PlaybackList,
    downloads: DownloadsViewModel,
    trackDownloads: TrackDownloads?,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    covers: CoverLoader,
    client: LibraryClient? = null,
    numbered: Boolean = true,
    showAlbum: Boolean = false,
    uniqueIds: Boolean = false,
    allowDownload: Boolean = true,
    limit: Int = Int.MAX_VALUE,
    onPlay: () -> Unit = {},
    onDetail: ((DetailKind, String) -> Unit)? = null,
) {
    val tracks = playback.tracks.let { it.subList(0, minOf(it.size, limit)) }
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
        val menu = remember(track.id) { mutableStateOf(false) }
        val row = playback.row(index)
        val downloaded = !track.id.isPhoneId() && (!allowDownload || trackDownloads?.downloadedIds?.contains(track.id) == true)
        TrackRow(
            title = track.title,
            phone = track.id.takeIf { it.isPhoneId() },
            artist = track.artist,
            album = track.album.takeIf { showAlbum },
            duration = track.durationMs / 1000.0,
            playback = row.copy(play = row.play?.let { play ->
                {
                    onPlay()
                    play()
                }
            }),
            downloaded = downloaded,
            onOpenMenu = { menu.value = true },
            cover = trackCover(covers, client, track.albumId, downloads.repository),
            number = (index + 1).takeIf { numbered },
            first = index == 0,
            last = index == tracks.lastIndex,
        ) {
            TrackDownloadMenu(
                track.id, track.title, track.artist, track.album, downloads, trackDownloads,
                menuState = menu,
                showButton = false,
                cover = trackCover(covers, client, track.albumId, downloads.repository, 56.dp),
                onQueueAdd = { next -> playback.add(next, index) },
                onPlaylistAdd = { onPlaylistAdd(track) },
                allowDownload = allowDownload,
                downloaded = downloaded,
                onOpenAlbum = detailAction(onDetail, DetailKind.ALBUM, track.albumId),
                onOpenArtist = detailAction(onDetail, DetailKind.ARTIST, track.artistId),
            )
        }
    }
}
