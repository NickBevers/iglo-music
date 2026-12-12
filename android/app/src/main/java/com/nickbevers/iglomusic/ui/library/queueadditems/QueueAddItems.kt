package com.nickbevers.iglomusic.ui.library.queueadditems

import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R

@Composable
internal fun QueueAddItems(onAdd: (Boolean) -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.local_play_next)) },
        onClick = { onAdd(true) },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.local_add_to_queue)) },
        onClick = { onAdd(false) },
    )
}
