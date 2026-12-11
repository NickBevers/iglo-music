package com.nickbevers.iglomusic.ui.library.trackdownloadmenu

import com.nickbevers.iglomusic.ui.downloads.TrackDownloads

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
