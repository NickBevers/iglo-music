package com.nickbevers.iglomusic.offline.download

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.offline.db.DownloadProgress

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo =
        downloadForegroundInfo(applicationContext, DownloadProgress(0, 0))

    override suspend fun doWork(): Result {
        val engine = (applicationContext as IgloMusicApplication).downloadEngine
        var shown: DownloadProgress? = null
        val outcome = engine.run { progress ->
            if (shown != progress) {
                setForeground(downloadForegroundInfo(applicationContext, progress))
                shown = progress
            }
        }
        return when (outcome) {
            DownloadEngine.Outcome.FINISHED -> Result.success()
            DownloadEngine.Outcome.RETRY -> Result.retry()
        }
    }
}
