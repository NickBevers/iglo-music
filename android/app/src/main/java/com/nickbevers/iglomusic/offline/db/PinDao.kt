package com.nickbevers.iglomusic.offline.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class PinProgress(
    val trackId: String?,
    val state: DownloadState?,
    val bytes: Long?,
    val error: String?,
)

@Dao
interface PinDao {
    @Query("SELECT * FROM pin ORDER BY createdAt, kind, `key`")
    fun observePins(): Flow<List<PinEntity>>

    @Query("SELECT * FROM pin WHERE kind = :kind AND `key` = :key")
    suspend fun find(kind: PinKind, key: String): PinEntity?

    @Query("""
        SELECT EXISTS(
            SELECT 1 FROM pin_track LEFT JOIN download ON download.trackId = pin_track.trackId
            GROUP BY pin_track.kind, pin_track.`key`
            HAVING COUNT(CASE WHEN download.state = 'DONE' THEN 1 END) < COUNT(*)
                AND COUNT(CASE WHEN download.state = 'FAILED' THEN 1 END) = 0
        )
    """)
    fun observePendingPins(): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM pin)")
    suspend fun hasPins(): Boolean

    @Upsert
    suspend fun upsert(pin: PinEntity)

    @Query("DELETE FROM pin WHERE kind = :kind AND `key` = :key")
    suspend fun delete(kind: PinKind, key: String): Int

    @Query("DELETE FROM pin_track WHERE kind = :kind AND `key` = :key")
    suspend fun clearTracks(kind: PinKind, key: String)

    @Insert
    suspend fun insertTracks(tracks: List<PinTrackEntity>)

    @Query(
        """
        SELECT track.* FROM pin_track JOIN track ON track.id = pin_track.trackId
        WHERE pin_track.kind = :kind AND pin_track.`key` = :key
        ORDER BY pin_track.position
        """,
    )
    suspend fun tracks(kind: PinKind, key: String): List<TrackEntity>

    @Query(
        """
        SELECT pin_track.trackId, download.state, download.bytes, download.error FROM pin
        LEFT JOIN pin_track ON pin_track.kind = pin.kind AND pin_track.`key` = pin.`key`
        LEFT JOIN download ON download.trackId = pin_track.trackId
        WHERE pin.kind = :kind AND pin.`key` = :key
        ORDER BY pin_track.position
        """,
    )
    fun observeProgress(kind: PinKind, key: String): Flow<List<PinProgress>>
}
