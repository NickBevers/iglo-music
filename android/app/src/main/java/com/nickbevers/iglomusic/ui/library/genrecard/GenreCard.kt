package com.nickbevers.iglomusic.ui.library.genrecard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.Genre
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

private val genrePalette = listOf(
    Color(0xFF235E53),
    Color(0xFF8A3959),
    Color(0xFF454E91),
    Color(0xFF8E452B),
    Color(0xFF654084),
    Color(0xFF216580),
)

@Composable
internal fun GenreCard(
    genre: Genre,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository?,
    onClick: () -> Unit,
) {
    val name = genre.name.ifBlank { stringResource(R.string.offline_library_unknown_genre) }
    val counts = stringResource(
        R.string.library_track_subtitle,
        pluralStringResource(R.plurals.library_track_count, genre.tracks, genre.tracks),
        pluralStringResource(R.plurals.library_album_count, genre.albums, genre.albums),
    )
    Surface(
        onClick = onClick,
        modifier = Modifier.padding(bottom = IgloSpacing.sm).semantics { stateDescription = counts },
        color = genrePalette[Math.floorMod(genre.name.hashCode(), genrePalette.size)],
        contentColor = Color.White,
        shape = MaterialTheme.shapes.medium,
    ) {
        Box {
            if (genre.coverAlbumId != null) {
                AlbumCover(
                    covers, client, genre.coverAlbumId, null,
                    Modifier.align(Alignment.BottomEnd).offset(x = 8.dp, y = 12.dp).width(56.dp).rotate(20f),
                    offline,
                    showPlaceholder = false,
                )
            }
            Column(Modifier.padding(start = IgloSpacing.md, top = IgloSpacing.md, end = IgloSpacing.md)) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(52.dp))
            }
        }
    }
}
