package com.nickbevers.iglomusic.offline.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.work.ForegroundInfo
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.DownloadProgress
import com.nickbevers.iglomusic.offline.offlinePreferences

object DownloadNotification {
    @Synchronized
    fun permissionForFirstPin(context: Context): String? {
        if (Build.VERSION.SDK_INT < 33) return null
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) return null
        val preferences = context.offlinePreferences()
        if (preferences.getBoolean("asked_download_notifications", false)) return null
        preferences.edit { putBoolean("asked_download_notifications", true) }
        return permission
    }
}

internal fun downloadForegroundInfo(context: Context, progress: DownloadProgress, upload: Boolean = false): ForegroundInfo {
    val channel = if (upload) "offline_uploads" else "offline_downloads"
    val title = context.getString(if (upload) R.string.upload_channel else R.string.offline_downloads_channel)
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(channel, title, NotificationManager.IMPORTANCE_LOW),
    )
    val notification = Notification.Builder(context, channel)
        .setSmallIcon(if (upload) android.R.drawable.stat_sys_upload else android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setContentText(
            if (progress.done < progress.total) {
                context.getString(if (upload) R.string.upload_progress else R.string.offline_downloads_progress, progress.done + 1, progress.total)
            } else {
                null
            },
        )
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(progress.total, progress.done, progress.done >= progress.total)
        .build()
    val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
    return ForegroundInfo(if (upload) 2202 else 2201, notification, type)
}
