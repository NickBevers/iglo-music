package com.nickbevers.iglomusic.offline.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Upsert

data class DownloadedTrack(@Embedded val track: TrackEntity, val downloadedAt: Long)

@Dao
interface TrackDao {
    @Query("""
        SELECT track.*, download.updatedAt AS downloadedAt
        FROM track JOIN download ON download.trackId = track.id
        WHERE download.state = 'DONE'
    """)
    suspend fun downloaded(): List<DownloadedTrack>

    @Query("SELECT * FROM track WHERE id = :id")
    suspend fun find(id: String): TrackEntity?

    @Query("SELECT id FROM track WHERE albumArtist IS NULL OR disc IS NULL ORDER BY id")
    suspend fun idsMissingMoveTags(): List<String>

    @Query("""
        UPDATE track SET albumArtist = :albumArtist, disc = :disc
        WHERE id = :id AND (albumArtist IS NULL OR disc IS NULL)
    """)
    suspend fun fillMoveTags(id: String, albumArtist: String, disc: Int)

    @Query("SELECT id FROM track WHERE genre IS NULL OR year IS NULL ORDER BY id")
    suspend fun idsMissingBrowseTags(): List<String>

    @Query("""
        UPDATE track SET genre = :genre, year = :year
        WHERE id = :id AND (genre IS NOT :genre OR year IS NOT :year)
    """)
    suspend fun saveBrowseTags(id: String, genre: String, year: Int)

    @Upsert
    suspend fun upsert(tracks: List<TrackEntity>)

    @Query("""
        SELECT track.* FROM track JOIN download ON download.trackId = track.id
        WHERE download.state IN ('QUEUED', 'RUNNING', 'FAILED')
            AND track.albumArtist IS NOT NULL AND track.disc IS NOT NULL
            AND EXISTS (SELECT 1 FROM pin_track WHERE trackId = track.id)
    """)
    suspend fun awaitingDownload(): List<TrackEntity>

    @Query("SELECT * FROM track WHERE NOT EXISTS (SELECT 1 FROM pin_track WHERE trackId = track.id)")
    suspend fun unused(): List<TrackEntity>

    @Query("DELETE FROM track WHERE NOT EXISTS (SELECT 1 FROM pin_track WHERE trackId = track.id)")
    suspend fun deleteUnused()
}
