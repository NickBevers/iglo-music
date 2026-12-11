package com.nickbevers.iglomusic.offline

import android.content.Context
import androidx.core.content.edit
import com.nickbevers.iglomusic.offline.download.WorkManagerDownloadScheduler

class OfflineDownloadSettings internal constructor(context: Context) {
    private val preferences = context.offlinePreferences()
    internal val scheduler = WorkManagerDownloadScheduler(context) { downloadOnMobileData }

    val downloadOnMobileData: Boolean
        get() = preferences.getBoolean(MOBILE_DATA, false)

    suspend fun setDownloadOnMobileData(allowed: Boolean) {
        scheduler.replaceConstraints {
            if (downloadOnMobileData == allowed) return@replaceConstraints false
            preferences.edit { putBoolean(MOBILE_DATA, allowed) }
            true
        }
    }

    private companion object {
        const val MOBILE_DATA = "download_on_mobile_data"
    }
}

internal fun Context.offlinePreferences() = getSharedPreferences("offline_downloads", Context.MODE_PRIVATE)
