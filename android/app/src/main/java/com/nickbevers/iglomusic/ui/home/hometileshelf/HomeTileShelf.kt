package com.nickbevers.iglomusic.ui.home.hometileshelf

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryDeletes
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.home.HomeKind
import com.nickbevers.iglomusic.ui.home.HomeShelf
import com.nickbevers.iglomusic.ui.home.HomeTile
import com.nickbevers.iglomusic.ui.home.homesectionheading.HomeSectionHeading
import com.nickbevers.iglomusic.ui.home.homesongmenu.HomeSongMenu
import com.nickbevers.iglomusic.ui.home.hometile.HomeTileCard
import com.nickbevers.iglomusic.ui.home.hometilemenu.HomeTileMenu
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.librarydelete.LibraryDeleteSheet
import com.nickbevers.iglomusic.ui.librarydelete.rememberLibraryDeletes
import com.nickbevers.iglomusic.ui.playback.PlaybackList
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun HomeTileShelf(
    shelf: HomeShelf.Tiles,
    playback: PlaybackList,
    covers: CoverLoader,
    client: LibraryClient?,
    downloads: DownloadsViewModel,
    trackDownloads: TrackDownloads?,
    completePins: Set<Pair<PinKind, String>>,
    downloadedTiles: Set<Pair<PinKind, String>>,
    controller: PlaybackController,
    onQueueAdd: (QueueAddResult) -> Unit,
    onOpenTile: (HomeTile) -> Unit,
    onDetail: (DetailKind, String) -> Unit,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
) {
    val songIndices = remember(shelf.tiles) {
        shelf.tiles.mapNotNull { it.song?.id }.withIndex().associate { it.value to it.index }
    }
    var menuTile by remember(shelf.section) { mutableStateOf<HomeTile?>(null) }
    // The item sheet closes before its action runs, so the confirmation lives here.
    var albumDelete by remember(shelf.section) { mutableStateOf<Pair<HomeTile, List<String>>?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
        HomeSectionHeading(shelf.section)
        LazyRow(
            contentPadding = PaddingValues(horizontal = IgloSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
        ) {
            items(shelf.tiles, key = { it.key }) { tile ->
                val song = tile.song
                if (song == null) {
                    HomeTileCard(
                        tile, covers, client, downloads.repository, onClick = { onOpenTile(tile) },
                        onLongClick = { menuTile = tile },
                        downloaded = (tile.kind.pinKind to tile.id) in downloadedTiles,
                    )
                } else {
                    val index = songIndices.getValue(song.id)
                    HomeSongMenu(
                        song, downloads, trackDownloads, covers, client, onDetail, onPlaylistAdd,
                        onQueueAdd = { playback.add(it, index) },
                    ) { openMenu ->
                        HomeTileCard(
                            tile, covers, client, downloads.repository,
                            onClick = playback.row(index).play ?: openMenu, onLongClick = openMenu,
                            downloaded = trackDownloads?.downloadedIds?.contains(song.id) == true,
                        )
                    }
                }
            }
        }
    }
    menuTile?.let { tile ->
        HomeTileMenu(
            tile, covers, client, downloads.repository,
            downloaded = (tile.kind.pinKind to tile.id) in completePins,
            controller, onQueueAdd,
            onOpen = { onOpenTile(tile) },
            onDismiss = { menuTile = null },
            onDeleteAlbum = { ids -> albumDelete = tile to ids },
        )
    }
    albumDelete?.let { (tile, ids) ->
        val deletes = rememberLibraryDeletes()
        LibraryDeleteSheet(
            deletes, LibraryDeletes.albumKey(tile.id),
            title = R.string.library_delete_album_title,
            message = pluralStringResource(R.plurals.library_delete_album_message, ids.size, ids.size, tile.title),
            description = stringResource(R.string.library_delete_description, tile.title),
            onDismiss = { albumDelete = null },
            delete = { deletes.deleteAlbum(tile.id, tile.title, ids) },
        )
    }
}

private val HomeKind.pinKind: PinKind
    get() = when (this) {
        HomeKind.ALBUM -> PinKind.ALBUM
        HomeKind.ARTIST -> PinKind.ARTIST
        HomeKind.PLAYLIST -> PinKind.PLAYLIST
        HomeKind.SONG -> PinKind.SONG
    }
