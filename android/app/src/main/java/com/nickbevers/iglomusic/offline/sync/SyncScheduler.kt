package com.nickbevers.iglomusic.offline.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class SyncScheduler(context: Context) {
    private val work by lazy { WorkManager.getInstance(context.applicationContext) }
    private val syncNow = SyncNowQueue(
        states = { work.getWorkInfosForUniqueWorkFlow(SYNC_NOW).first().map { it.state } },
        enqueue = { waitForNetwork ->
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
            if (waitForNetwork) request.setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            val policy = if (waitForNetwork) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
            work.enqueueUniqueWork(SYNC_NOW, policy, request.build()).await()
        },
    )

    fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .build()
        work.enqueueUniquePeriodicWork("offline-sync", ExistingPeriodicWorkPolicy.KEEP, request)
    }

    suspend fun syncNow() = syncNow.request(waitForNetwork = false)

    suspend fun syncAfterPlaylistEdit() = syncNow.request(waitForNetwork = true)
}

private const val SYNC_NOW = "offline-sync-now"

internal class SyncNowQueue(
    private val states: suspend () -> List<WorkInfo.State>,
    private val enqueue: suspend (waitForNetwork: Boolean) -> Unit,
) {
    private val requests = Mutex()

    suspend fun request(waitForNetwork: Boolean) = requests.withLock {
        // A follow-up is BLOCKED until its running prerequisite finishes.
        if (!waitForNetwork || states().none { it == WorkInfo.State.ENQUEUED || it == WorkInfo.State.BLOCKED }) {
            enqueue(waitForNetwork)
        }
    }
}
