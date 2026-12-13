package com.nickbevers.iglomusic.ui.library.trackdownloadmenu

import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction

internal sealed interface SongDownloadAction {
    data object Download : SongDownloadAction
    data object Downloaded : SongDownloadAction
    data class DownloadedWith(val owner: String) : SongDownloadAction
    data class Remove(val owner: String?) : SongDownloadAction
}

internal fun TrackDownloads.actionFor(id: String): SongDownloadAction {
    val owner = owners[id]
    return when {
        id in songPinIds -> SongDownloadAction.Remove(owner)
        id !in downloadedIds -> SongDownloadAction.Download
        owner != null -> SongDownloadAction.DownloadedWith(owner)
        else -> SongDownloadAction.Downloaded
    }
}

internal fun songDownloadItems(
    action: SongDownloadAction?,
    allowDownload: Boolean,
    showRefresh: Boolean,
    enabled: Boolean,
    ownerInfo: String? = null,
    progress: String? = null,
    onDownload: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
): List<ItemAction> = buildList {
    if (showRefresh && allowDownload) {
        add(ItemAction(R.string.download_refresh, R.drawable.ic_remote_retry, run = onRefresh.takeIf { enabled }))
    }
    when (action) {
        SongDownloadAction.Download -> if (allowDownload) {
            add(ItemAction(R.string.download_action, R.drawable.ic_tab_downloads, progress, run = onDownload.takeIf { enabled }))
        }
        is SongDownloadAction.DownloadedWith, SongDownloadAction.Downloaded ->
            add(ItemAction(R.string.download_done, R.drawable.ic_download_done, ownerInfo, run = null))
        is SongDownloadAction.Remove -> add(
            ItemAction(
                R.string.download_remove, R.drawable.ic_sheet_delete,
                detail = listOfNotNull(ownerInfo, progress).takeIf { it.isNotEmpty() }?.joinToString(". "),
                destructive = true, run = onRemove.takeIf { enabled },
            ),
        )
        null -> Unit
    }
}
