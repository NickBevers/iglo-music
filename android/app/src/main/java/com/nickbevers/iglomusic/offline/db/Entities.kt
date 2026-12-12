package com.nickbevers.iglomusic.offline.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class PinKind { ALBUM, ARTIST, PLAYLIST, SONG }

enum class DownloadState { QUEUED, RUNNING, DONE, FAILED }

@Entity(tableName = "pin", primaryKeys = ["kind", "key"])
data class PinEntity(
    val kind: PinKind,
    val key: String,
    val title: String,
    val subtitle: String?,
    val createdAt: Long,
    val lastResolvedAt: Long?,
    val missingSince: Long? = null,
    val localPlaylistId: String? = null,
)

@Entity(tableName = "track", indices = [Index("albumId")])
data class TrackEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: String,
    val number: Int,
    val durationSec: Double,
    val extension: String,
    val size: Long?,
    val albumArtist: String? = null,
    val disc: Int? = null,
    val genre: String? = null,
    val year: Int? = null,
)

@Entity(
    tableName = "pin_track",
    primaryKeys = ["kind", "key", "trackId"],
    foreignKeys = [
        ForeignKey(
            entity = PinEntity::class,
            parentColumns = ["kind", "key"],
            childColumns = ["kind", "key"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("trackId")],
)
data class PinTrackEntity(
    val kind: PinKind,
    val key: String,
    val trackId: String,
    val position: Int,
)

@Entity(
    tableName = "download",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["state", "updatedAt", "trackId"])],
)
data class DownloadEntity(
    @PrimaryKey val trackId: String,
    val state: DownloadState,
    val bytes: Long = 0,
    val total: Long? = null,
    val validator: String? = null,
    val error: String? = null,
    val updatedAt: Long,
)

@Entity(tableName = "cover", primaryKeys = ["albumId", "size"])
data class CoverEntity(
    val albumId: String,
    val size: Int,
    val state: DownloadState,
)
