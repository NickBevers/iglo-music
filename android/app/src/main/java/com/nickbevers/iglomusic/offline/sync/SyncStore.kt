package com.nickbevers.iglomusic.offline.sync

import android.content.Context
import androidx.core.content.edit

internal enum class SyncResult {
    OK, UNREACHABLE, ERROR, TRUST_REQUIRED, KEY_CHANGED, LIBRARY_EMPTY, LIBRARY_SCANNING, LIBRARY_ERROR,
}

internal data class SyncRecord(
    val lastFinishedAt: Long? = null,
    val result: SyncResult? = null,
    val lastGoodAt: Long? = null,
    val scanned: String? = null,
    val scanIncomplete: Boolean = false,
    val pausedAfterProgress: Boolean = false,
)

internal data class SyncState(
    val record: SyncRecord = SyncRecord(),
    val running: Boolean = false,
    val announceResult: Boolean = false,
)

internal interface SyncStore {
    fun read(): SyncRecord
    fun write(record: SyncRecord)
}

internal class PreferenceSyncStore(context: Context) : SyncStore {
    private val preferences = context.getSharedPreferences("offline_sync", Context.MODE_PRIVATE)

    override fun read(): SyncRecord = SyncRecord(
        lastFinishedAt = preferences.getLong("last_finished", 0).takeIf { it > 0 },
        result = SyncResult.entries.firstOrNull { it.name == preferences.getString("result", null) },
        lastGoodAt = preferences.getLong("last_good", 0).takeIf { it > 0 },
        scanned = preferences.getString("scanned", null),
        scanIncomplete = preferences.getBoolean("scan_incomplete", false),
        pausedAfterProgress = preferences.getBoolean("paused_after_progress", false),
    )

    override fun write(record: SyncRecord) {
        preferences.edit {
            putLong("last_finished", record.lastFinishedAt ?: 0)
            putString("result", record.result?.name)
            putLong("last_good", record.lastGoodAt ?: 0)
            putString("scanned", record.scanned)
            putBoolean("scan_incomplete", record.scanIncomplete)
            putBoolean("paused_after_progress", record.pausedAfterProgress)
        }
    }
}
