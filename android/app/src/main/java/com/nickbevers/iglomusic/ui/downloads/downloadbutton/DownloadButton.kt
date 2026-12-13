package com.nickbevers.iglomusic.ui.downloads.downloadbutton

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.PinState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.downloadmenu.DownloadMenu
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.DownloadStatusLabel
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.announcement
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.status
import com.nickbevers.iglomusic.ui.downloads.label
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun DownloadButton(
    item: PinEntity,
    downloads: DownloadsViewModel,
    covers: CoverLoader,
    client: LibraryClient? = null,
    allowDownload: Boolean = true,
) {
    val progress = remember(downloads, item.kind, item.key) { downloads.repository.state(item.kind, item.key) }
    val state by progress.collectAsStateWithLifecycle(null)
    val current = state ?: return
    if (!allowDownload && current == PinState.None) return
    val busy by downloads.busy.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    val status = current.status()
    val announcement = if (current == PinState.None) null else status.announcement()
    val description = if (current == PinState.None) {
        stringResource(R.string.download_action_description, stringResource(item.kind.label), item.title)
    } else {
        stringResource(R.string.download_menu_description, item.title)
    }

    Box {
        FilledTonalButton(
            onClick = { if (current == PinState.None) downloads.pin(item) else expanded = true },
            enabled = (item.kind to item.key) !in busy,
            shape = IgloRadii.full,
            contentPadding = PaddingValues(horizontal = IgloSpacing.md, vertical = IgloSpacing.sm),
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics {
                contentDescription = description
                if (announcement != null) stateDescription = announcement
                liveRegion = LiveRegionMode.Polite
            },
        ) {
            DownloadStatusLabel(status)
        }
        if (current != PinState.None) {
            DownloadMenu(
                item, downloads, covers, client, current, expanded, { expanded = false },
                refreshLabel = R.string.retry_action.takeIf { allowDownload && current is PinState.Failed },
            )
        }
    }
}
