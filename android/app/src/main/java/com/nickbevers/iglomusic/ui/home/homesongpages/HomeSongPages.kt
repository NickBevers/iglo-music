package com.nickbevers.iglomusic.ui.home.homesongpages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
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

private const val ROWS_PER_COLUMN = 4
private const val TRACKS_PER_PAGE = ROWS_PER_COLUMN * 2

internal fun songPageCount(trackCount: Int): Int = (trackCount + TRACKS_PER_PAGE - 1) / TRACKS_PER_PAGE

internal fun songPageColumns(trackCount: Int, page: Int): List<IntRange> {
    val start = page * TRACKS_PER_PAGE
    val end = minOf(start + TRACKS_PER_PAGE, trackCount)
    return (start until end step ROWS_PER_COLUMN).map { it until minOf(it + ROWS_PER_COLUMN, end) }
}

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
    val pagerState = rememberPagerState { songPageCount(songs.size) }
    Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
        HomeSectionHeading(shelf.section, canPlay = playback.canStart, onPlayAll = { playback.start(shuffle = false) })
        HorizontalPager(
            state = pagerState,
            pageSpacing = IgloSpacing.sm,
            contentPadding = PaddingValues(horizontal = IgloSpacing.lg),
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val columns = songPageColumns(songs.size, page)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
            ) {
                for (column in columns) {
                    Column(Modifier.weight(1f)) {
                        for (index in column) {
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
                if (page > 0 && columns.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
