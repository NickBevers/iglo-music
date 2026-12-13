package com.nickbevers.iglomusic.ui.home.homesongpages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.home.HomeShelf
import com.nickbevers.iglomusic.ui.home.homesectionheading.HomeSectionHeading
import com.nickbevers.iglomusic.ui.home.homesongmenu.HomeSongMenu
import com.nickbevers.iglomusic.ui.home.homesongrow.HomeSongRow
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.playback.PlaybackList
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlin.math.roundToInt

private const val ROWS_PER_PAGE = 4
private const val PAGE_WIDTH_FRACTION = 0.82

private object PeekPageSize : PageSize {
    override fun Density.calculateMainAxisPageSize(availableSpace: Int, pageSpacing: Int): Int =
        (availableSpace * PAGE_WIDTH_FRACTION).roundToInt()
}

internal fun songPageSize(pageCount: Int): PageSize = if (pageCount > 1) PeekPageSize else PageSize.Fill

@Composable
internal fun HomeSongPages(
    shelf: HomeShelf.Songs,
    playback: PlaybackList,
    covers: CoverLoader,
    client: LibraryClient?,
    downloads: DownloadsViewModel,
    trackDownloads: TrackDownloads?,
    onDetail: (DetailKind, String) -> Unit,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
) {
    val songs = shelf.tracks
    val pagerState = rememberPagerState { (songs.size + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE }
    Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
        HomeSectionHeading(shelf.section, canPlay = playback.canStart, onPlayAll = { playback.start(shuffle = false) })
        HorizontalPager(
            state = pagerState,
            pageSize = songPageSize(pagerState.pageCount),
            pageSpacing = IgloSpacing.sm,
            contentPadding = PaddingValues(horizontal = IgloSpacing.lg),
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            Column {
                val start = page * ROWS_PER_PAGE
                for (index in start until minOf(start + ROWS_PER_PAGE, songs.size)) {
                    val track = songs[index]
                    key(track.id) {
                        HomeSongMenu(
                            track, downloads, trackDownloads, covers, client, onDetail, onPlaylistAdd,
                            onQueueAdd = { playback.add(it, index) },
                        ) { openMenu ->
                            HomeSongRow(
                                track, playback.row(index), covers, client, downloads.repository, openMenu,
                                downloaded = trackDownloads?.downloadedIds?.contains(track.id) == true,
                            )
                        }
                    }
                }
            }
        }
    }
}
