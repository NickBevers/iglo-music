package com.nickbevers.iglomusic.ui.library.trackdownloadmenu

import com.nickbevers.iglomusic.ui.upload.uploadActions
import com.nickbevers.iglomusic.ui.upload.uploadFailure
import com.nickbevers.iglomusic.offline.phone.isPhoneId
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryDeletes
import com.nickbevers.iglomusic.offline.PinState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheet
import com.nickbevers.iglomusic.ui.confirmationsheet.rememberConfirmationSheetState
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.announcement
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.status
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.itemsheet.ItemSheet
import com.nickbevers.iglomusic.ui.itemsheet.itemSubtitle
import com.nickbevers.iglomusic.ui.itemsheet.queueAddActions
import com.nickbevers.iglomusic.ui.itemsheet.saveToPlaylistAction
import com.nickbevers.iglomusic.ui.itemsheet.songDetailActions
import com.nickbevers.iglomusic.ui.librarydelete.LibraryDeleteSheet
import com.nickbevers.iglomusic.ui.librarydelete.libraryDeleteActions
import com.nickbevers.iglomusic.ui.librarydelete.rememberLibraryDeletes

@Composable
internal fun TrackDownloadMenu(
    id: String,
    title: String,
    artist: String?,
    album: String?,
    downloads: DownloadsViewModel,
    state: TrackDownloads?,
    menuState: MutableState<Boolean>,
    cover: @Composable () -> Unit,
    onQueueAdd: ((Boolean) -> Unit)?,
    onPlaylistAdd: (() -> Unit)?,
    showRefresh: Boolean = false,
    onOpenAlbum: (() -> Unit)? = null,
    onOpenArtist: (() -> Unit)? = null,
    showDownloadActions: Boolean = true,
    allowDownload: Boolean = true,
    downloaded: Boolean = state?.downloadedIds?.contains(id) == true,
    showButton: Boolean = true,
    extraItems: List<ItemAction> = emptyList(),
) {
    var expanded by menuState
    val removal = rememberConfirmationSheetState(id)
    val libraryDelete = rememberConfirmationSheetState(id, "library")
    val deletes = rememberLibraryDeletes()
    val action = if (showDownloadActions) state?.actionFor(id) else null
    val item = PinEntity(PinKind.SONG, id, title, artist, 0, null)
    if (showButton) {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.download_song_more, title), Modifier.size(20.dp))
        }
    }
    if (expanded && id.isPhoneId()) {
        ItemSheet(
            title, { expanded = false }, itemSubtitle(artist, album), cover = cover,
            tiles = queueAddActions(onQueueAdd) + uploadActions(listOf(id)),
            actions = uploadFailure(id) + songDetailActions(onOpenAlbum, onOpenArtist) + extraItems,
        )
        return
    }
    if (expanded) {
        val pin by remember(downloads, id) { downloads.repository.state(PinKind.SONG, id) }
            .collectAsStateWithLifecycle(null)
        val progress = pin?.takeUnless { it == PinState.None || it == PinState.Done }?.status()?.announcement()
        val ownerInfo = when (action) {
            is SongDownloadAction.DownloadedWith -> stringResource(R.string.download_song_kept_by, action.owner)
            is SongDownloadAction.Remove -> action.owner?.let { stringResource(R.string.download_song_stays_with, it) }
            else -> null
        }
        ItemSheet(
            title, { expanded = false }, itemSubtitle(artist, album), downloaded, cover,
            tiles = queueAddActions(onQueueAdd) + saveToPlaylistAction(onPlaylistAdd),
            actions = songDownloadItems(
                action, allowDownload, showRefresh, state != null && (PinKind.SONG to id) !in state.busy,
                ownerInfo, progress,
                onDownload = { downloads.pin(item) },
                onRefresh = { downloads.refresh(item) },
                onRemove = {
                    if ((action as? SongDownloadAction.Remove)?.owner == null) removal.open()
                    else downloads.removeSong(item, allowFileRemoval = false)
                },
            ) + songDetailActions(onOpenAlbum, onOpenArtist) + extraItems +
                libraryDeleteActions(deletes.available(id), libraryDelete::open),
        )
    }
    if (libraryDelete.visible && !id.isPhoneId()) {
        LibraryDeleteSheet(
            deletes, LibraryDeletes.trackKey(id),
            title = R.string.library_delete_song_title,
            message = stringResource(R.string.library_delete_song_message, title),
            description = stringResource(R.string.library_delete_description, title),
            onDismiss = libraryDelete::dismiss,
            delete = { deletes.deleteTrack(id, title) },
        )
    }
    if (removal.visible && action is SongDownloadAction.Remove) {
        ConfirmationSheet(
            title = R.string.download_remove,
            message = action.owner?.let { stringResource(R.string.download_song_stays_with, it) }
                ?: stringResource(R.string.download_song_remove_file, title),
            label = R.string.download_remove,
            description = stringResource(R.string.download_remove_description, title),
            onDismiss = removal::dismiss,
            onConfirm = { removal.confirm { downloads.removeSong(item, allowFileRemoval = action.owner == null) } },
        )
    }
}
