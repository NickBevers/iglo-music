package com.nickbevers.iglomusic.ui.home.homesongmenu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.detail.detailAction
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.TrackDownloadMenu
import com.nickbevers.iglomusic.ui.library.trackrow.trackCover

@Composable
internal fun HomeSongMenu(
    track: PlaybackTrack,
    downloads: DownloadsViewModel,
    trackDownloads: TrackDownloads?,
    covers: CoverLoader,
    client: LibraryClient?,
    onDetail: (DetailKind, String) -> Unit,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    onQueueAdd: (Boolean) -> Unit,
    content: @Composable (openMenu: () -> Unit) -> Unit,
) {
    val menu = remember(track.id) { mutableStateOf(false) }
    content { menu.value = true }
    TrackDownloadMenu(
        track.id, track.title, track.artist, track.album, downloads, trackDownloads,
        menuState = menu,
        cover = trackCover(covers, client, track.albumId, downloads.repository, 56.dp),
        onQueueAdd = onQueueAdd,
        onPlaylistAdd = { onPlaylistAdd(track) },
        onOpenAlbum = detailAction(onDetail, DetailKind.ALBUM, track.albumId),
        onOpenArtist = detailAction(onDetail, DetailKind.ARTIST, track.artistId),
        allowDownload = client != null,
        showButton = false,
    )
}
