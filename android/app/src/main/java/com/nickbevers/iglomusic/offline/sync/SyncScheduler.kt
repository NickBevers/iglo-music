package com.nickbevers.iglomusic.offline.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import java.util.concurrent.TimeUnit

internal class SyncScheduler(context: Context) {
    private val work by lazy { WorkManager.getInstance(context.applicationContext) }

    fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .build()
        work.enqueueUniquePeriodicWork("offline-sync", ExistingPeriodicWorkPolicy.KEEP, request)
    }

    suspend fun syncNow() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>().build()
        work.enqueueUniqueWork("offline-sync-now", ExistingWorkPolicy.KEEP, request).await()
    }
}
