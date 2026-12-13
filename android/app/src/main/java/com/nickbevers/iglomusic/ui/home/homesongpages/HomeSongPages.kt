package com.nickbevers.iglomusic.ui.home.homesongpages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.home.HomeShelf
import com.nickbevers.iglomusic.ui.home.homesectionheading.HomeSectionHeading
import com.nickbevers.iglomusic.ui.home.homesongmenu.HomeSongMenu
import com.nickbevers.iglomusic.ui.home.homesongrow.HomeSongRow
import com.nickbevers.iglomusic.ui.playback.PlaybackList
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

private const val ROWS_PER_PAGE = 4

@Composable
internal fun HomeSongPages(
    shelf: HomeShelf.Songs,
    playback: PlaybackList,
    covers: CoverLoader,
    client: LibraryClient?,
    downloads: DownloadsViewModel,
    trackDownloads: TrackDownloads?,
    onOpenAlbum: (String) -> Unit,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
) {
    val songs = shelf.tracks
    val pagerState = rememberPagerState { (songs.size + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE }
    Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
        HomeSectionHeading(shelf.section, canPlay = playback.canStart, onPlayAll = { playback.start(shuffle = false) })
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = minOf(330.dp, (maxWidth - 48.dp).coerceAtLeast(1.dp))
            HorizontalPager(
                state = pagerState,
                pageSize = PageSize.Fixed(width),
                pageSpacing = IgloSpacing.lg,
                contentPadding = PaddingValues(horizontal = IgloSpacing.lg),
                modifier = Modifier.fillMaxWidth(),
            ) { page ->
                Column {
                    val start = page * ROWS_PER_PAGE
                    for (index in start until minOf(start + ROWS_PER_PAGE, songs.size)) {
                        val track = songs[index]
                        key(track.id) {
                            HomeSongMenu(
                                track, downloads, trackDownloads, client == null, onOpenAlbum, onPlaylistAdd,
                                onQueueAdd = { playback.add(it, index) },
                            ) { openMenu ->
                                HomeSongRow(track, playback.row(index), covers, client, downloads.repository, openMenu)
                            }
                        }
                    }
                }
            }
        }
    }
}
