package com.nickbevers.iglomusic.offline.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface TrackDao {
    @Query("SELECT * FROM track WHERE id = :id")
    suspend fun find(id: String): TrackEntity?

    @Upsert
    suspend fun upsert(tracks: List<TrackEntity>)

    @Query("SELECT * FROM track WHERE NOT EXISTS (SELECT 1 FROM pin_track WHERE trackId = track.id)")
    suspend fun unused(): List<TrackEntity>

    @Query("DELETE FROM track WHERE NOT EXISTS (SELECT 1 FROM pin_track WHERE trackId = track.id)")
    suspend fun deleteUnused()
}
