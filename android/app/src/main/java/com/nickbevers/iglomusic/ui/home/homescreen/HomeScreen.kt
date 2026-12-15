package com.nickbevers.iglomusic.ui.home.homescreen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.browsing.refreshablelibrary.RefreshableLibrary
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloadedtiles.rememberDownloadedTiles
import com.nickbevers.iglomusic.ui.home.HomeKind
import com.nickbevers.iglomusic.ui.home.HomeShelf
import com.nickbevers.iglomusic.ui.home.HomeViewModel
import com.nickbevers.iglomusic.ui.home.homesongpages.HomeSongPages
import com.nickbevers.iglomusic.ui.home.hometileshelf.HomeTileShelf
import com.nickbevers.iglomusic.ui.home.songs
import com.nickbevers.iglomusic.ui.library.offlinenotice.OfflineNoticeLayout
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.loadpanel.LoadPanel
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlinx.coroutines.flow.Flow

@Composable
internal fun HomeScreen(
    source: LibrarySource?,
    covers: CoverLoader,
    onConnect: () -> Unit,
    scrollToTop: Flow<Unit>,
    downloads: DownloadsViewModel,
    controller: PlaybackController,
    onQueueAdd: (QueueAddResult) -> Unit,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    onOpen: (DetailKind, String) -> Unit,
    model: HomeViewModel,
    visible: Boolean,
) {
    LifecycleResumeEffect(model, source, visible) {
        if (visible) model.show(source)
        onPauseOrDispose { model.hide() }
    }
    val scroll = rememberLazyListState()
    if (!visible) return
    val state by model.state.collectAsStateWithLifecycle()
    val isRefreshing by model.isRefreshing.collectAsStateWithLifecycle()
    LaunchedEffect(scrollToTop, scroll) { scrollToTop.collect { scroll.requestScrollToItem(0) } }
    val offline = (state as? LibraryState.Loaded)?.data?.offlineNotice != null
    OfflineNoticeLayout(offline, model::retry) {
        LoadPanel(state, onConnect, model::retry) { loaded ->
            val feed = loaded.data
            val trackDownloads by downloads.trackDownloads.collectAsStateWithLifecycle()
            val completePins by downloads.repository.completePins.collectAsStateWithLifecycle(emptySet())
            val downloadedTiles = rememberDownloadedTiles(
                downloads.repository, trackDownloads?.downloadedIds.orEmpty(), completePins, loaded.offline,
                feed.albumSizes, feed.artistSizes,
            )
            val allSongs = remember(feed.shelves) { feed.shelves.flatMap { it.songs() }.distinctBy { it.id } }
            val playback = rememberPlaybackList(controller, allSongs, onQueueAdd)
            RefreshableLibrary(isRefreshing, model::refresh) { refreshAction ->
                LazyColumn(
                    modifier = refreshAction.fillMaxSize(),
                    state = scroll,
                    contentPadding = PaddingValues(top = IgloSpacing.xs, bottom = IgloSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(IgloSpacing.xl),
                ) {
                    if (feed.shelves.isEmpty()) {
                        item("empty") {
                            Text(
                                stringResource(if (source == null) R.string.library_no_tracks else if (loaded.offline) R.string.home_no_downloads else R.string.library_no_albums),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = IgloSpacing.lg),
                            )
                        }
                    }
                    items(feed.shelves, key = { it.section.name }, contentType = { it is HomeShelf.Songs }) { shelf ->
                        val tracks = remember(shelf) { shelf.songs() }
                        val sectionPlayback = remember(playback, tracks, shelf.section) {
                            playback.withTracks(tracks, shelf.section.playContext)
                        }
                        when (shelf) {
                            is HomeShelf.Songs -> HomeSongPages(
                                shelf, sectionPlayback, covers, loaded.client,
                                downloads, trackDownloads, onOpen, onPlaylistAdd,
                            )
                            is HomeShelf.Tiles -> HomeTileShelf(
                                shelf, sectionPlayback, covers, loaded.client, downloads, trackDownloads, completePins,
                                downloadedTiles, controller, onQueueAdd,
                                onOpenTile = { tile ->
                                    when (tile.kind) {
                                        HomeKind.ALBUM -> onOpen(DetailKind.ALBUM, tile.id)
                                        HomeKind.PLAYLIST -> onOpen(DetailKind.PLAYLIST, tile.id)
                                        HomeKind.ARTIST -> onOpen(DetailKind.ARTIST, tile.id)
                                        HomeKind.SONG -> Unit
                                    }
                                },
                                onDetail = onOpen,
                                onPlaylistAdd = onPlaylistAdd,
                            )
                        }
                    }
                }
            }
        }
    }
}
