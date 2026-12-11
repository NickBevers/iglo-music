package com.nickbevers.iglomusic.ui.downloads

import android.net.ConnectivityManager
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.ui.downloads.downloadrow.DownloadRow
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlinx.coroutines.flow.Flow

@Composable
internal fun DownloadsScreen(downloads: DownloadsViewModel, scrollToTop: Flow<Unit>, onOpen: (PinEntity) -> Unit) {
    val pins by downloads.repository.pins.collectAsStateWithLifecycle(null)
    val scroll = rememberLazyListState()
    LaunchedEffect(scrollToTop, scroll) { scrollToTop.collect { scroll.requestScrollToItem(0) } }
    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(IgloSpacing.pageMargin),
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
    ) {
        item("heading") {
            ScreenHeading(stringResource(R.string.downloads_tab))
        }
        val saved = pins ?: return@LazyColumn
        if (saved.isEmpty()) {
            item("empty") {
                Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
                    Text(stringResource(R.string.download_empty), color = MaterialTheme.colorScheme.onSurface)
                    Text(stringResource(R.string.download_instructions), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            item("space") { DownloadSummary(downloads) }
            items(saved, key = { "${it.kind}:${it.key}" }) { pin ->
                DownloadRow(pin, downloads) { onOpen(pin) }
            }
        }
    }
}

@Composable
private fun DownloadSummary(downloads: DownloadsViewModel) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val network = remember(context) { context.getSystemService(ConnectivityManager::class.java).unmeteredNetwork() }
    val unmetered by network.collectAsStateWithLifecycle(null)
    val allowMobileData by downloads.downloadOnMobileData.collectAsStateWithLifecycle()
    val spaceUsed by downloads.repository.spaceUsed.collectAsStateWithLifecycle(null)
    val hasPendingPins by downloads.repository.hasPendingPins.collectAsStateWithLifecycle(false)
    Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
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
        if (unmetered?.let { waitingForWifi(hasPendingPins, allowMobileData, it) } == true) {
            Text(
                stringResource(R.string.download_waiting_for_wifi),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
