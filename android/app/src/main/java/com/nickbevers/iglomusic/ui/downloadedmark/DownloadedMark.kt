package com.nickbevers.iglomusic.ui.downloadedmark

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R

@Composable
internal fun DownloadedMark(modifier: Modifier = Modifier.size(14.dp)) {
    Icon(
        painterResource(R.drawable.ic_download_done),
        contentDescription = null,
        modifier = modifier,
        tint = MaterialTheme.colorScheme.primary,
    )
}
