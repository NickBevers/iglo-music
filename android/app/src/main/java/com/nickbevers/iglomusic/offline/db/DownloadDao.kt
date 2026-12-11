package com.nickbevers.iglomusic.offline.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT trackId FROM download WHERE state = 'DONE'")
    fun observeDoneTrackIds(): Flow<List<String>>

    @Query("SELECT * FROM download WHERE trackId = :trackId")
    suspend fun find(trackId: String): DownloadEntity?

    @Query("SELECT * FROM download WHERE state = 'QUEUED' ORDER BY updatedAt, trackId LIMIT 1")
    suspend fun nextQueued(): DownloadEntity?

    @Query("UPDATE download SET state = 'QUEUED' WHERE state = 'RUNNING'")
    suspend fun requeueRunning()

    @Query("""
        UPDATE download SET state = 'FAILED', error = :reason, updatedAt = :timestamp
        WHERE state IN ('QUEUED', 'RUNNING')
    """)
    suspend fun failPending(reason: String, timestamp: Long)

    @Query("SELECT COUNT(*) FROM download WHERE state IN ('QUEUED', 'RUNNING')")
    suspend fun pendingCount(): Int

    @Upsert
    suspend fun upsert(download: DownloadEntity)

    @Update
    suspend fun update(download: DownloadEntity): Int
}

data class DownloadProgress(val done: Int, val total: Int)
