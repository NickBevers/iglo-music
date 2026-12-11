package com.nickbevers.iglomusic.offline.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class WorkManagerDownloadScheduler(
    context: Context,
    private val mobileDataAllowed: () -> Boolean,
) : DownloadScheduler {
    private val work by lazy { WorkManager.getInstance(context.applicationContext) }
    private val changes = Mutex()

    override suspend fun enqueue() = changes.withLock {
        schedule(ExistingWorkPolicy.APPEND_OR_REPLACE)
    }

    override suspend fun cancelAll() {
        changes.withLock { work.cancelUniqueWork(WORK_NAME).await() }
    }

    suspend fun replaceConstraints(change: () -> Boolean) = changes.withLock {
        withContext(NonCancellable) {
            if (change()) schedule(ExistingWorkPolicy.REPLACE)
        }
    }

    private suspend fun schedule(policy: ExistingWorkPolicy) {
        val network = if (mobileDataAllowed()) NetworkType.CONNECTED else NetworkType.UNMETERED
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(Constraints(requiredNetworkType = network))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        work.enqueueUniqueWork(WORK_NAME, policy, request).await()
    }

    private companion object {
        const val WORK_NAME = "offline-downloads"
    }
}
