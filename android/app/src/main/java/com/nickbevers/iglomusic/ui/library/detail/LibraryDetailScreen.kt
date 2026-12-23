package com.nickbevers.iglomusic.ui.library.detail

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryDeletes
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.library.detail.albumheader.AlbumHeader
import com.nickbevers.iglomusic.ui.library.detail.playactions.PlayActions
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.ui.library.queuemorebutton.QueueMoreButton
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.albumgrid.AlbumGrid
import com.nickbevers.iglomusic.ui.albumgrid.albums
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.albumgrid.emptyMessage
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.browsing.LibrarySyncRefresh
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloadedtiles.rememberDownloadedTiles
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.rememberPinnedTracks
import com.nickbevers.iglomusic.ui.downloads.downloadbutton.DownloadButton
import com.nickbevers.iglomusic.ui.confirmationsheet.rememberConfirmationSheetState
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.librarydelete.LibraryDeleteSheet
import com.nickbevers.iglomusic.ui.librarydelete.libraryDeleteActions
import com.nickbevers.iglomusic.ui.librarydelete.rememberLibraryDeletes
import com.nickbevers.iglomusic.ui.library.offlinenotice.OfflineNoticeLayout
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
import com.nickbevers.iglomusic.ui.library.trackrow.trackCover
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
    onAlbumDeleted: () -> Unit = {},
) {
    val unknownGenre = stringResource(R.string.offline_library_unknown_genre)
    val app = LocalContext.current.applicationContext as IgloMusicApplication
    val model = viewModel { LibraryDetailViewModel(kind, downloads.repository.downloadedLibrary, app.defaultNetwork, app.phoneMusic.catalog) }
    LifecycleResumeEffect(model, source, id) {
        model.show(source.takeUnless { id.isPhoneId() }, id)
        onPauseOrDispose { model.hide() }
    }
    LibrarySyncRefresh(downloads, model.detail::refreshOffline)
    val deletes = rememberLibraryDeletes()
    val albumDelete = rememberConfirmationSheetState(id, "library")
    val trackDownloads by downloads.trackDownloads.collectAsStateWithLifecycle()
    val state by model.detail.state.collectAsStateWithLifecycle()
    val loaded = state as? LibraryState.Loaded
    val fallback = savedPin?.takeIf {
        state == LibraryState.Loading || state == LibraryState.ReadingDownloads || state == LibraryState.NeedsConnection
    }
    val localTracks = rememberPinnedTracks(fallback)
    val groupSongs by model.groupSongs.state.collectAsStateWithLifecycle()
    val tracks = when (val page = loaded?.data) {
        is LibraryDetail.AlbumPage -> page.album.trackList
        is LibraryDetail.Albums -> page.localTracks ?: (groupSongs as? LibraryState.Loaded)?.data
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

    OfflineNoticeLayout(loaded?.notice != null, model.detail::retry) {
        if (fallback != null) {
            AlbumGrid(topPadding = 0.dp) {
                if (kind != DetailKind.ARTIST) fullWidth("saved-heading") { ScreenHeading(fallback.title) }
                fullWidth("saved-play-actions") {
                    PlayActions(
                        playback.canStart, playback::start,
                        title = fallback.title.takeIf { kind == DetailKind.ARTIST },
                        download = { DownloadButton(fallback, downloads, covers, iconOnly = true) },
                        more = {
                            QueueMoreButton(
                                fallback.title, playback.tracks.isNotEmpty(),
                                cover = trackCover(covers, null, localTracks.firstOrNull()?.albumId, downloads.repository, 56.dp),
                                subtitle = fallback.subtitle,
                            ) { playback.add(it) }
                        },
                    )
                }
                if (localTracks.isNotEmpty()) {
                    trackList(
                        playback, downloads, trackDownloads, onPlaylistAdd, covers,
                        numbered = kind != DetailKind.ARTIST, showAlbum = true, onDetail = onDetail,
                    )
                } else {
                    fullWidth("detail-status") { LoadStatus(state, onConnect, model.detail::retry) }
                }
            }
            return@OfflineNoticeLayout
        }

        if (loaded == null) {
            LoadStatus(
                state, onConnect, model.detail::retry,
                Modifier.verticalScroll(rememberScrollState())
                    .padding(horizontal = IgloSpacing.pageMargin, vertical = IgloSpacing.sm),
            )
        } else {
            val completePins by downloads.repository.completePins.collectAsStateWithLifecycle(emptySet())
            val albumSizes = remember(loaded.data) {
                (loaded.data as? LibraryDetail.Albums)?.albums.orEmpty().associate { it.id to it.tracks }
            }
            val downloadedTiles = rememberDownloadedTiles(
                downloads.repository, trackDownloads?.downloadedIds.orEmpty(), completePins, loaded.offline, albumSizes,
            )
            val offline = downloads.repository.takeIf { loaded.offline }
            AlbumGrid(topPadding = 0.dp) {
                when (val page = loaded.data) {
                    is LibraryDetail.Albums -> {
                        val showTracks = page.localTracks != null || kind == DetailKind.ARTIST
                        val title = page.title.ifBlank { unknownGenre }
                        if (kind != DetailKind.ARTIST) fullWidth("detail-heading") { ScreenHeading(title) }
                        fullWidth("group-play-actions") {
                            PlayActions(
                                playback.canStart, playback::start,
                                title = title.takeIf { kind == DetailKind.ARTIST },
                                download = {
                                    if (kind == DetailKind.ARTIST) {
                                        DownloadButton(
                                            PinEntity(PinKind.ARTIST, id, page.title, null, 0, null), downloads, covers, loaded.client,
                                            allowDownload = !loaded.offline, iconOnly = true,
                                        )
                                    }
                                },
                                more = {
                                    QueueMoreButton(
                                        title, playback.tracks.isNotEmpty(),
                                        uploadIds = if (id.isPhoneId() && kind == DetailKind.ARTIST) tracks.orEmpty().map { it.id } else emptyList(),
                                        cover = trackCover(
                                            covers, loaded.client, page.albums.firstOrNull()?.id, downloads.repository, 56.dp,
                                        ),
                                    ) { playback.add(it) }
                                },
                            )
                        }
                        if (!showTracks && groupSongs is LibraryState.Error) {
                            fullWidth("group-songs-status") {
                                LoadStatus(groupSongs, onConnect, model.groupSongs::retry)
                            }
                        }
                        if (page.albums.isEmpty()) emptyMessage(R.string.library_no_albums)
                        albums(page.albums, loaded.client, covers, offline, downloadedTiles) { onDetail(DetailKind.ALBUM, it) }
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
                                    LoadStatus(groupSongs, onConnect, model.groupSongs::retry)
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
                        val album = page.album
                        val canDelete = !loaded.offline && album.trackList.isNotEmpty() && deletes.available(album.id)
                        fullWidth("album-heading") { AlbumHeader(album, loaded.client, covers, offline) }
                        fullWidth("album-play-actions") {
                            PlayActions(
                                playback.canStart, playback::start,
                                download = {
                                    DownloadButton(
                                        PinEntity(PinKind.ALBUM, id, album.name, album.artist, 0, null), downloads, covers, loaded.client,
                                        allowDownload = !loaded.offline, iconOnly = true,
                                    )
                                },
                                more = {
                                    QueueMoreButton(
                                        album.name, playback.tracks.isNotEmpty(),
                                        uploadIds = if (id.isPhoneId()) album.trackList.map { it.id } else emptyList(),
                                        cover = trackCover(covers, loaded.client, album.id, downloads.repository, 56.dp),
                                        subtitle = album.artist,
                                        actions = libraryDeleteActions(canDelete, albumDelete::open),
                                    ) { playback.add(it) }
                                },
                            )
                        }
                        trackList(
                            playback, downloads, trackDownloads, onPlaylistAdd, covers, loaded.client,
                            allowDownload = !loaded.offline, onDetail = onDetail,
                        )
                    }
                    null -> {
                        savedPin?.let { pin ->
                            fullWidth("saved-heading") {
                                if (kind != DetailKind.ARTIST) ScreenHeading(pin.title)
                                PlayActions(
                                    playback.canStart, playback::start,
                                    title = pin.title.takeIf { kind == DetailKind.ARTIST },
                                    download = {
                                        DownloadButton(pin, downloads, covers, loaded.client,
                                            allowDownload = !loaded.offline, iconOnly = true)
                                    },
                                )
                            }
                        }
                        emptyMessage(R.string.library_no_tracks)
                    }
                }
            }
        }
    }
    // Keep the album while the sheet is open, even when a reload drops the page.
    val loadedAlbum = (loaded?.data as? LibraryDetail.AlbumPage)?.album
    val lastAlbum = remember(id) { mutableStateOf<AlbumView?>(null) }
    SideEffect { if (loadedAlbum != null) lastAlbum.value = loadedAlbum }
    val deletedAlbum = loadedAlbum ?: lastAlbum.value
    if (albumDelete.visible && deletedAlbum != null && !id.isPhoneId()) {
        val count = deletedAlbum.trackList.size
        LibraryDeleteSheet(
            deletes, LibraryDeletes.albumKey(deletedAlbum.id),
            title = R.string.library_delete_album_title,
            message = pluralStringResource(R.plurals.library_delete_album_message, count, count, deletedAlbum.name),
            description = stringResource(R.string.library_delete_description, deletedAlbum.name),
            onDismiss = albumDelete::dismiss,
            delete = { deletes.deleteAlbum(deletedAlbum.id, deletedAlbum.name, deletedAlbum.trackList.map { it.id }) },
            onDeleted = onAlbumDeleted,
        )
    }
}
