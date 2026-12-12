package com.nickbevers.iglomusic.ui.downloads.downloadsyncstatus

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.sync.SyncResult
import com.nickbevers.iglomusic.offline.sync.message
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlinx.coroutines.delay

@Composable
internal fun DownloadSyncStatus(downloads: DownloadsViewModel) {
    val sync by downloads.syncStatus.collectAsStateWithLifecycle()
    val result = sync.record.result
    val relative = sync.record.lastGoodAt?.let { syncAge(it) }
    val label = when {
        sync.running -> R.string.download_sync_running
        result != null -> result.message(sync.record.pausedAfterProgress)
        else -> R.string.download_sync_pending
    }
    val announcement = if (!sync.running && sync.announceResult) {
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    } else Modifier
    Row(
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
                Text(
                    stringResource(label),
                    modifier = announcement,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (relative != null && !sync.running && result == SyncResult.OK) {
                    Text(
                        relative,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (relative != null && !sync.running && result != SyncResult.OK) {
                Text(
                    stringResource(R.string.download_sync_last_good, relative),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        TextButton(onClick = downloads::syncNow, enabled = !sync.running) {
            Text(stringResource(R.string.download_sync_now))
        }
    }
}

@Composable
private fun syncAge(lastGood: Long): String {
    val now by produceState(System.currentTimeMillis(), lastGood) {
        while (true) {
            value = System.currentTimeMillis()
            val age = (value - lastGood).coerceAtLeast(0)
            delay(DateUtils.MINUTE_IN_MILLIS - age % DateUtils.MINUTE_IN_MILLIS)
        }
    }
    return formatSyncAge(lastGood, now, stringResource(R.string.download_sync_just_now)) { then, current ->
        DateUtils.getRelativeTimeSpanString(
            then, current, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
        ).toString()
    }
}

internal fun formatSyncAge(
    lastGood: Long,
    now: Long,
    justNow: String,
    formatRelative: (Long, Long) -> String,
): String = if (now - lastGood < DateUtils.MINUTE_IN_MILLIS) justNow else formatRelative(lastGood, now)
