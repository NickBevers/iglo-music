package com.nickbevers.iglomusic.offline.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface CoverDao {
    @Query("SELECT * FROM cover WHERE state = 'QUEUED' ORDER BY albumId, size LIMIT 1")
    suspend fun nextQueued(): CoverEntity?

    @Query("SELECT * FROM cover WHERE albumId = :albumId AND size = :size")
    suspend fun find(albumId: String, size: Int): CoverEntity?

    @Query("UPDATE cover SET state = 'QUEUED' WHERE state = 'RUNNING'")
    suspend fun requeueRunning()

    @Query("UPDATE cover SET state = 'FAILED' WHERE state IN ('QUEUED', 'RUNNING')")
    suspend fun failPending()

    @Query("UPDATE cover SET state = 'QUEUED' WHERE albumId = :albumId AND state = 'FAILED'")
    suspend fun retryFailed(albumId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(covers: List<CoverEntity>)

    @Update
    suspend fun update(cover: CoverEntity): Int

    @Query("SELECT * FROM cover WHERE NOT EXISTS (SELECT 1 FROM track WHERE albumId = cover.albumId)")
    suspend fun unused(): List<CoverEntity>

    @Query("DELETE FROM cover WHERE NOT EXISTS (SELECT 1 FROM track WHERE albumId = cover.albumId)")
    suspend fun deleteUnused()
}
