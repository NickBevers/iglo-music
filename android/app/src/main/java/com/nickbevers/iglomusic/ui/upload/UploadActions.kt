package com.nickbevers.iglomusic.ui.upload

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.UploadState
import com.nickbevers.iglomusic.offline.phone.isPhoneId
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction

@Composable
internal fun uploadActions(ids: List<String>, all: Boolean = false): List<ItemAction> {
    if (ids.isEmpty() || !ids.all { it.isPhoneId() }) return emptyList()
    val uploads = (LocalContext.current.applicationContext as IgloMusicApplication).uploads
    if (!uploads.paired()) return emptyList()
    val rows by uploads.rows.collectAsStateWithLifecycle()
    val available = ids.filter { id ->
        val row = rows[id]
        row?.libraryId == null && row?.uploadState != UploadState.QUEUED && row?.uploadState != UploadState.UPLOADING
    }
    if (available.isEmpty()) {
        val label = when {
            ids.any { rows[it]?.uploadState == UploadState.UPLOADING } -> R.string.upload_busy
            ids.any { rows[it]?.uploadState == UploadState.QUEUED } -> R.string.upload_queued
            else -> R.string.upload_saved
        }
        val icon = if (label == R.string.upload_saved) R.drawable.ic_download_done else R.drawable.ic_upload
        return listOf(ItemAction(label, icon, run = null))
    }
    val action = ItemAction(if (all) R.string.upload_all else R.string.upload_song, R.drawable.ic_upload) {
        uploads.enqueue(available)
    }
    return listOf(action)
}

@Composable
internal fun uploadFailure(id: String): List<ItemAction> {
    if (!id.isPhoneId()) return emptyList()
    val uploads = (LocalContext.current.applicationContext as IgloMusicApplication).uploads
    val rows by uploads.rows.collectAsStateWithLifecycle()
    val row = rows[id] ?: return emptyList()
    if (row.libraryId != null || row.uploadState in listOf(UploadState.UPLOADING, UploadState.QUEUED)) return emptyList()
    return listOf(ItemAction(row.uploadState.message, R.drawable.ic_download_warning, run = null))
}
