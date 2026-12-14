package com.nickbevers.iglomusic.ui.downloads.downloadsummary

import android.net.ConnectivityManager
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.downloads.downloadSpaceText
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.unmeteredNetwork
import com.nickbevers.iglomusic.ui.downloads.waitingForWifi
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

// One short line under the heading. The space used and the sync state live in Settings.
@Composable
internal fun DownloadSummary(
    downloads: DownloadsViewModel,
    @Suppress("UNUSED_PARAMETER") doneSongs: Int,
) {
    val context = LocalContext.current
    val network = remember(context) { context.getSystemService(ConnectivityManager::class.java).unmeteredNetwork() }
    val unmetered by network.collectAsStateWithLifecycle(null)
    val allowMobileData by downloads.downloadOnMobileData.collectAsStateWithLifecycle()
    val songCount by downloads.downloadedSongCount.collectAsStateWithLifecycle(initialValue = null)
    val hasPendingPins by downloads.repository.hasPendingPins.collectAsStateWithLifecycle(false)
    Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
        songCount?.let { count ->
            Text(
                pluralStringResource(R.plurals.download_count, count, count),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (unmetered?.let { waitingForWifi(hasPendingPins, allowMobileData, it) } == true) {
            Text(
                stringResource(R.string.download_waiting_for_wifi),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun DownloadSpaceUsed(downloads: DownloadsViewModel) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val spaceUsed by downloads.repository.spaceUsed.collectAsStateWithLifecycle(null)
    spaceUsed?.let { bytes ->
        Text(
            downloadSpaceText(
                bytes,
                { Formatter.formatFileSize(context, it) },
                { resources.getString(R.string.download_space_used, it) },
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
