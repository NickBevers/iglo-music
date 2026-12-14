package com.nickbevers.iglomusic.offline.history

import com.nickbevers.iglomusic.offline.db.PlayScore
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForYouRankingTest {
    private val now = Instant.parse("2026-12-14T12:00:00Z")
    private val songs = List(20) { "song%02d".format(it) }

    @Test
    fun moreCountedPlaysRankHigher() {
        assertEquals(
            listOf("favorite", "once", "unheard"),
            rank(listOf("favorite", "once", "unheard"), listOf(play("once"), play("favorite"), play("favorite", 1))),
        )
    }

    @Test
    fun aRecentPlayBeatsAnOldHighCount() {
        val events = List(12) { play("old", 150 + it) } + play("recent")
        assertEquals(listOf("recent", "old"), rank(listOf("old", "recent"), events))
    }

    @Test
    fun skipsLowerTheScoreAndUncountedPlaysAddNothing() {
        val events = listOf(
            play("favorite"), play("skipped"), play("skipped").copy(played = false, skipped = true),
            play("skipOnly").copy(played = false, skipped = true), play("neutral").copy(played = false),
        )
        assertEquals(
            listOf("favorite", "skipped", "neutral", "unheard", "skipOnly"),
            rank(listOf("neutral", "skipOnly", "unheard", "skipped", "favorite"), events),
        )
    }

    @Test
    fun everyFifthSongComesFromTheLowScoresWithoutDuplicates() {
        val events = songs.take(14).map(::play)
        val ranked = rank(songs, events)
        assertEquals(songs.toSet(), ranked.toSet())
        assertEquals(songs.size, ranked.distinct().size)
        assertEquals(songs.take(4), ranked.take(4))
        assertTrue(listOf(4, 9, 14, 19).all { ranked[it] in songs.drop(14) })
    }

    @Test
    fun fillsByScoreWhenThereAreNoLowScores() {
        val candidates = songs.take(6)
        val events = candidates.flatMapIndexed { index, id ->
            List(maxOf(3, 5 - index)) { play(id, it) }
        }
        val ranked = rank(candidates, events)
        assertEquals(candidates, ranked)
    }

    @Test
    fun wildcardOrderStaysStableUntilTheNextLocalDay() {
        val events = songs.take(5).map(::play)
        val ranked = rank(songs, events)
        assertEquals(ranked, rank(songs, events, now.plusSeconds(3_600)))
        assertNotEquals(ranked, rank(songs, events, now.plusSeconds(86_400)))
    }

    @Test
    fun noHistoryShufflesOnlyTheAvailableSongs() {
        val fallback = rank(songs, emptyList())
        assertEquals(songs.toSet(), fallback.toSet())
        assertNotEquals(songs, fallback)
        assertEquals(fallback, rank(songs, emptyList(), now.plusSeconds(3_600)))
        assertNotEquals(fallback, rank(songs, emptyList(), now.plusSeconds(86_400)))
        assertEquals(fallback, rank(songs, listOf(play("unavailable"))))
        assertEquals(songs.take(2).reversed(), rank(songs.take(2), emptyList()))
        assertEquals(emptyList<String>(), rank(emptyList(), emptyList()))
    }

    private fun rank(ids: List<String>, events: List<PlayScore>, time: Instant = now) =
        ForYouRanking(Clock.fixed(time, ZoneOffset.UTC), LocalDate::toEpochDay).snapshot(events).rank(ids)

    private fun play(id: String, daysAgo: Int = 0) =
        PlayScore("$id:$daysAgo", id, now.minusSeconds(daysAgo * 86_400L).toEpochMilli(), played = true, skipped = false)
}
