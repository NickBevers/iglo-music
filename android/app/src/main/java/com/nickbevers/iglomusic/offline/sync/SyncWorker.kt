package com.nickbevers.iglomusic.offline.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.nickbevers.iglomusic.IgloMusicApplication

internal class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as IgloMusicApplication).pinSync.run()
        return Result.success()
    }
}
