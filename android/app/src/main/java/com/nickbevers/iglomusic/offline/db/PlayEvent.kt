package com.nickbevers.iglomusic.offline.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlayOutput

@Entity(tableName = "play_event", indices = [Index(value = ["trackId", "playedAt"]), Index("playedAt")])
internal data class PlayEvent(
    @PrimaryKey val id: String,
    val trackId: String,
    val playedAt: Long,
    val listenedMs: Long,
    val completed: Boolean,
    val skipped: Boolean,
    val output: PlayOutput,
    val contextKind: PlayContextKind?,
    val contextId: String?,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: String,
    val durationMs: Long,
) {
    val played: Boolean
        get() = completed || listenedMs >= if (durationMs in 1 until 60_000) {
            (durationMs + 1) / 2
        } else 30_000
}

@Dao
internal interface PlayEventDao {
    @Upsert
    suspend fun put(event: PlayEvent)

    @Query("SELECT * FROM play_event WHERE id = :id")
    suspend fun find(id: String): PlayEvent?

    @Query(RECENT_GROUP + RECENT_ORDER)
    suspend fun recent(since: Long, recent: Long, limit: Int): List<PlayEvent>

    @Query(RECENT_GROUP + " AND trackId IN (:trackIds) " + RECENT_ORDER)
    suspend fun recentForTracks(since: Long, recent: Long, trackIds: List<String>, limit: Int): List<PlayEvent>

    // A fixed width timestamp keeps the event ID as the tie break within a group.
    @Query("""
        WITH latest AS (
            SELECT MAX(playedAt) AS lastPlayed,
                substr(MAX(printf('%019d', playedAt) || id), 20) AS eventId
            FROM play_event
            WHERE playedAt >= :since AND ($IS_PLAY)
                AND (:allTracks OR trackId IN (:trackIds))
                AND ($CONTEXT_ID) IS NOT NULL
            GROUP BY ($CONTEXT_KIND), ($CONTEXT_ID)
        )
        SELECT event.* FROM latest JOIN play_event AS event ON event.id = latest.eventId
        ORDER BY latest.lastPlayed DESC, event.id DESC LIMIT :limit OFFSET :offset
    """)
    suspend fun contexts(since: Long, allTracks: Boolean, trackIds: List<String>, limit: Int, offset: Int): List<PlayEvent>

    @Query("""
        SELECT id, trackId, playedAt, ($IS_PLAY) AS played, skipped FROM play_event
        WHERE playedAt >= :since AND (($IS_PLAY) OR skipped)
        ORDER BY playedAt DESC, id DESC
    """)
    suspend fun scores(since: Long): List<PlayScore>

    @Query("DELETE FROM play_event WHERE playedAt < :before")
    suspend fun deleteBefore(before: Long)

    @Query("SELECT COUNT(*) FROM play_event")
    suspend fun count(): Int

    @Query("DELETE FROM play_event WHERE id IN (SELECT id FROM play_event ORDER BY playedAt, id LIMIT :count)")
    suspend fun deleteOldest(count: Int)

    @Query("DELETE FROM play_event")
    suspend fun clear()
}

internal data class PlayScore(
    val id: String,
    val trackId: String,
    val playedAt: Long,
    val played: Boolean,
    val skipped: Boolean,
)

private const val IS_PLAY =
    "completed OR listenedMs >= CASE WHEN durationMs BETWEEN 1 AND 59999 THEN (durationMs + 1) / 2 ELSE 30000 END"
private const val HAS_CONTEXT = "contextKind IN ('ALBUM', 'PLAYLIST', 'ARTIST') AND trim(contextId) <> ''"
private const val CONTEXT_KIND = "CASE WHEN $HAS_CONTEXT THEN contextKind ELSE 'ALBUM' END"
private const val CONTEXT_ID = "CASE WHEN $HAS_CONTEXT THEN contextId ELSE NULLIF(trim(albumId), '') END"

private const val RECENT_GROUP = """
    WITH latest AS (
        SELECT trackId, MAX(playedAt) AS lastPlayed
        FROM play_event
        WHERE playedAt >= :since AND ($IS_PLAY)
"""
private const val RECENT_ORDER = """
        GROUP BY trackId
    )
    SELECT event.* FROM latest
    JOIN play_event AS event ON event.id = (
        SELECT id FROM play_event
        WHERE trackId = latest.trackId AND playedAt = latest.lastPlayed AND ($IS_PLAY)
        ORDER BY id DESC LIMIT 1
    )
    WHERE COALESCE((
        SELECT SUM(CAST(skipped AS INTEGER) - CAST(($IS_PLAY) AS INTEGER))
        FROM play_event WHERE trackId = latest.trackId AND playedAt >= :recent
    ), 0) <= 0
    ORDER BY latest.lastPlayed DESC, event.id DESC LIMIT :limit
"""
