package com.nickbevers.iglomusic.ui.library.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.library.detail.playactions.PlayActions
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.ui.library.queuemorebutton.QueueMoreButton
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.albumgrid.AlbumGrid
import com.nickbevers.iglomusic.ui.albumgrid.albums
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.browsing.LibrarySyncRefresh
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.rememberPinnedTracks
import com.nickbevers.iglomusic.ui.downloads.downloadbutton.DownloadButton
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.library.emptyMessage
import com.nickbevers.iglomusic.ui.library.offlinenotice.OfflineLibraryNotice
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
import com.nickbevers.iglomusic.ui.library.trackrow.trackCover
import com.nickbevers.iglomusic.ui.loadpanel.LoadPanel
import com.nickbevers.iglomusic.ui.loadpanel.LoadStatus
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun LibraryDetailScreen(
    kind: DetailKind,
    id: String,
    source: LibrarySource?,
    covers: CoverLoader,
    onConnect: () -> Unit,
    onDetail: (DetailKind, String) -> Unit,
    downloads: DownloadsViewModel,
    playbackController: PlaybackController,
    onQueueAdd: (QueueAddResult) -> Unit,
    onPlaylistAdd: (PlaybackTrack) -> Unit,
    savedPin: PinEntity? = null,
) {
    val unknownGenre = stringResource(R.string.offline_library_unknown_genre)
    val app = LocalContext.current.applicationContext as IgloMusicApplication
    val model = viewModel { LibraryDetailViewModel(kind, downloads.repository.downloadedLibrary, app.defaultNetwork) }
    LifecycleResumeEffect(model, source, id) {
        model.show(source, id)
        onPauseOrDispose { model.hide() }
    }
    LibrarySyncRefresh(downloads, model.detail::refreshOffline)
    val trackDownloads by downloads.trackDownloads.collectAsStateWithLifecycle()
    val state by model.detail.state.collectAsStateWithLifecycle()
    val loaded = state as? LibraryState.Loaded
    val fallback = savedPin?.takeIf { state == LibraryState.Loading || state == LibraryState.NeedsConnection }
    val localTracks = rememberPinnedTracks(fallback)
    val artistSongs by model.artistSongs.state.collectAsStateWithLifecycle()
    val tracks = when (val page = loaded?.data) {
        is LibraryDetail.AlbumPage -> page.album.trackList
        is LibraryDetail.Albums -> page.localTracks ?: (artistSongs as? LibraryState.Loaded)?.data
        null -> null
    }
    val playback = rememberPlaybackList(
        playbackController, if (tracks == null) localTracks else remember(tracks) { tracks.map(PlaybackTrack::from) },
        onQueueAdd,
        when (kind) {
            DetailKind.ALBUM -> PlayContext(PlayContextKind.ALBUM, id)
            DetailKind.ARTIST -> PlayContext(PlayContextKind.ARTIST, id)
            else -> null
        },
    )

    if (fallback != null) {
        AlbumGrid {
            fullWidth("saved-heading") {
                DetailHeading(fallback.title) {
                    DownloadButton(fallback, downloads, covers)
                    QueueMoreButton(
                        fallback.title, playback.tracks.isNotEmpty(),
                        cover = trackCover(covers, null, localTracks.firstOrNull()?.albumId, downloads.repository, 56.dp),
                        subtitle = fallback.subtitle,
                    ) { playback.add(it) }
                }
            }
            fullWidth("saved-play-actions") { PlayActions(playback) }
            if (localTracks.isNotEmpty()) {
                trackList(
                    playback, downloads, trackDownloads, onPlaylistAdd, covers,
                    numbered = kind != DetailKind.ARTIST, showAlbum = true, onDetail = onDetail,
                )
            } else {
                fullWidth("detail-status") { LoadStatus(state, onConnect, model.detail::retry) }
            }
        }
        return
    }

    LoadPanel(state, onConnect, model.detail::retry) { loaded ->
        val offline = downloads.repository.takeIf { loaded.offline }
        AlbumGrid {
            loaded.notice?.let { message ->
                fullWidth("offline-notice") { OfflineLibraryNotice(message, model.detail::retry) }
            }
            when (val page = loaded.data) {
                is LibraryDetail.Albums -> {
                    val showTracks = page.localTracks != null || kind == DetailKind.ARTIST
                    val title = page.title.ifBlank { unknownGenre }
                    fullWidth("detail-heading") {
                        DetailHeading(title) {
                            if (kind == DetailKind.ARTIST) {
                                DownloadButton(
                                    PinEntity(PinKind.ARTIST, id, page.title, null, 0, null), downloads, covers, loaded.client,
                                    allowDownload = !loaded.offline,
                                )
                            }
                            if (showTracks) {
                                QueueMoreButton(
                                    title, playback.tracks.isNotEmpty(),
                                    cover = trackCover(
                                        covers, loaded.client, page.albums.firstOrNull()?.id, downloads.repository, 56.dp,
                                    ),
                                ) { playback.add(it) }
                            }
                        }
                    }
                    if (showTracks) fullWidth("group-play-actions") { PlayActions(playback) }
                    if (page.albums.isEmpty()) emptyMessage(R.string.library_no_albums)
                    albums(page.albums, loaded.client, covers, offline) { onDetail(DetailKind.ALBUM, it) }
                    if (showTracks) {
                        fullWidth("group-tracks") {
                            ScreenHeading(
                                stringResource(R.string.library_tracks),
                                Modifier.padding(vertical = IgloSpacing.sm),
                                section = true,
                            )
                        }
                        if (tracks == null) {
                            fullWidth("artist-songs-status") {
                                LoadStatus(artistSongs, onConnect, model.artistSongs::retry)
                            }
                        } else {
                            trackList(
                                playback, downloads, trackDownloads, onPlaylistAdd, covers, loaded.client,
                                numbered = false, showAlbum = true,
                                allowDownload = !loaded.offline, onDetail = onDetail,
                            )
                        }
                    }
                }
                is LibraryDetail.AlbumPage -> {
                    fullWidth("album-heading") {
                        AlbumHeader(page.album, loaded.client, covers, offline) {
                            val album = page.album
                            DownloadButton(
                                PinEntity(PinKind.ALBUM, id, album.name, album.artist, 0, null), downloads, covers, loaded.client,
                                allowDownload = !loaded.offline,
                            )
                            QueueMoreButton(
                                album.name, playback.tracks.isNotEmpty(),
                                cover = trackCover(covers, loaded.client, album.id, downloads.repository, 56.dp),
                                subtitle = album.artist,
                            ) { playback.add(it) }
                        }
                    }
                    fullWidth("album-play-actions") { PlayActions(playback) }
                    trackList(
                        playback, downloads, trackDownloads, onPlaylistAdd, covers, loaded.client,
                        allowDownload = !loaded.offline, onDetail = onDetail,
                    )
                }
                null -> {
                    savedPin?.let { pin ->
                        fullWidth("saved-heading") {
                            DetailHeading(pin.title) { DownloadButton(pin, downloads, covers, loaded.client, allowDownload = !loaded.offline) }
                        }
                    }
                    emptyMessage(R.string.library_no_tracks)
                }
            }
        }
    }
}

@Composable
private fun DetailHeading(title: String, action: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(bottom = IgloSpacing.md),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
    ) {
        ScreenHeading(title, Modifier.align(Alignment.CenterVertically))
        action()
    }
}

@Composable
private fun AlbumHeader(
    album: AlbumView,
    client: LibraryClient?,
    covers: CoverLoader,
    offline: OfflineRepository?,
    action: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = IgloSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumCover(
            covers,
            client,
            album.id.takeIf { album.cover != null || offline != null },
            stringResource(R.string.library_cover_description, album.name),
            Modifier.weight(0.42f, fill = false).widthIn(max = 180.dp).fillMaxWidth(),
            offline,
        )
        Column(Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
            ScreenHeading(album.name)
            Text(
                album.artist,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (album.year > 0) {
                Text(
                    album.year.toString(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            action()
        }
    }
}
