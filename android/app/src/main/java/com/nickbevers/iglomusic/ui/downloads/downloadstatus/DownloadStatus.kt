package com.nickbevers.iglomusic.ui.downloads.downloadstatus

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.PinState
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

internal sealed interface DownloadStatus {
    data class Label(@StringRes val text: Int, @DrawableRes val icon: Int) : DownloadStatus
    data class Progress(val done: Int, val total: Int, @StringRes val announcement: Int) : DownloadStatus {
        val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
    }
    data class Failure(val reason: String) : DownloadStatus
}

internal fun PinState.status(): DownloadStatus = when (this) {
    PinState.None -> DownloadStatus.Label(R.string.download_action, R.drawable.ic_tab_downloads)
    PinState.Unavailable -> DownloadStatus.Label(R.string.download_song_unavailable, R.drawable.ic_download_warning)
    PinState.Done -> DownloadStatus.Label(R.string.download_done, R.drawable.ic_download_done)
    is PinState.Queued -> DownloadStatus.Progress(
        done, total, if (total > 0) R.string.download_queued_announcement else R.string.download_song_queued,
    )
    is PinState.Downloading -> DownloadStatus.Progress(
        done, total, if (total > 0) R.string.download_progress_count else R.string.download_song_downloading,
    )
    is PinState.Failed -> DownloadStatus.Failure(reason)
}

@Composable
internal fun DownloadStatus.announcement(): String = when (this) {
    is DownloadStatus.Label -> stringResource(text)
    is DownloadStatus.Progress -> if (total > 0) {
        stringResource(announcement, done, total)
    } else {
        stringResource(announcement)
    }
    is DownloadStatus.Failure -> stringResource(R.string.download_failed_announcement, reason)
}

@Composable
internal fun DownloadStatusLabel(status: DownloadStatus) {
    val label = when (status) {
        is DownloadStatus.Label -> stringResource(status.text)
        is DownloadStatus.Progress -> if (status.total > 0) {
            stringResource(R.string.download_progress_count, status.done, status.total)
        } else {
            status.announcement()
        }
        is DownloadStatus.Failure -> status.reason
    }
    Row(
        Modifier.clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DownloadStatusIcon(status, Modifier.size(18.dp))
        Text(label, color = status.color(), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun DownloadStatusIcon(status: DownloadStatus, modifier: Modifier = Modifier) {
    when (status) {
        is DownloadStatus.Progress -> {
            val fraction = status.fraction
            val scheme = MaterialTheme.colorScheme
            Box(modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                val ring = Modifier.matchParentSize()
                if (fraction == null) {
                    CircularProgressIndicator(
                        modifier = ring,
                        color = scheme.primary,
                        trackColor = scheme.outline,
                        strokeWidth = 2.dp,
                    )
                } else {
                    CircularProgressIndicator(
                        progress = { fraction },
                        modifier = ring,
                        color = scheme.primary,
                        trackColor = scheme.outline,
                        strokeWidth = 2.dp,
                        gapSize = 0.dp,
                    )
                }
                Icon(
                    painterResource(R.drawable.ic_tab_downloads),
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = scheme.onSurface,
                )
            }
        }
        else -> Icon(
            painterResource(
                when (status) {
                    is DownloadStatus.Label -> status.icon
                    else -> R.drawable.ic_download_warning
                },
            ),
            contentDescription = null,
            modifier = modifier,
            tint = status.color(),
        )
    }
}

@Composable
private fun DownloadStatus.color() =
    if (this is DownloadStatus.Failure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
