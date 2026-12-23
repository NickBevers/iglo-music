package com.nickbevers.iglomusic.offline.db

import androidx.room.Dao
import androidx.room.Embedded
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

data class PinCompletion(
    @Embedded val pin: PinEntity,
    val complete: Boolean,
)

data class TrackPinOwner(val trackId: String, val title: String)

data class SavedSong(
    val id: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val albumId: String?,
    val durationSec: Double?,
    val state: DownloadState?,
    val error: String?,
    val missingSince: Long?,
)

@Dao
interface PinDao {
    @Query("SELECT * FROM pin ORDER BY createdAt, kind, `key`")
    fun observePins(): Flow<List<PinEntity>>

    @Query("""
        SELECT pin_track.trackId, pin.title FROM pin_track
        JOIN pin ON pin.kind = pin_track.kind AND pin.`key` = pin_track.`key`
        WHERE pin_track.kind != 'SONG'
        ORDER BY pin.kind, pin.createdAt, pin.`key`
    """)
    fun observeTrackOwners(): Flow<List<TrackPinOwner>>

    @Query("""
        SELECT pin.title FROM pin_track
        JOIN pin ON pin.kind = pin_track.kind AND pin.`key` = pin_track.`key`
        WHERE pin_track.trackId = :trackId AND pin_track.kind != 'SONG'
        ORDER BY pin.kind, pin.createdAt, pin.`key`
        LIMIT 1
    """)
    suspend fun findTrackOwner(trackId: String): String?

    @Query("""
        SELECT pin.`key` AS id, COALESCE(track.title, pin.title) AS title,
            COALESCE(track.artist, pin.subtitle) AS artist, track.album, track.albumId, track.durationSec,
            download.state, download.error, pin.missingSince
        FROM pin
        LEFT JOIN pin_track ON pin_track.kind = pin.kind AND pin_track.`key` = pin.`key`
        LEFT JOIN track ON track.id = pin_track.trackId
        LEFT JOIN download ON download.trackId = track.id
        WHERE pin.kind = 'SONG'
        ORDER BY pin.createdAt, pin.`key`
    """)
    fun observeSavedSongs(): Flow<List<SavedSong>>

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

    @Query("""
        SELECT pin.*, COUNT(pin_track.trackId) = COUNT(CASE WHEN download.state = 'DONE' THEN 1 END) AS complete
        FROM pin
        LEFT JOIN pin_track ON pin_track.kind = pin.kind AND pin_track.`key` = pin.`key`
        LEFT JOIN download ON download.trackId = pin_track.trackId
        WHERE pin.kind != 'SONG'
        GROUP BY pin.kind, pin.`key`
        ORDER BY pin.createdAt, pin.kind, pin.`key`
    """)
    fun observeGroupCompletion(): Flow<List<PinCompletion>>

    @Query("SELECT EXISTS(SELECT 1 FROM pin)")
    suspend fun hasPins(): Boolean

    @Upsert
    suspend fun upsert(pin: PinEntity)

    @Query("DELETE FROM pin WHERE kind = :kind AND `key` = :key")
    suspend fun delete(kind: PinKind, key: String): Int

    @Query("DELETE FROM pin_track WHERE kind = :kind AND `key` = :key")
    suspend fun clearTracks(kind: PinKind, key: String)

    @Query("DELETE FROM pin_track WHERE trackId IN (:trackIds)")
    suspend fun forgetTracks(trackIds: List<String>)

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
