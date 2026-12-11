package com.nickbevers.iglomusic.ui.library.songcontrols

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.library.SongSort

@Composable
internal fun SongControls(
    sort: SongSort,
    onSort: (SongSort) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Box {
            TextButton(onClick = {
                focus.clearFocus()
                expanded = true
            }) {
                Text(stringResource(R.string.library_song_sort, stringResource(sort.label)))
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
}

@get:StringRes
private val SongSort.label: Int
    get() = when (this) {
        SongSort.TITLE -> R.string.library_song_sort_title
        SongSort.ARTIST -> R.string.library_song_sort_artist
        SongSort.ALBUM -> R.string.library_song_sort_album
    }
