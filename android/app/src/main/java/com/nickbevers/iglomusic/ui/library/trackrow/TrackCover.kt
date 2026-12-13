package com.nickbevers.iglomusic.ui.library.trackrow

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader

@Composable
internal fun trackCover(
    covers: CoverLoader,
    client: LibraryClient?,
    albumId: String?,
    offline: OfflineRepository,
    size: Dp = 48.dp,
): @Composable () -> Unit = remember(covers, client, albumId, offline, size) {
    {
        AlbumCover(
            covers, client, albumId?.takeIf(String::isNotBlank), null, Modifier.width(size),
            offline = offline, shape = RoundedCornerShape(6.dp),
        )
    }
}
