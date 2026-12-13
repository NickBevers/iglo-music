package com.nickbevers.iglomusic.ui.home.homesongmenu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.TrackDownloadMenu

@Composable
internal fun HomeSongMenu(
    track: PlaybackTrack,
    downloads: DownloadsViewModel,
    trackDownloads: TrackDownloads?,
    offline: Boolean,
    onOpenAlbum: (String) -> Unit,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    onQueueAdd: (Boolean) -> Unit,
    content: @Composable (openMenu: () -> Unit) -> Unit,
) {
    val menu = remember(track.id) { mutableStateOf(false) }
    TrackDownloadMenu(
        track.id, track.title, track.artist, downloads, trackDownloads,
        onQueueAdd = onQueueAdd,
        onPlaylistAdd = { onPlaylistAdd(track) },
        onOpenAlbum = if (track.albumId.isBlank()) null else ({ onOpenAlbum(track.albumId) }),
        allowDownload = !offline,
        menuState = menu,
        anchor = { content { menu.value = true } },
    )
}
