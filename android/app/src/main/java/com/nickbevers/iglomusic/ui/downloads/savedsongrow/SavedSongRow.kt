package com.nickbevers.iglomusic.ui.downloads.savedsongrow

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.SavedSong
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.TrackDownloadMenu
import com.nickbevers.iglomusic.ui.library.trackrow.TrackRow
import com.nickbevers.iglomusic.ui.playback.TrackPlayback

@Composable
internal fun SavedSongRow(
    song: SavedSong,
    downloads: DownloadsViewModel,
    trackDownloads: TrackDownloads?,
    playback: TrackPlayback,
    onOpenAlbum: (() -> Unit)?,
    onQueueAdd: (Boolean) -> Unit,
) {
    TrackRow(
        title = song.title,
        artist = song.artist,
        album = song.album,
        duration = song.durationSec,
        downloaded = song.state == DownloadState.DONE,
        playback = playback,
        status = {
            val label = when (song.state) {
                DownloadState.DONE -> null
                DownloadState.QUEUED -> stringResource(R.string.download_song_queued)
                DownloadState.RUNNING -> stringResource(R.string.download_song_downloading)
                DownloadState.FAILED -> song.error ?: stringResource(R.string.download_start_error)
                null -> stringResource(R.string.download_song_unavailable)
            }
            if (label != null) {
                Text(
                    label,
                    color = if (song.state == DownloadState.FAILED) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        },
    ) {
        TrackDownloadMenu(
            song.id, song.title, song.artist, downloads, trackDownloads,
            onQueueAdd = onQueueAdd, showRefresh = true, onOpenAlbum = onOpenAlbum,
        )
    }
}
