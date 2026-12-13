package com.nickbevers.iglomusic.ui.library.trackdownloadmenu

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheet
import com.nickbevers.iglomusic.ui.confirmationsheet.rememberConfirmationSheetState
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.library.queueadditems.QueueAddItems

@Composable
internal fun TrackDownloadMenu(
    id: String,
    title: String,
    artist: String?,
    downloads: DownloadsViewModel,
    state: TrackDownloads?,
    onQueueAdd: ((Boolean) -> Unit)?,
    onPlaylistAdd: (() -> Unit)?,
    showRefresh: Boolean = false,
    onOpenAlbum: (() -> Unit)? = null,
    showDownloadActions: Boolean = true,
    allowDownload: Boolean = true,
    menuState: MutableState<Boolean> = remember(id) { mutableStateOf(false) },
    anchor: (@Composable () -> Unit)? = null,
    extraItems: @Composable ColumnScope.() -> Unit = {},
) {
    var expanded by menuState
    val removal = rememberConfirmationSheetState(id)
    val item = PinEntity(PinKind.SONG, id, title, artist, 0, null)
    val action = if (showDownloadActions) state?.actionFor(id) else null
    Box {
        if (anchor == null) {
            IconButton(
                onClick = { expanded = true },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_download_more),
                    stringResource(R.string.download_song_more, title),
                )
            }
        } else anchor()
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (onOpenAlbum != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.local_open_album)) },
                    onClick = {
                        expanded = false
                        onOpenAlbum()
                    },
                )
            }
            if (onQueueAdd != null) {
                QueueAddItems { next ->
                    expanded = false
                    onQueueAdd(next)
                }
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.playlist_add_to)) },
                enabled = onPlaylistAdd != null,
                onClick = {
                    expanded = false
                    onPlaylistAdd?.invoke()
                },
            )
            val downloadActionsEnabled = state != null && (PinKind.SONG to id) !in state.busy
            if (showRefresh && allowDownload) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.download_refresh)) },
                    enabled = downloadActionsEnabled,
                    onClick = {
                        expanded = false
                        downloads.refresh(item)
                    },
                )
            }
            when (action) {
                SongDownloadAction.Download -> if (allowDownload) DropdownMenuItem(
                    text = { Text(stringResource(R.string.download_action)) },
                    enabled = downloadActionsEnabled,
                    onClick = {
                        expanded = false
                        downloads.pin(item)
                    },
                )
                is SongDownloadAction.DownloadedWith -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.download_song_kept_by, action.owner)) },
                    enabled = false,
                    onClick = {},
                )
                SongDownloadAction.Downloaded -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.download_done)) },
                    enabled = false,
                    onClick = {},
                )
                is SongDownloadAction.Remove -> DropdownMenuItem(
                    enabled = downloadActionsEnabled,
                    text = {
                        Column {
                            Text(stringResource(R.string.download_remove))
                            action.owner?.let {
                                Text(
                                    stringResource(R.string.download_song_stays_with, it),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        if (action.owner == null) removal.open() else downloads.removeSong(item, allowFileRemoval = false)
                    },
                )
                null -> Unit
            }
            extraItems()
        }
    }
    if (removal.visible && action is SongDownloadAction.Remove) {
        val message = if (action.owner == null) stringResource(R.string.download_song_remove_file, title)
        else stringResource(R.string.download_song_stays_with, action.owner)
        ConfirmationSheet(
            title = R.string.download_remove,
            message = message,
            label = R.string.download_remove,
            description = stringResource(R.string.download_remove_description, title),
            onDismiss = removal::dismiss,
            onConfirm = { removal.confirm { downloads.removeSong(item, allowFileRemoval = action.owner == null) } },
        )
    }
}
