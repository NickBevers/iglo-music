package com.nickbevers.iglomusic.ui.library.genrecard

import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.model.Genre
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun GenreCard(genre: Genre, onClick: () -> Unit) {
    val colors = LocalIgloColors.current
    Surface(
        onClick = onClick,
        modifier = Modifier.padding(bottom = IgloSpacing.sm),
        color = colors.card,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, colors.outline),
    ) {
        Column(
            Modifier.heightIn(min = 96.dp).padding(IgloSpacing.md),
            verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
        ) {
            Text(
                genre.name.ifBlank { stringResource(R.string.offline_library_unknown_genre) },
                style = MaterialTheme.typography.titleMedium,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // Songs and albums side by side, so the card reads as one line of facts under the name.
            Row(horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
                GenreCount(R.drawable.ic_music, R.plurals.library_track_count, genre.tracks)
                GenreCount(R.drawable.ic_disc, R.plurals.library_album_count, genre.albums)
            }
        }
    }
}

@Composable
private fun GenreCount(@DrawableRes icon: Int, @PluralsRes label: Int, count: Int) {
    val description = pluralStringResource(label, count, count)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = color)
        Text(
            stringResource(R.string.library_genre_count, count),
            style = MaterialTheme.typography.bodySmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
