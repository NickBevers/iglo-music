package com.nickbevers.iglomusic.ui.downloads.downloadmenu

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.PinState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheet
import com.nickbevers.iglomusic.ui.confirmationsheet.rememberConfirmationSheetState
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.announcement
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.status
import com.nickbevers.iglomusic.ui.downloads.label
import com.nickbevers.iglomusic.ui.downloads.rememberPinnedTracks
import com.nickbevers.iglomusic.ui.home.homeplaylistcover.HomePlaylistCover
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.itemsheet.ItemSheet
import com.nickbevers.iglomusic.ui.library.trackrow.trackCover

@Composable
internal fun DownloadMenu(
    item: PinEntity,
    downloads: DownloadsViewModel,
    covers: CoverLoader,
    client: LibraryClient?,
    state: PinState?,
    expanded: Boolean,
    onDismiss: () -> Unit,
    @StringRes refreshLabel: Int? = null,
) {
    val removal = rememberConfirmationSheetState(item.kind, item.key)
    if (expanded) {
        val pinned = rememberPinnedTracks(item.takeUnless { it.kind == PinKind.ALBUM })
        val albumIds = remember(pinned) { pinned.map { it.albumId }.filter(String::isNotBlank).distinct() }
        val cover = if (item.kind == PinKind.PLAYLIST) {
            @Composable { HomePlaylistCover(albumIds, covers, client, downloads.repository) }
        } else {
            val albumId = if (item.kind == PinKind.ALBUM) item.key else albumIds.firstOrNull()
            trackCover(covers, client, albumId, downloads.repository, 56.dp)
        }
        val status = state?.takeUnless { it == PinState.None || it == PinState.Done }?.status()?.announcement()
        ItemSheet(
            item.title, onDismiss,
            subtitle = item.subtitle?.takeIf(String::isNotBlank) ?: stringResource(item.kind.label),
            downloaded = state == PinState.Done,
            cover = cover,
            actions = buildList {
                if (refreshLabel != null) {
                    add(ItemAction(refreshLabel, R.drawable.ic_remote_retry, status, run = { downloads.refresh(item) }))
                }
                add(
                    ItemAction(
                        R.string.download_remove, R.drawable.ic_sheet_delete, status.takeIf { refreshLabel == null },
                        destructive = true, run = removal::open,
                    ),
                )
            },
        )
    }

    if (removal.visible) {
        ConfirmationSheet(
            title = R.string.download_remove,
            message = stringResource(R.string.download_remove_message, item.title),
            label = R.string.download_remove,
            description = stringResource(R.string.download_remove_description, item.title),
            onDismiss = removal::dismiss,
            onConfirm = { removal.confirm { downloads.remove(item) } },
        )
    }
}
