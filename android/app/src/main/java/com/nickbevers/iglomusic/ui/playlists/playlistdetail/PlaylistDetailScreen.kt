package com.nickbevers.iglomusic.ui.playlists.playlistdetail

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.offline.PinState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.StoredPlaylist
import com.nickbevers.iglomusic.offline.playlists.playbackTrack
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.ui.albumgrid.AlbumGrid
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.albumgrid.fullWidthItems
import com.nickbevers.iglomusic.ui.albumgrid.emptyMessage
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.downloadbutton.DownloadButton
import com.nickbevers.iglomusic.ui.downloads.rememberPinnedTracks
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.home.homeplaylistcover.HomePlaylistCover
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.itemsheet.itemLongPress
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.detail.playactions.PlayActions
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel
import com.nickbevers.iglomusic.ui.playlists.playlistconflictnotice.PlaylistConflictNotice
import com.nickbevers.iglomusic.ui.library.queuemorebutton.QueueMoreButton
import com.nickbevers.iglomusic.ui.playlists.playlisttrackrow.PlaylistTrackRow
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlinx.coroutines.flow.map

@Composable
internal fun PlaylistDetailScreen(
    id: String,
    model: PlaylistViewModel,
    downloads: DownloadsViewModel,
    covers: CoverLoader,
    client: LibraryClient?,
    savedPin: PinEntity?,
    controller: PlaybackController,
    onQueueAdd: (QueueAddResult) -> Unit,
    onDetail: (DetailKind, String) -> Unit,
) {
    val summaries by model.summaries.collectAsStateWithLifecycle(emptyList())
    val localId = summaries.firstOrNull {
        val playlist = it.playlist
        playlist.localId == id || (savedPin != null &&
            (playlist.serverId == savedPin.key || (savedPin.localPlaylistId == null && playlist.name == savedPin.key)))
    }?.playlist?.localId ?: id
    val stored = remember(model, localId) { model.observe(localId).map(::DetailSnapshot) }
    val snapshot by stored.collectAsStateWithLifecycle(null)
    val copy = snapshot?.playlist?.takeUnless { it.playlist.deleted && it.playlist.conflict == null }
    val playlist = copy?.playlist
    val entries = remember(copy) { copy?.entries.orEmpty() }
    val pinned = rememberPinnedTracks(savedPin.takeIf { copy == null })
    val tracks = if (copy == null) pinned else remember(entries, playlist?.deleted) {
        if (playlist?.deleted == true) emptyList() else entries.map { it.playbackTrack() }
    }
    val playback = rememberPlaybackList(controller, tracks, onQueueAdd, PlayContext(PlayContextKind.PLAYLIST, localId))
    val trackDownloads by downloads.trackDownloads.collectAsStateWithLifecycle()
    val editable = playlist != null && playlist.conflict == null && !playlist.deleted
    val title = playlist?.name ?: savedPin?.title
    val menu = remember(localId) { mutableStateOf(false) }
    val hasMenu = playlist?.deleted != true && (editable || tracks.isNotEmpty())

    AlbumGrid {
        if (snapshot == null) return@AlbumGrid
        if (title == null) {
            fullWidth("playlist-heading") { ScreenHeading(stringResource(R.string.library_playlists)) }
            emptyMessage(R.string.playlist_no_longer_here)
            return@AlbumGrid
        }
        fullWidth("playlist-heading") {
            ScreenHeading(
                title,
                if (hasMenu) Modifier.itemLongPress(stringResource(R.string.playlist_more, title)) { menu.value = true }
                else Modifier,
            )
        }
        if (playlist?.deleted != true) {
            fullWidth("playlist-play-actions") {
                val pin = playlist?.let { PinEntity(PinKind.PLAYLIST, it.localId, title, null, 0, null) } ?: savedPin
                PlayActions(
                    playback.canStart, playback::start,
                    download = { if (pin != null) DownloadButton(pin, downloads, covers, client, iconOnly = true) },
                    more = {
                        val downloaded = if (pin != null && menu.value) {
                            val state = remember(pin.kind, pin.key) { downloads.repository.state(pin.kind, pin.key) }
                            state.collectAsStateWithLifecycle(null).value == PinState.Done
                        } else false
                        QueueMoreButton(
                            title, enabled = hasMenu,
                            menu = menu,
                            description = R.string.playlist_more,
                            cover = {
                                val albumIds = remember(tracks) {
                                    tracks.mapNotNull { it?.albumId?.takeIf(String::isNotBlank) }.distinct()
                                }
                                HomePlaylistCover(albumIds, covers, client, downloads.repository)
                            },
                            downloaded = downloaded,
                            actions = listOf(
                                ItemAction(
                                    R.string.playlist_rename, R.drawable.ic_item_edit,
                                    run = if (editable) ({ model.rename(playlist) }) else null,
                                ),
                                ItemAction(
                                    R.string.playlist_delete, R.drawable.ic_sheet_delete, destructive = true,
                                    run = if (editable) ({ model.delete(playlist) }) else null,
                                ),
                            ),
                            onQueueAdd = if (tracks.isNotEmpty()) ({ next -> playback.add(next) }) else null,
                        )
                    },
                )
            }
        }
        playlist?.conflict?.let { conflict ->
            fullWidth("playlist-conflict") { PlaylistConflictNotice(conflict) { model.conflict(playlist) } }
        }
        if (playlist?.deleted == true) return@AlbumGrid

        if (copy == null) {
            trackList(playback, downloads, trackDownloads, model::add, covers, client, showAlbum = true, onDetail = onDetail)
        } else {
            if (entries.isEmpty()) emptyMessage(R.string.library_no_tracks)
            val unavailable = entries.count { it.unavailable }
            if (unavailable > 0) {
                fullWidth("playlist-unavailable") {
                    Text(
                        pluralStringResource(R.plurals.library_missing_tracks, unavailable, unavailable),
                        Modifier.padding(bottom = IgloSpacing.md),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            fullWidthItems(entries, key = { it.entryId }) { entry ->
                PlaylistTrackRow(
                    entry, entries.size, playback, downloads, covers, client, trackDownloads, model, editable,
                    onMove = { down -> model.move(copy, entry.position, down) },
                    onRemove = { model.remove(copy, entry.position) },
                    onDetail = onDetail,
                )
            }
        }
    }
}

private data class DetailSnapshot(val playlist: StoredPlaylist?)
