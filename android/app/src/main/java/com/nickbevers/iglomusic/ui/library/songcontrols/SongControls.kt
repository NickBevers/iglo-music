package com.nickbevers.iglomusic.ui.library.songcontrols

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.SongSort

@Composable
internal fun SongControls(
    sort: SongSort,
    onSort: (SongSort) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = stringResource(sort.label)
    val description = stringResource(R.string.library_song_sort, label)
    Box {
        TextButton(
            onClick = { expanded = true },
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
        ) {
            Icon(painterResource(R.drawable.ic_library_sort), null, Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text(label, Modifier.clearAndSetSemantics {})
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SongSort.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option.label)) },
                    onClick = {
                        expanded = false
                        onSort(option)
                    },
                )
            }
        }
    }
}

@get:StringRes
private val SongSort.label: Int
    get() = when (this) {
        SongSort.TITLE -> R.string.library_song_sort_title
        SongSort.ARTIST -> R.string.library_song_sort_artist
        SongSort.ALBUM -> R.string.library_song_sort_album
    }
