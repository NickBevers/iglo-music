package com.nickbevers.iglomusic.ui.downloads.savedsongrow

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.SavedSong
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.TrackDownloadMenu
import com.nickbevers.iglomusic.ui.library.trackrow.TrackRow
import com.nickbevers.iglomusic.ui.library.trackrow.trackCover
import com.nickbevers.iglomusic.ui.playback.TrackPlayback

@Composable
internal fun SavedSongRow(
    song: SavedSong,
    downloads: DownloadsViewModel,
    covers: CoverLoader,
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
    val menu = remember(song.id) { mutableStateOf(false) }
    TrackRow(
        title = song.title,
        artist = song.artist,
        album = song.album,
        duration = song.durationSec,
        downloaded = song.state == DownloadState.DONE,
        playback = playback,
        cover = trackCover(covers, null, song.albumId, downloads.repository),
        onOpenMenu = { menu.value = true },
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
            song.id, song.title, song.artist, song.album, downloads, trackDownloads,
            cover = trackCover(covers, null, song.albumId, downloads.repository, 56.dp),
            downloaded = song.state == DownloadState.DONE,
            onQueueAdd = onQueueAdd, onPlaylistAdd = onPlaylistAdd, showRefresh = true, onOpenAlbum = onOpenAlbum,
            menuState = menu,
            showButton = false,
        )
    }
}
