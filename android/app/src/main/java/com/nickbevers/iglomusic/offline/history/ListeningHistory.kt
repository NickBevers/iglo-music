package com.nickbevers.iglomusic.offline.history

import android.util.Log
import com.nickbevers.iglomusic.offline.db.PlayEvent
import com.nickbevers.iglomusic.offline.db.PlayEventDao
import com.nickbevers.iglomusic.offline.db.PlayScore
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlayKey
import com.nickbevers.iglomusic.playback.PlaybackTrack
import java.time.LocalDate
import kotlin.math.pow
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val HISTORY_DAY_MS = 86_400_000L
internal const val HISTORY_LIMIT = 20_000
private const val SHELF_SIZE = 16

internal data class HistoryContext(val context: PlayContext, val lastPlay: PlayEvent)

internal data class HistoryShelves(
    val recent: List<PlayEvent>,
    val contexts: List<HistoryContext>,
    val mostPlayed: List<String>,
    val rediscover: List<PlaybackTrack>,
)

internal class ListeningHistory(
    private val dao: PlayEventDao,
    private val transaction: suspend (suspend () -> Unit) -> Unit,
    scope: CoroutineScope,
    private val clock: () -> Long,
    private val lastPruned: () -> Long?,
    private val markPruned: (Long) -> Unit,
    private val lastCleared: () -> Long? = { null },
    private val markCleared: (Long) -> Unit = {},
    private val reclaimSpace: suspend () -> Unit = {},
    private val hasTrack: suspend (String) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val warn: (Exception) -> Unit = { Log.w("ListeningHistory", "Could not update listening history.") },
) {
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val clearCount = MutableStateFlow(0)
    val clears = clearCount.asStateFlow()

    init {
        writes.trySend { pruneIfDue() }
        scope.launch(io) {
            for (write in writes) {
                try {
                    write()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    warn(error)
                }
            }
        }
        scope.launch(io) {
            while (true) {
                delay(HISTORY_DAY_MS)
                writes.send { pruneIfDue() }
            }
        }
    }

    fun canResume(key: PlayKey): Boolean = accepts(key.playedAt)

    suspend fun restore(key: PlayKey): PlayKey? = withContext(io) {
        if (!canResume(key)) return@withContext null
        try {
            key.copy(listenedMs = maxOf(key.listenedMs, dao.find(key.id)?.listenedMs ?: 0))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            warn(error)
            key
        }
    }

    fun record(segment: PlayEvent) {
        writes.trySend {
            pruneIfDue()
            if (!accepts(segment.playedAt)) return@trySend
            transaction {
                val previous = dao.find(segment.id)
                if (previous == null && segment.listenedMs < 1_000 && !hasTrack(segment.trackId)) {
                    return@transaction
                }
                val completed = segment.completed || previous?.completed == true
                val listened = segment.listenedMs + (previous?.listenedMs ?: 0)
                val merged = (previous ?: segment).copy(listenedMs = listened, completed = completed)
                val event = merged.copy(skipped = !merged.played && (segment.skipped || previous?.skipped == true))
                if (event != previous) dao.put(event)
                if (previous == null) {
                    val overflow = dao.count() - HISTORY_LIMIT
                    if (overflow > 0) dao.deleteOldest(overflow)
                }
            }
        }
    }

    private fun accepts(playedAt: Long): Boolean =
        playedAt >= maxOf(clock() - 365 * HISTORY_DAY_MS, lastCleared() ?: Long.MIN_VALUE)

    suspend fun clear() {
        val result = CompletableDeferred<Unit>()
        writes.send {
            try {
                dao.clear()
                markCleared(clock())
                clearCount.value++
                reclaimSpace()
                result.complete(Unit)
            } catch (error: Exception) {
                result.completeExceptionally(error)
                throw error
            }
        }
        result.await()
    }

    private suspend fun pruneIfDue() {
        val now = clock()
        if (lastPruned()?.let { now - it in 0 until HISTORY_DAY_MS } == true) return
        transaction {
            dao.deleteBefore(now - 365 * HISTORY_DAY_MS)
            val overflow = dao.count() - HISTORY_LIMIT
            if (overflow > 0) dao.deleteOldest(overflow)
        }
        markPruned(now)
    }

    suspend fun rankingEvents(): List<PlayScore> = withContext(io) {
        try {
            dao.scores(clock() - 365 * HISTORY_DAY_MS)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            warn(error)
            emptyList()
        }
    }

    suspend fun homeShelves(
        candidates: List<PlaybackTrack>,
        today: LocalDate,
        available: Set<String>,
        downloadedOnly: Boolean = false,
        showContext: (HistoryContext) -> Boolean,
    ): HistoryShelves = withContext(io) {
        val now = clock()
        val scored = dao.scores(now - 90 * HISTORY_DAY_MS).filter { it.trackId in available }
        HistoryShelves(
            recentSongs(now, available),
            contexts(now, available.takeIf { downloadedOnly }, showContext),
            mostPlayed(scored, now).map { it.trackId },
            rediscover(scored, candidates, today, available, now),
        )
    }

    suspend fun recentSongs(downloaded: Set<String>? = null): List<PlayEvent> = withContext(io) {
        recentSongs(clock(), downloaded)
    }

    private suspend fun recentSongs(now: Long, allowed: Set<String>?): List<PlayEvent> {
        val since = now - 365 * HISTORY_DAY_MS
        val recent = now - 30 * HISTORY_DAY_MS
        if (allowed == null) return dao.recent(since, recent, SHELF_SIZE)
        if (allowed.isEmpty()) return emptyList()
        if (allowed.size > ID_BATCH_SIZE) {
            val first = dao.recent(since, recent, PAGE_SIZE)
            val matching = first.filter { it.trackId in allowed }
            if (first.size < PAGE_SIZE || matching.size >= SHELF_SIZE) return matching.take(SHELF_SIZE)
        }
        return allowed.chunked(ID_BATCH_SIZE).flatMap { ids ->
            dao.recentForTracks(since, recent, ids, SHELF_SIZE)
        }.sortedWith(compareByDescending<PlayEvent> { it.playedAt }.thenByDescending { it.id }).take(SHELF_SIZE)
    }

    suspend fun jumpBackIn(downloaded: Set<String>? = null): List<HistoryContext> = withContext(io) {
        contexts(clock(), downloaded) { true }
    }

    private suspend fun contexts(
        now: Long, allowed: Set<String>?, show: (HistoryContext) -> Boolean,
    ): List<HistoryContext> {
        val since = now - 365 * HISTORY_DAY_MS
        if (allowed == null) return contextPage(since, allTracks = true, emptyList(), show)
        return allowed.chunked(ID_BATCH_SIZE).flatMap { ids ->
            contextPage(since, allTracks = false, ids, show)
        }.sortedWith(compareByDescending<HistoryContext> { it.lastPlay.playedAt }.thenByDescending { it.lastPlay.id })
            .distinctBy { it.context }.take(SHELF_SIZE)
    }

    private suspend fun contextPage(
        since: Long, allTracks: Boolean, ids: List<String>, show: (HistoryContext) -> Boolean,
    ): List<HistoryContext> = collectShelf { offset ->
        val rows = dao.contexts(since, allTracks, ids, PAGE_SIZE, offset)
        rows.size to rows.mapNotNull(PlayEvent::contextSnapshot).filter(show)
    }

    private suspend fun <T> collectShelf(page: suspend (Int) -> Pair<Int, List<T>>): List<T> = buildList {
        var offset = 0
        while (size < SHELF_SIZE) {
            val (read, matches) = page(offset)
            addAll(matches.take(SHELF_SIZE - size))
            if (read < PAGE_SIZE) break
            offset += read
        }
    }

    suspend fun mostPlayed(downloaded: Set<String>? = null): List<PlayEvent> = withContext(io) {
        val now = clock()
        val scores = dao.scores(now - 90 * HISTORY_DAY_MS).filter { downloaded == null || it.trackId in downloaded }
        mostPlayed(scores, now).mapNotNull { dao.find(it.id) }
    }

    private fun mostPlayed(events: List<PlayScore>, now: Long): List<PlayScore> =
        events.groupBy { it.trackId }.values
            .map { plays ->
                val score = plays.sumOf { it.decayedWeight(now, halfLifeDays = 14) }
                (plays.firstOrNull { it.played } ?: plays.first()) to score
            }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<PlayScore, Double>> { it.second }
                .thenByDescending { it.first.playedAt }.thenBy { it.first.trackId })
            .take(SHELF_SIZE).map { it.first }

    suspend fun rediscover(
        candidates: List<PlaybackTrack>,
        today: LocalDate,
        downloaded: Set<String>? = null,
    ): List<PlaybackTrack> = withContext(io) {
        val now = clock()
        rediscover(dao.scores(now - 90 * HISTORY_DAY_MS), candidates, today, downloaded, now)
    }

    private fun rediscover(
        events: List<PlayScore>,
        candidates: List<PlaybackTrack>,
        today: LocalDate,
        downloaded: Set<String>?,
        now: Long,
    ): List<PlaybackTrack> {
        val recentlyPlayed = events.filter { it.played && it.playedAt >= now - 30 * HISTORY_DAY_MS }
            .mapTo(mutableSetOf()) { it.trackId }
        val mostlySkipped = events.groupingBy { it.trackId }.fold(0) { balance, event ->
            balance + if (event.skipped) 1 else -1
        }
        // The daily seed refreshes the next time Home loads this shelf.
        return candidates.asSequence().filter { downloaded == null || it.id in downloaded }
            .filter { it.id !in recentlyPlayed && (mostlySkipped[it.id] ?: 0) <= 0 }
            .distinctBy { it.id }.sortedBy { it.id }.toList()
            .shuffled(Random(today.toEpochDay())).take(SHELF_SIZE)
    }
}

private const val PAGE_SIZE = 32
private const val ID_BATCH_SIZE = 400

internal fun PlayScore.decayedWeight(now: Long, halfLifeDays: Int): Double {
    val ageDays = (now - playedAt).coerceAtLeast(0).toDouble() / HISTORY_DAY_MS
    val weight = 0.5.pow(ageDays / halfLifeDays)
    return (if (played) weight else 0.0) - (if (skipped) weight / 2 else 0.0)
}

internal fun PlayEvent.contextSnapshot(): HistoryContext? {
    val kind = contextKind
    val context = if (kind != null && kind != PlayContextKind.SONGS && !contextId.isNullOrBlank()) {
        PlayContext(kind, contextId)
    } else {
        albumId.takeIf { it.isNotBlank() }?.let { PlayContext(PlayContextKind.ALBUM, it) }
    }
    return context?.let { HistoryContext(it, this) }
}
