package com.nickbevers.iglomusic.ui.library.queuemorebutton

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.library.queueadditems.QueueAddItems

@Composable
internal fun QueueMoreButton(title: String, enabled: Boolean, onQueueAdd: (Boolean) -> Unit) {
    var expanded by remember(title) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(painterResource(R.drawable.ic_download_more), stringResource(R.string.download_song_more, title))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            QueueAddItems { next ->
                expanded = false
                onQueueAdd(next)
            }
        }
    }
}
