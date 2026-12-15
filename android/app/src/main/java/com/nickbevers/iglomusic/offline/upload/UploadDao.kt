package com.nickbevers.iglomusic.offline.upload

import androidx.room.Dao
import androidx.room.Query
import com.nickbevers.iglomusic.library.UploadState
import com.nickbevers.iglomusic.offline.phone.PhoneSong
import kotlinx.coroutines.flow.Flow

internal data class UploadRow(val id: String, val uploadState: UploadState, val libraryId: String?)

@Dao
internal interface UploadDao {
    @Query("SELECT id, uploadState, libraryId FROM phone_song WHERE uploadPin = :pin AND uploadState IS NOT NULL")
    fun observe(pin: String): Flow<List<UploadRow>>

    @Query("""UPDATE phone_song SET uploadState = 'QUEUED', uploadPin = :pin, libraryId = NULL
        WHERE id IN (:ids) AND (uploadPin IS NOT :pin OR
        (libraryId IS NULL AND uploadState NOT IN ('QUEUED', 'UPLOADING')))""")
    suspend fun queue(ids: List<String>, pin: String): Int

    @Query("SELECT COUNT(*) FROM phone_song WHERE uploadState IN ('QUEUED', 'UPLOADING')")
    suspend fun pending(): Int

    @Query("""SELECT * FROM phone_song WHERE uploadState IN ('QUEUED', 'UPLOADING')
        ORDER BY rowid LIMIT 1""")
    suspend fun next(): PhoneSong?

    @Query("""UPDATE phone_song SET uploadState = :state, libraryId = :libraryId
        WHERE id = :id AND uploadPin = :pin AND uploadState IN ('QUEUED', 'UPLOADING')
        AND name = :name AND size IS :size AND modified IS :modified""")
    suspend fun record(
        id: String, pin: String, name: String, size: Long?, modified: Long?, state: UploadState, libraryId: String?,
    ): Int
}
