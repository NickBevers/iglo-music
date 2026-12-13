package com.nickbevers.iglomusic.ui.playlists.playlistheadermenu

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.itemsheet.ItemSheet
import com.nickbevers.iglomusic.ui.itemsheet.queueAddActions

@Composable
internal fun PlaylistHeaderMenu(
    name: String,
    menu: MutableState<Boolean>,
    cover: @Composable () -> Unit,
    downloaded: Boolean,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onQueueAdd: ((Boolean) -> Unit)?,
) {
    var open by menu
    IconButton(
        onClick = { open = true },
        enabled = onRename != null || onDelete != null || onQueueAdd != null,
    ) {
        Icon(painterResource(R.drawable.ic_download_more), stringResource(R.string.playlist_more, name))
    }
    if (open) {
        ItemSheet(
            name, { open = false }, downloaded = downloaded, cover = cover,
            tiles = queueAddActions(onQueueAdd),
            actions = listOf(
                ItemAction(R.string.playlist_rename, R.drawable.ic_item_edit, run = onRename),
                ItemAction(R.string.playlist_delete, R.drawable.ic_sheet_delete, destructive = true, run = onDelete),
            ),
        )
    }
}
