package com.nickbevers.iglomusic.ui.downloads.savedsongrow

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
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
    onPlaylistAdd: (() -> Unit)?,
    onQueueAdd: (Boolean) -> Unit,
) {
    val missing = song.missingSince?.let { stringResource(R.string.download_sync_missing) }
    val downloadStatus = when (song.state) {
        DownloadState.DONE -> stringResource(R.string.download_done)
        DownloadState.QUEUED -> stringResource(R.string.download_song_queued)
        DownloadState.RUNNING -> stringResource(R.string.download_song_downloading)
        DownloadState.FAILED -> song.error ?: stringResource(R.string.download_start_error)
        null -> stringResource(R.string.download_song_unavailable)
    }
    TrackRow(
        title = song.title,
        artist = song.artist,
        album = song.album,
        duration = song.durationSec,
        downloaded = song.state == DownloadState.DONE,
        playback = playback,
        statusDescription = missing?.let { listOf(it, downloadStatus).joinToString(". ") },
        status = {
            val label = missing ?: downloadStatus.takeUnless { song.state == DownloadState.DONE }
            if (label != null) {
                Text(
                    label,
                    modifier = if (missing == null) Modifier else Modifier.clearAndSetSemantics {},
                    color = if (song.state == DownloadState.FAILED) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        },
    ) {
        TrackDownloadMenu(
            song.id, song.title, song.artist, downloads, trackDownloads,
            onQueueAdd = onQueueAdd, onPlaylistAdd = onPlaylistAdd, showRefresh = true, onOpenAlbum = onOpenAlbum,
        )
    }
}
