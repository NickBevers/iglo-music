package com.nickbevers.iglomusic.ui.albumgrid.albumcard

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import com.nickbevers.iglomusic.ui.phonemark.PhoneMark
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.em
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloadedmark.DownloadedMark
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun AlbumCard(
    album: Album,
    client: LibraryClient?,
    covers: CoverLoader,
    offline: OfflineRepository?,
    downloaded: Boolean,
    onClick: () -> Unit,
) {
    val doneLabel = stringResource(R.string.download_done)
    val colors = LocalIgloColors.current
    Surface(
        onClick = onClick,
        modifier = Modifier.padding(bottom = IgloSpacing.sm).semantics {
            if (downloaded) stateDescription = doneLabel
        },
        color = colors.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, colors.outline),
    ) {
        Column(
            Modifier.padding(IgloSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
        ) {
            AlbumCover(
                covers, client, album.id.takeIf { album.cover != null || offline != null }, null,
                Modifier.fillMaxWidth(), offline,
            )
            // The mark sits inline after the title, so a long word keeps the full width.
            val mark: (@Composable () -> Unit)? = when {
                album.id.isPhoneId() -> { { PhoneMark(modifier = Modifier.fillMaxSize()) } }
                downloaded -> { { DownloadedMark(Modifier.fillMaxSize()) } }
                else -> null
            }
            Text(
                buildAnnotatedString {
                    append(album.name)
                    if (mark != null) {
                        append(" ")
                        appendInlineContent(MARK)
                    }
                },
                style = MaterialTheme.typography.titleSmall,
                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                inlineContent = mark?.let {
                    mapOf(MARK to InlineTextContent(Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter)) { it() })
                }.orEmpty(),
            )
            Text(
                album.artist,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val MARK = "mark"
