package com.nickbevers.iglomusic.offline.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

interface OfflineStorage {
    fun pins(): PinDao
    fun tracks(): TrackDao
    fun downloads(): DownloadDao
    fun covers(): CoverDao
    fun changes(): Flow<Set<String>>
    fun trackChanges(): Flow<Set<String>>
    suspend fun <T> transaction(block: suspend () -> T): T
}

@Database(
    entities = [
        PinEntity::class, TrackEntity::class, PinTrackEntity::class, DownloadEntity::class, CoverEntity::class,
        PlaylistEntity::class, PlaylistEntryEntity::class, PlaylistRemoteEntity::class,
    ],
    version = 5,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
    ],
    exportSchema = true,
)
abstract class OfflineDatabase : RoomDatabase(), OfflineStorage {
    abstract override fun pins(): PinDao
    abstract override fun tracks(): TrackDao
    abstract override fun downloads(): DownloadDao
    abstract override fun covers(): CoverDao
    abstract fun playlists(): PlaylistDao

    override fun changes(): Flow<Set<String>> =
        invalidationTracker.createFlow("pin_track", "track", "download", "cover")

    override fun trackChanges(): Flow<Set<String>> = invalidationTracker.createFlow("track")

    override suspend fun <T> transaction(block: suspend () -> T): T = withTransaction(block)

    companion object {
        @Volatile
        private var instance: OfflineDatabase? = null

        fun open(context: Context): OfflineDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                OfflineDatabase::class.java,
                "offline.db",
            ).build().also { instance = it }
        }
    }
}
