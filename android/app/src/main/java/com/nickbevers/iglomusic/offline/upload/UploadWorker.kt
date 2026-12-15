package com.nickbevers.iglomusic.offline.upload

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.offline.db.DownloadProgress
import com.nickbevers.iglomusic.offline.download.downloadForegroundInfo

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo() = downloadForegroundInfo(applicationContext, DownloadProgress(0, 0), upload = true)

    override suspend fun doWork(): Result {
        val engine = (applicationContext as IgloMusicApplication).uploads.engine
        val outcome = engine.run { setForeground(downloadForegroundInfo(applicationContext, it, upload = true)) }
        return if (outcome == UploadEngine.Outcome.RETRY) Result.retry() else Result.success()
    }
}
