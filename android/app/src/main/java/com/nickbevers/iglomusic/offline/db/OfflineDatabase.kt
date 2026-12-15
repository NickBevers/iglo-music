package com.nickbevers.iglomusic.offline.db

import android.content.Context
import com.nickbevers.iglomusic.offline.upload.UploadDao
import com.nickbevers.iglomusic.offline.phone.PhoneDao
import com.nickbevers.iglomusic.offline.phone.PhoneSong
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.room.useWriterConnection
import androidx.room.execSQL
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.nickbevers.iglomusic.IgloMusicApplication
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
        PhoneSong::class,
        PinEntity::class, TrackEntity::class, PinTrackEntity::class, DownloadEntity::class, CoverEntity::class,
        PlaylistEntity::class, PlaylistEntryEntity::class, PlaylistRemoteEntity::class, PlayEvent::class,
    ],
    version = 9,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
    ],
    exportSchema = true,
)
abstract class OfflineDatabase : RoomDatabase(), OfflineStorage {
    abstract override fun pins(): PinDao
    abstract override fun tracks(): TrackDao
    abstract override fun downloads(): DownloadDao
    abstract override fun covers(): CoverDao
    internal abstract fun uploads(): UploadDao
    internal abstract fun phone(): PhoneDao
    internal abstract fun playEvents(): PlayEventDao
    abstract fun playlists(): PlaylistDao

    override fun changes(): Flow<Set<String>> =
        invalidationTracker.createFlow("pin_track", "track", "download", "cover")

    override fun trackChanges(): Flow<Set<String>> = invalidationTracker.createFlow("track")

    override suspend fun <T> transaction(block: suspend () -> T): T = withTransaction(block)

    internal suspend fun reclaimHistorySpace() = useWriterConnection { connection ->
        connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() }
        connection.execSQL("VACUUM")
        connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() }
        Unit
    }

    companion object {
        @Volatile
        private var instance: OfflineDatabase? = null

        fun open(context: Context): OfflineDatabase = instance ?: synchronized(this) {
            instance ?: build(context.applicationContext).also { instance = it }
        }

        private fun build(context: Context): OfflineDatabase {
            val name = (context as IgloMusicApplication).offlineDatabaseName
            val builder = if (name == null) Room.inMemoryDatabaseBuilder(context, OfflineDatabase::class.java)
                else Room.databaseBuilder(context, OfflineDatabase::class.java, name)
            return builder.addMigrations(historyIndexMigration).build()
        }

        internal val historyIndexMigration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS index_play_event_trackId")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_play_event_trackId_playedAt ON play_event (trackId, playedAt)")
            }
        }
    }
}
