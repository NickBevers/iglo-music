package com.nickbevers.iglomusic.ui.browsing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import com.nickbevers.iglomusic.offline.sync.SyncResult
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map

@Composable
internal fun LibrarySyncRefresh(downloads: DownloadsViewModel, refresh: () -> Unit) {
    val latest = rememberUpdatedState(refresh)
    LaunchedEffect(downloads) {
        downloads.syncStatus.map { it.record }.distinctUntilChanged().drop(1).collect { record ->
            when (record.result) {
                SyncResult.OK, SyncResult.LIBRARY_EMPTY, SyncResult.LIBRARY_SCANNING, SyncResult.LIBRARY_ERROR ->
                    latest.value()
                else -> Unit
            }
        }
    }
}
