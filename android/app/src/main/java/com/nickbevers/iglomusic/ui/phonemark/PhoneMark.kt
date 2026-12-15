package com.nickbevers.iglomusic.ui.phonemark

import com.nickbevers.iglomusic.IgloMusicApplication
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R

@Composable
internal fun PhoneMark(song: String? = null, modifier: Modifier = Modifier.size(16.dp)) {
    Icon(painterResource(R.drawable.ic_phone_song), stringResource(R.string.phone_only),
        modifier, tint = MaterialTheme.colorScheme.primary)
    if (song != null) {
        val app = LocalContext.current.applicationContext as IgloMusicApplication
        val ids by app.uploads.libraryIds.collectAsStateWithLifecycle()
        if (song in ids) {
            Icon(painterResource(R.drawable.ic_download_done), stringResource(R.string.upload_saved),
                Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}
