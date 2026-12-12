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
