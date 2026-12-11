package com.nickbevers.iglomusic.offline.download

interface DownloadScheduler {
    suspend fun enqueue()
    suspend fun cancelAll()
}

object NoOpDownloadScheduler : DownloadScheduler {
    override suspend fun enqueue() = Unit
    override suspend fun cancelAll() = Unit
}
