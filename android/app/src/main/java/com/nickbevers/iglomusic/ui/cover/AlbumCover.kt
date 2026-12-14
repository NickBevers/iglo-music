package com.nickbevers.iglomusic.ui.cover

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun AlbumCover(
    loader: CoverLoader?,
    client: LibraryClient?,
    albumId: String?,
    description: String?,
    modifier: Modifier = Modifier,
    offline: OfflineRepository? = null,
    shape: Shape = RoundedCornerShape(IgloRadii.sm),
    showPlaceholder: Boolean = true,
) {
    val label = if (description == null) Modifier else Modifier.semantics {
        contentDescription = description
    }
    // The placeholder sits on raisedHover, a step darker than the white rows and cards, so a
    // missing cover still reads as a tile.
    val background = if (showPlaceholder) Modifier.background(LocalIgloColors.current.raisedHover) else Modifier
    BoxWithConstraints(
        modifier.aspectRatio(1f).clip(shape).then(background).then(label),
        contentAlignment = Alignment.Center,
    ) {
        val pixels = with(LocalDensity.current) { maxWidth.roundToPx() }
        val bitmap = if (albumId == null || loader == null) null else key(client, albumId, pixels, offline) {
            val image by produceState(loader.cached(client, albumId, pixels, offline != null)) {
                value = loader.load(client, albumId, pixels, offline)
            }
            image
        }
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (showPlaceholder) {
            Icon(
                painterResource(R.drawable.ic_iglo_mark),
                contentDescription = null,
                modifier = Modifier.fillMaxWidth(0.46f).aspectRatio(1f),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.34f),
            )
        }
    }
}
