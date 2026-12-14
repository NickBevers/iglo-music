package com.nickbevers.iglomusic.ui.library.queuemorebutton

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalIconButton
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
import com.nickbevers.iglomusic.ui.itemsheet.ItemSheet
import com.nickbevers.iglomusic.ui.itemsheet.queueAddActions

@Composable
internal fun QueueMoreButton(
    title: String,
    enabled: Boolean,
    cover: @Composable () -> Unit,
    subtitle: String? = null,
    onQueueAdd: (Boolean) -> Unit,
) {
    var expanded by remember(title) { mutableStateOf(false) }
    FilledTonalIconButton(
        onClick = { expanded = true },
        modifier = Modifier.size(48.dp),
        enabled = enabled,
        shape = CircleShape,
    ) {
        Icon(painterResource(R.drawable.ic_download_more), stringResource(R.string.download_song_more, title))
    }
    if (expanded) {
        ItemSheet(title, { expanded = false }, subtitle, cover = cover, tiles = queueAddActions(onQueueAdd))
    }
}
