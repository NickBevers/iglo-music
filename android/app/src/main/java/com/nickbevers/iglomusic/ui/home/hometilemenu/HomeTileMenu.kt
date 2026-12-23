package com.nickbevers.iglomusic.ui.home.hometilemenu

import com.nickbevers.iglomusic.ui.upload.uploadActions
import com.nickbevers.iglomusic.offline.phone.isPhoneId
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.playlists.playbackTrack
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.home.HomeKind
import com.nickbevers.iglomusic.ui.home.HomeTile
import com.nickbevers.iglomusic.ui.home.homeplaylistcover.HomePlaylistCover
import com.nickbevers.iglomusic.ui.home.label
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.itemsheet.ItemSheet
import com.nickbevers.iglomusic.ui.itemsheet.queueAddActions
import com.nickbevers.iglomusic.ui.librarydelete.libraryDeleteActions
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import kotlinx.coroutines.flow.first

@Composable
internal fun HomeTileMenu(
    tile: HomeTile,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
    downloaded: Boolean,
    controller: PlaybackController,
    onQueueAdd: (QueueAddResult) -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onDeleteAlbum: ((trackIds: List<String>) -> Unit)? = null,
) {
    val app = LocalContext.current.applicationContext as IgloMusicApplication
    // Only a track list read from the library can say how many songs a delete removes.
    var fromLibrary by remember(tile.kind, tile.id, client) { mutableStateOf(false) }
    val tracks by produceState<List<PlaybackTrack?>>(emptyList(), tile.kind, tile.id, client) {
        value = if (tile.kind == HomeKind.PLAYLIST) {
            app.playlistRepository.observe(tile.id).first()?.takeUnless { it.playlist.deleted }
                ?.entries.orEmpty().map { it.playbackTrack() }
        } else {
            val online = if (tile.id.isPhoneId()) app.phoneMusic.catalog.value.tracksFor(tile) else try {
                client?.tracksFor(tile)
            } catch (_: LibraryError) {
                null
            }
            fromLibrary = online != null && !tile.id.isPhoneId()
            online ?: offline.downloadedLibrary.first().tracksFor(tile)
        }
    }
    val kind = when (tile.kind) {
        HomeKind.ALBUM -> PlayContextKind.ALBUM
        HomeKind.ARTIST -> PlayContextKind.ARTIST
        HomeKind.PLAYLIST -> PlayContextKind.PLAYLIST
        HomeKind.SONG -> PlayContextKind.SONGS
    }
    val playback = rememberPlaybackList(controller, tracks, onQueueAdd, PlayContext(kind, tile.id))
    val open = when (tile.kind) {
        HomeKind.ALBUM -> ItemAction(R.string.item_go_to_album, R.drawable.ic_download_album, run = onOpen)
        HomeKind.ARTIST -> ItemAction(R.string.item_go_to_artist, R.drawable.ic_menu_avatar, run = onOpen)
        HomeKind.PLAYLIST -> ItemAction(R.string.home_open_playlist, R.drawable.ic_sheet_playlist_list, run = onOpen)
        HomeKind.SONG -> error("Songs use their own sheet.")
    }
    ItemSheet(
        tile.title, onDismiss,
        subtitle = tile.artist?.takeIf(String::isNotBlank) ?: stringResource(tile.kind.label),
        downloaded = downloaded,
        cover = {
            if (tile.kind == HomeKind.PLAYLIST) {
                HomePlaylistCover(tile.playlistCoverCandidates, covers, client, offline)
            } else {
                AlbumCover(
                    covers, client, tile.albumId?.takeIf(String::isNotBlank), null, Modifier.fillMaxWidth(), offline,
                    shape = if (tile.kind == HomeKind.ARTIST) CircleShape else MaterialTheme.shapes.small,
                )
            }
        },
        tiles = queueAddActions(if (playback.canStart) ({ next -> playback.add(next) }) else null) +
            uploadActions(if (tile.id.isPhoneId()) tracks.mapNotNull { it?.id } else emptyList(), all = true),
        actions = listOf(
            ItemAction(R.string.local_play, R.drawable.ic_playback_play, run = if (playback.canStart) ({ playback.start(false) }) else null),
            ItemAction(R.string.local_shuffle, R.drawable.ic_playback_shuffle, run = if (playback.canStart) ({ playback.start(true) }) else null),
            open,
        ) + libraryDeleteActions(
            onDeleteAlbum != null && tile.kind == HomeKind.ALBUM && fromLibrary && tracks.isNotEmpty() &&
                app.libraryDeletes.available(tile.id),
        ) { onDeleteAlbum?.invoke(tracks.mapNotNull { it?.id }) },
    )
}

private suspend fun LibraryCatalog.tracksFor(tile: HomeTile): List<PlaybackTrack> {
    val tracks = when (tile.kind) {
        HomeKind.ALBUM -> album(tile.id)?.trackList.orEmpty()
        HomeKind.ARTIST -> artistTracks(tile.id)
        HomeKind.PLAYLIST, HomeKind.SONG -> emptyList()
    }
    return tracks.map(PlaybackTrack::from)
}
