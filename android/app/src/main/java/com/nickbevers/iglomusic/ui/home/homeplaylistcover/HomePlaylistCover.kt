package com.nickbevers.iglomusic.ui.home.homeplaylistcover

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader

@Composable
internal fun HomePlaylistCover(
    albumIds: List<String>,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
) {
    val shape = RoundedCornerShape(10.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape)) {
        val pixels = with(LocalDensity.current) { maxWidth.roundToPx() }
        val local = offline.takeIf { client == null }
        val images = key(albumIds, covers, client, pixels, local) {
            val result by produceState(emptyList<Bitmap>()) {
                value = playlistCoverImages(albumIds) { id -> covers.load(client, id, pixels, local) }
            }
            result
        }
        when (images.size) {
            0 -> AlbumCover(covers, null, null, null, Modifier.fillMaxSize(), shape = shape)
            1 -> Image(
                images.single().asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            )
            else -> Column(Modifier.fillMaxSize()) {
                for (row in images.chunked(2)) {
                    Row(Modifier.fillMaxWidth().weight(1f)) {
                        for (image in row) {
                            Image(
                                image.asImageBitmap(), null, Modifier.weight(1f).fillMaxHeight(),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                }
            }
        }
    }
}
