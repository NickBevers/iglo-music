package com.nickbevers.iglomusic.offline.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

enum class PlaylistConflict { BOTH_CHANGED, DELETED_ON_SHARE, DELETED_ON_PHONE, NAME_TAKEN, CANNOT_SAVE }

@Entity(tableName = "playlist", indices = [Index("serverId", unique = true)])
data class PlaylistEntity(
    @PrimaryKey val localId: String,
    val serverId: String?,
    val name: String,
    val baseVersion: String?,
    val dirty: Boolean,
    val nameDirty: Boolean,
    val deleted: Boolean,
    val conflict: PlaylistConflict?,
    val updatedAt: Long,
) {
    val pinKey: String get() = serverId ?: localId
}

@Entity(
    tableName = "playlist_entry",
    primaryKeys = ["localId", "remote", "position"],
    foreignKeys = [ForeignKey(
        entity = PlaylistEntity::class, parentColumns = ["localId"], childColumns = ["localId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class PlaylistEntryEntity(
    val localId: String,
    val position: Int,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: String,
    val durationSec: Double,
    val extension: String,
    val unavailable: Boolean,
    val number: Int,
    val albumArtist: String?,
    val disc: Int?,
    val remote: Boolean = false,
    val entryId: String = UUID.randomUUID().toString(),
)

@Entity(
    tableName = "playlist_remote",
    foreignKeys = [ForeignKey(
        entity = PlaylistEntity::class, parentColumns = ["localId"], childColumns = ["localId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class PlaylistRemoteEntity(
    @PrimaryKey val localId: String,
    val name: String,
    val version: String,
)
