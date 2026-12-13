package com.nickbevers.iglomusic.ui.library.songcontrols

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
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
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.itemsheet.ItemSheet

@Composable
internal fun SongControls(
    sort: SongSort,
    onSort: (SongSort) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = stringResource(sort.label)
    val description = stringResource(R.string.library_song_sort, label)
    TextButton(
        onClick = { expanded = true },
        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
    ) {
        Icon(painterResource(R.drawable.ic_library_sort), null, Modifier.size(18.dp))
        Spacer(Modifier.size(6.dp))
        Text(label, Modifier.clearAndSetSemantics {})
    }
    if (expanded) {
        ItemSheet(
            stringResource(R.string.item_sort_songs), { expanded = false },
            tiles = SongSort.entries.map { option -> ItemAction(option.label, option.icon, run = { onSort(option) }) },
        )
    }
}

@get:StringRes
private val SongSort.label: Int
    get() = when (this) {
        SongSort.TITLE -> R.string.library_song_sort_title
        SongSort.ARTIST -> R.string.library_song_sort_artist
        SongSort.ALBUM -> R.string.library_song_sort_album
    }

private val SongSort.icon: Int
    get() = when (this) {
        SongSort.TITLE -> R.drawable.ic_library_sort
        SongSort.ARTIST -> R.drawable.ic_menu_avatar
        SongSort.ALBUM -> R.drawable.ic_download_album
    }
