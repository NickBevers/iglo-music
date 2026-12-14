package com.nickbevers.iglomusic.ui.home.homescreen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.library.offlinenotice.OfflineLibraryNotice
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.home.HomeKind
import com.nickbevers.iglomusic.ui.home.HomeShelf
import com.nickbevers.iglomusic.ui.home.HomeViewModel
import com.nickbevers.iglomusic.ui.home.homesongpages.HomeSongPages
import com.nickbevers.iglomusic.ui.home.hometileshelf.HomeTileShelf
import com.nickbevers.iglomusic.ui.home.songs
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.loadpanel.LoadPanel
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlinx.coroutines.flow.Flow

@OptIn(ExperimentalMaterial3Api::class)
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
    LoadPanel(state, onConnect, model::retry) { loaded ->
        val feed = loaded.data
        val trackDownloads by downloads.trackDownloads.collectAsStateWithLifecycle()
        val completePins by downloads.repository.completePins.collectAsStateWithLifecycle(emptySet())
        val allSongs = remember(feed.shelves) { feed.shelves.flatMap { it.songs() }.distinctBy { it.id } }
        val playback = rememberPlaybackList(controller, allSongs, onQueueAdd)
        Column(Modifier.fillMaxSize()) {
            feed.offlineNotice?.let { notice -> OfflineLibraryNotice(notice, model::retry) }
            val refreshState = rememberPullToRefreshState()
            val refreshLabel = stringResource(R.string.home_refresh)
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = { model.refresh() },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = refreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = refreshState,
                        isRefreshing = isRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        color = MaterialTheme.colorScheme.primary,
                    )
                },
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().semantics {
                        customActions = listOf(CustomAccessibilityAction(refreshLabel, model::refresh))
                    },
                    state = scroll,
                    contentPadding = PaddingValues(top = IgloSpacing.xs, bottom = IgloSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(IgloSpacing.xl),
                ) {
                    if (feed.shelves.isEmpty()) {
                        item("empty") {
                            Text(
                                stringResource(if (loaded.offline) R.string.home_no_downloads else R.string.library_no_albums),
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
                                controller, onQueueAdd,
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
