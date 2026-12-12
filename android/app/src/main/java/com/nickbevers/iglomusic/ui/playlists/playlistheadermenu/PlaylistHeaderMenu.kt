package com.nickbevers.iglomusic.ui.playlists.playlistheadermenu

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.library.queueadditems.QueueAddItems

@Composable
internal fun PlaylistHeaderMenu(
    name: String,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onQueueAdd: ((Boolean) -> Unit)?,
) {
    var open by remember(name) { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { open = true },
            enabled = onRename != null || onDelete != null || onQueueAdd != null,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(painterResource(R.drawable.ic_download_more), stringResource(R.string.playlist_more, name))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onQueueAdd != null) {
                QueueAddItems { next ->
                    open = false
                    onQueueAdd(next)
                }
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.playlist_rename)) },
                enabled = onRename != null,
                onClick = {
                    open = false
                    onRename?.invoke()
                },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(R.string.playlist_delete),
                        color = if (onDelete == null) androidx.compose.ui.graphics.Color.Unspecified
                            else MaterialTheme.colorScheme.error,
                    )
                },
                enabled = onDelete != null,
                onClick = {
                    open = false
                    onDelete?.invoke()
                },
            )
        }
    }
}
