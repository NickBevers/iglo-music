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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.offline.db.OfflineDatabase
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.library.detail.playactions.PlayActions
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.ui.library.queuemorebutton.QueueMoreButton
import kotlinx.coroutines.flow.map
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.albumgrid.AlbumGrid
import com.nickbevers.iglomusic.ui.albumgrid.albums
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.downloadbutton.DownloadButton
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.library.emptyMessage
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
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
    onAlbum: (String) -> Unit,
    downloads: DownloadsViewModel,
    playbackController: PlaybackController,
    onQueueAdd: (QueueAddResult) -> Unit,
    savedPin: PinEntity? = null,
) {
    val model = viewModel { LibraryDetailViewModel(kind) }
    LaunchedEffect(model, source, id) {
        model.detail.show(source, id)
        if (kind == DetailKind.ARTIST) model.artistSongs.show(source, id)
    }
    val artistSongs by model.artistSongs.state.collectAsStateWithLifecycle()
    val trackDownloads by downloads.trackDownloads.collectAsStateWithLifecycle()
    val state by model.detail.state.collectAsStateWithLifecycle()
    val page = (state as? LibraryState.Loaded)?.data
    val fallback = savedPin?.takeIf { page == null || (kind == DetailKind.ARTIST && artistSongs !is LibraryState.Loaded) }
    val localTracks = if (fallback == null) emptyList() else {
        val context = LocalContext.current
        val pinnedTracks = remember(context, fallback.kind, fallback.key) {
            val database = OfflineDatabase.open(context)
            database.invalidationTracker.createFlow("pin_track", "track").map {
                database.pins().tracks(fallback.kind, fallback.key).map(PlaybackTrack::from)
            }
        }
        val tracks by pinnedTracks.collectAsStateWithLifecycle(emptyList())
        tracks
    }
    val tracks = when (page) {
        is LibraryDetail.AlbumPage -> page.album.trackList
        is LibraryDetail.PlaylistPage -> page.playlist.tracks
        is LibraryDetail.Albums -> (artistSongs as? LibraryState.Loaded)?.data
        null -> null
    }
    val playback = rememberPlaybackList(
        playbackController, if (tracks == null) localTracks else remember(tracks) { tracks.map(PlaybackTrack::from) },
        onQueueAdd,
    )

    if (savedPin != null && page == null) {
        AlbumGrid {
            fullWidth("saved-heading") {
                DetailHeading(savedPin.title) {
                    DownloadButton(savedPin, downloads)
                    QueueMoreButton(savedPin.title, playback.tracks.isNotEmpty()) { playback.add(it) }
                }
            }
            fullWidth("saved-play-actions") { PlayActions(playback) }
            if (localTracks.isNotEmpty()) {
                trackList(playback, downloads, trackDownloads, numbered = kind != DetailKind.ARTIST, showAlbum = true)
            } else {
                fullWidth("detail-status") { LoadStatus(state, onConnect, model.detail::retry) }
            }
        }
        return
    }

    LoadPanel(state, onConnect, model.detail::retry) { loaded ->
        AlbumGrid {
            when (val page = loaded.data) {
                is LibraryDetail.Albums -> {
                    fullWidth("detail-heading") {
                        if (kind == DetailKind.ARTIST) {
                            DetailHeading(page.title) {
                                DownloadButton(PinEntity(PinKind.ARTIST, id, page.title, null, 0, null), downloads)
                                QueueMoreButton(page.title, playback.tracks.isNotEmpty()) { playback.add(it) }
                            }
                        } else {
                            ScreenHeading(page.title, Modifier.padding(bottom = IgloSpacing.lg))
                        }
                    }
                    if (kind == DetailKind.ARTIST) {
                        fullWidth("artist-play-actions") { PlayActions(playback) }
                    }
                    if (page.albums.isEmpty()) emptyMessage(R.string.library_no_albums)
                    albums(page.albums, loaded.client, covers, onAlbum)
                    if (kind == DetailKind.ARTIST) {
                        fullWidth("artist-tracks") {
                            ScreenHeading(
                                stringResource(R.string.library_tracks),
                                Modifier.padding(vertical = IgloSpacing.sm),
                                section = true,
                            )
                        }
                        when (val songs = artistSongs) {
                            is LibraryState.Loaded ->
                                trackList(playback, downloads, trackDownloads, numbered = false, showAlbum = true)
                            else -> if (localTracks.isNotEmpty()) {
                                trackList(playback, downloads, trackDownloads, numbered = false, showAlbum = true)
                            } else {
                                fullWidth("artist-tracks-status") { LoadStatus(songs, onConnect, model.artistSongs::retry) }
                            }
                        }
                    }
                }
                is LibraryDetail.AlbumPage -> {
                    fullWidth("album-heading") {
                        AlbumHeader(page.album, loaded.client, covers) {
                            val album = page.album
                            DownloadButton(PinEntity(PinKind.ALBUM, id, album.name, album.artist, 0, null), downloads)
                            QueueMoreButton(album.name, playback.tracks.isNotEmpty()) { playback.add(it) }
                        }
                    }
                    fullWidth("album-play-actions") { PlayActions(playback) }
                    trackList(playback, downloads, trackDownloads)
                }
                is LibraryDetail.PlaylistPage -> {
                    val playlist = page.playlist
                    fullWidth("playlist-heading") {
                        DetailHeading(playlist.name) {
                            DownloadButton(PinEntity(PinKind.PLAYLIST, id, playlist.name, null, 0, null), downloads)
                            QueueMoreButton(playlist.name, playback.tracks.isNotEmpty() || playlist.missing > 0) {
                                playback.add(it, missing = playlist.missing)
                            }
                        }
                    }
                    fullWidth("playlist-play-actions") { PlayActions(playback) }
                    if (playlist.missing > 0) {
                        fullWidth("playlist-missing") {
                            Text(
                                pluralStringResource(R.plurals.library_missing_tracks, playlist.missing, playlist.missing),
                                Modifier.padding(bottom = IgloSpacing.md),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    trackList(playback, downloads, trackDownloads, showAlbum = true)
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
    client: LibraryClient,
    covers: CoverLoader,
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
            album.id.takeIf { album.cover != null },
            stringResource(R.string.library_cover_description, album.name),
            Modifier.weight(0.42f, fill = false).widthIn(max = 180.dp).fillMaxWidth(),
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
