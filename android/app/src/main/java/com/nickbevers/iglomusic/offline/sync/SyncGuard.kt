package com.nickbevers.iglomusic.offline.sync

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.model.Status

internal class SyncPaused(val result: SyncResult) : Exception()

internal fun Status.requireSyncAvailable() {
    val blocked = when {
        tracks == 0 -> SyncResult.LIBRARY_EMPTY
        scanning -> SyncResult.LIBRARY_SCANNING
        error != null -> SyncResult.LIBRARY_ERROR
        else -> return
    }
    throw SyncPaused(blocked)
}

@StringRes
internal fun SyncResult.message(pausedAfterProgress: Boolean = false): Int = when (this) {
    SyncResult.UNREACHABLE -> R.string.download_sync_unreachable
    SyncResult.KEY_CHANGED -> R.string.library_key_changed
    SyncResult.TRUST_REQUIRED -> R.string.library_trust_required
    SyncResult.LIBRARY_EMPTY ->
        if (pausedAfterProgress) R.string.download_sync_empty_paused else R.string.download_sync_empty
    SyncResult.LIBRARY_SCANNING ->
        if (pausedAfterProgress) R.string.download_sync_scanning_paused else R.string.download_sync_scanning
    SyncResult.LIBRARY_ERROR ->
        if (pausedAfterProgress) R.string.download_sync_library_error_paused else R.string.download_sync_library_error
    SyncResult.ERROR -> R.string.download_sync_error
    SyncResult.OK -> R.string.download_sync_complete
}
