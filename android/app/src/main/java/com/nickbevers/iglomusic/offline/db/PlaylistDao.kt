package com.nickbevers.iglomusic.offline.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class StoredPlaylist(
    @Embedded val playlist: PlaylistEntity,
    @Relation(parentColumn = "localId", entityColumn = "localId")
    val rows: List<PlaylistEntryEntity>,
    @Relation(parentColumn = "localId", entityColumn = "localId")
    val remote: PlaylistRemoteEntity?,
) {
    val entries: List<PlaylistEntryEntity> get() = rows.filterNot { it.remote }.sortedBy { it.position }
    val remoteEntries: List<PlaylistEntryEntity> get() = rows.filter { it.remote }.sortedBy { it.position }
}

data class PlaylistSummary(
    @Embedded val playlist: PlaylistEntity,
    val trackCount: Int,
)

data class PlaylistPreview(
    val localId: String,
    val serverId: String?,
    val name: String,
    val updatedAt: Long,
    val albumId: String?,
    val downloadedAlbumId: String?,
    val artworkTrackIds: String? = null,
)

/** One song of a playlist, enough to tell whether the whole playlist is on the phone. */
data class PlaylistEntryTrack(
    val localId: String,
    val trackId: String,
    val unavailable: Boolean,
)

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlist ORDER BY name COLLATE NOCASE, localId")
    fun observeAll(): Flow<List<PlaylistEntity>>

    @Query("""
        SELECT playlist.*, (
            SELECT COUNT(*) FROM playlist_entry
            WHERE playlist_entry.localId = playlist.localId AND NOT remote AND NOT unavailable
        ) AS trackCount
        FROM playlist WHERE NOT deleted OR conflict IS NOT NULL
        ORDER BY name COLLATE NOCASE, localId
    """)
    fun observeSummaries(): Flow<List<PlaylistSummary>>

    @Query("""
        SELECT localId, serverId, name, updatedAt,
            (SELECT entry.albumId FROM playlist_entry AS entry
             WHERE entry.localId = playlist.localId AND NOT entry.remote AND NOT entry.unavailable
             ORDER BY entry.position LIMIT 1) AS albumId,
            (SELECT entry.albumId FROM playlist_entry AS entry
             JOIN download ON download.trackId = entry.trackId
             WHERE entry.localId = playlist.localId AND NOT entry.remote AND download.state = 'DONE'
             ORDER BY entry.position LIMIT 1) AS downloadedAlbumId,
            (SELECT GROUP_CONCAT(trackId) FROM (
                SELECT entry.trackId FROM playlist_entry AS entry
                WHERE entry.localId = playlist.localId AND NOT entry.remote AND NOT entry.unavailable
                ORDER BY entry.position
            )) AS artworkTrackIds
        FROM playlist WHERE NOT deleted
        ORDER BY updatedAt DESC, localId
    """)
    fun observePreviews(): Flow<List<PlaylistPreview>>

    @Query("SELECT localId, trackId, unavailable FROM playlist_entry WHERE NOT remote")
    fun observeEntryTracks(): Flow<List<PlaylistEntryTrack>>

    @Transaction
    @Query("SELECT * FROM playlist WHERE localId = :id")
    fun observe(id: String): Flow<StoredPlaylist?>

    @Query("SELECT * FROM playlist")
    suspend fun all(): List<PlaylistEntity>

    @Query("SELECT localId FROM playlist WHERE serverId = :id")
    suspend fun localIdForServer(id: String): String?

    @Transaction
    @Query("SELECT * FROM playlist WHERE localId = :id")
    suspend fun find(id: String): StoredPlaylist?

    @Query("SELECT * FROM playlist_entry WHERE localId = :id AND NOT remote ORDER BY position")
    suspend fun entries(id: String): List<PlaylistEntryEntity>

    @Upsert
    suspend fun upsert(playlist: PlaylistEntity)

    @Upsert
    suspend fun upsertRemote(remote: PlaylistRemoteEntity)

    @Query("DELETE FROM playlist_remote WHERE localId = :id")
    suspend fun clearRemote(id: String)

    @Query("DELETE FROM playlist_entry WHERE localId = :id AND remote = :remote")
    suspend fun clearEntries(id: String, remote: Boolean)

    @Insert
    suspend fun insertEntries(entries: List<PlaylistEntryEntity>)

    @Query("DELETE FROM playlist WHERE localId = :id")
    suspend fun delete(id: String)
}
