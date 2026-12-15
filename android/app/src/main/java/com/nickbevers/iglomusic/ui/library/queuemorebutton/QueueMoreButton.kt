package com.nickbevers.iglomusic.ui.library.queuemorebutton

import com.nickbevers.iglomusic.ui.upload.uploadActions
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalIconButton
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
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.itemsheet.ItemSheet
import com.nickbevers.iglomusic.ui.itemsheet.queueAddActions

@Composable
internal fun QueueMoreButton(
    title: String,
    enabled: Boolean,
    cover: @Composable () -> Unit,
    subtitle: String? = null,
    menu: MutableState<Boolean> = remember(title) { mutableStateOf(false) },
    downloaded: Boolean = false,
    @StringRes description: Int = R.string.download_song_more,
    uploadIds: List<String> = emptyList(),
    actions: List<ItemAction> = emptyList(),
    onQueueAdd: ((Boolean) -> Unit)?,
) {
    var expanded by menu
    FilledTonalIconButton(
        onClick = { expanded = true },
        modifier = Modifier.size(48.dp),
        enabled = enabled,
        shape = CircleShape,
    ) {
        Icon(
            painterResource(R.drawable.ic_more_vert),
            stringResource(description, title),
            Modifier.size(20.dp),
        )
    }
    if (expanded) {
        ItemSheet(
            title, { expanded = false }, subtitle, downloaded, cover,
            tiles = queueAddActions(onQueueAdd) + uploadActions(uploadIds, all = true), actions = actions,
        )
    }
}
