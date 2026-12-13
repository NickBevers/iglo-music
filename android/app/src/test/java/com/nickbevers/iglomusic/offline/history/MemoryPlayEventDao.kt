package com.nickbevers.iglomusic.offline.history

import com.nickbevers.iglomusic.offline.db.PlayEvent
import com.nickbevers.iglomusic.offline.db.PlayEventDao
import com.nickbevers.iglomusic.offline.db.PlayScore

internal class MemoryPlayEventDao(events: List<PlayEvent> = emptyList()) : PlayEventDao {
    val rows = events.associateByTo(linkedMapOf()) { it.id }
    var scoreReads = 0
        private set
    var prunes = 0
        private set

    override suspend fun put(event: PlayEvent) { rows[event.id] = event }
    override suspend fun find(id: String) = rows[id]

    override suspend fun recent(since: Long, recent: Long, limit: Int): List<PlayEvent> =
        recent(since, recent).take(limit)

    override suspend fun recentForTracks(since: Long, recent: Long, trackIds: List<String>, limit: Int): List<PlayEvent> =
        recent(since, recent).filter { it.trackId in trackIds }.take(limit)

    private fun recent(since: Long, recent: Long): List<PlayEvent> {
        val balance = rows.values.filter { it.playedAt >= recent }.groupBy { it.trackId }
            .mapValues { (_, events) -> events.count { it.played } - events.count { it.skipped } }
        return ordered(since).filter { it.played && (balance[it.trackId] ?: 0) >= 0 }.distinctBy { it.trackId }
    }

    override suspend fun contexts(
        since: Long, allTracks: Boolean, trackIds: List<String>, limit: Int, offset: Int,
    ): List<PlayEvent> = ordered(since)
        .filter { it.played && (allTracks || it.trackId in trackIds) && it.contextSnapshot() != null }
        .distinctBy { it.contextSnapshot()?.context }.drop(offset).take(limit)

    override suspend fun scores(since: Long): List<PlayScore> {
        scoreReads++
        return ordered(since).filter { it.played || it.skipped }
            .map { PlayScore(it.id, it.trackId, it.playedAt, it.played, it.skipped) }
    }

    private fun ordered(since: Long) = rows.values.filter { it.playedAt >= since }
        .sortedWith(compareByDescending<PlayEvent> { it.playedAt }.thenByDescending { it.id })

    override suspend fun deleteBefore(before: Long) {
        prunes++
        rows.values.removeAll { it.playedAt < before }
    }

    override suspend fun count() = rows.size
    override suspend fun deleteOldest(count: Int) {
        rows.values.sortedWith(compareBy<PlayEvent> { it.playedAt }.thenBy { it.id }).take(count)
            .forEach { rows.remove(it.id) }
    }
    override suspend fun clear() { rows.clear() }
}
