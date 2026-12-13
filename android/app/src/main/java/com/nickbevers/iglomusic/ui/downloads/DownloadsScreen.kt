package com.nickbevers.iglomusic.ui.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.downloads.downloadrow.DownloadRow
import com.nickbevers.iglomusic.ui.downloads.downloadsummary.DownloadSummary
import com.nickbevers.iglomusic.ui.downloads.downloadsyncstatus.DownloadSyncStatus
import com.nickbevers.iglomusic.ui.downloads.savedsongrow.SavedSongRow
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlinx.coroutines.flow.Flow

@Composable
internal fun DownloadsScreen(
    downloads: DownloadsViewModel,
    covers: CoverLoader,
    scrollToTop: Flow<Unit>,
    libraryReachable: Boolean,
    playbackController: PlaybackController,
    onQueueAdd: (QueueAddResult) -> Unit,
    onOpenSongAlbum: (String) -> Unit,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    onOpen: (PinEntity) -> Unit,
) {
    val pins by downloads.repository.pins.collectAsStateWithLifecycle(null)
    val songs by downloads.repository.savedSongs.collectAsStateWithLifecycle(emptyList())
    val trackDownloads by downloads.trackDownloads.collectAsStateWithLifecycle()
    val tracksById by produceState(emptyMap<String, PlaybackTrack>(), songs, downloads.repository) {
        value = songs.mapNotNull { song ->
            downloads.repository.offlineTrack(song.id)?.let { song.id to PlaybackTrack.from(it) }
        }.toMap()
    }
    val playback = rememberPlaybackList(
        playbackController, songs.map { tracksById[it.id] }, onQueueAdd, PlayContext(PlayContextKind.SONGS),
    )
    val scroll = rememberLazyListState()
    LaunchedEffect(scrollToTop, scroll) { scrollToTop.collect { scroll.requestScrollToItem(0) } }
    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(IgloSpacing.pageMargin),
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
    ) {
        item("heading") {
            ScreenHeading(stringResource(R.string.downloads_tab))
        }
        val saved = pins ?: return@LazyColumn
        if (saved.isEmpty()) {
            item("empty") {
                Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
                    Text(stringResource(R.string.download_empty), color = MaterialTheme.colorScheme.onSurface)
                    Text(stringResource(R.string.download_instructions), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            val pinnedAlbumIds = saved.filter { it.kind == PinKind.ALBUM }.map { it.key }.toSet()
            val doneSongs = songs.count { it.state == DownloadState.DONE }
            item("sync") { DownloadSyncStatus(downloads) }
            item("space") { DownloadSummary(downloads, doneSongs, songs.size) }
            items(saved.filter { it.kind != PinKind.SONG }, key = { "${it.kind}:${it.key}" }) { pin ->
                DownloadRow(pin, downloads, covers) { onOpen(pin) }
            }
            if (songs.isNotEmpty()) {
                item("songs") { ScreenHeading(stringResource(R.string.library_songs), section = true) }
                itemsIndexed(songs, key = { _, song -> "song:${song.id}" }) { index, song ->
                    val albumId = song.albumId?.takeIf {
                        it.isNotBlank() && (libraryReachable || it in pinnedAlbumIds)
                    }
                    val openAlbum = albumId?.let { id -> { onOpenSongAlbum(id) } }
                    val track = tracksById[song.id]
                    SavedSongRow(
                        song, downloads, covers, trackDownloads, playback.row(index), openAlbum,
                        onPlaylistAdd = track?.let { { onPlaylistAdd(it) } },
                    ) { next ->
                        playback.add(next, index)
                    }
                }
            }
        }
    }
}
