package com.nickbevers.iglomusic.offline.history

import com.nickbevers.iglomusic.offline.db.PlayScore
import java.time.Clock
import java.time.LocalDate
import kotlin.random.Random

internal class ForYouRanking(
    private val clock: Clock = Clock.systemDefaultZone(),
    private val seed: (LocalDate) -> Long = LocalDate::toEpochDay,
) {
    fun snapshot(events: List<PlayScore>): Snapshot {
        val now = clock.instant()
        val scores = mutableMapOf<String, Double>()
        for (event in events) {
            val weight = event.decayedWeight(now.toEpochMilli(), halfLifeDays = 30)
            scores.merge(event.trackId, weight, Double::plus)
        }
        return Snapshot(scores, seed(now.atZone(clock.zone).toLocalDate()))
    }

    internal class Snapshot(private val scores: Map<String, Double>, private val seed: Long) {
        fun rank(titleOrderedIds: List<String>): List<String> {
            val random = Random(seed)
            if (titleOrderedIds.none(scores::containsKey)) {
                val shuffled = titleOrderedIds.shuffled(random)
                return if (shuffled.size > 1 && shuffled == titleOrderedIds) {
                    shuffled.drop(1) + shuffled.first()
                } else shuffled
            }

            val byScore = titleOrderedIds.sortedByDescending(::score)
            val middleScore = score(byScore[(byScore.size - 1) / 2])
            val lowScores = byScore.filter { id ->
                score(id) < middleScore || score(id) <= 0.0
            }.shuffled(random).iterator()
            val byRank = byScore.iterator()
            val used = HashSet<String>()
            return List(byScore.size) { index ->
                val wildcard = if ((index + 1) % 5 == 0) lowScores.takeUnused(used) else null
                checkNotNull(wildcard ?: byRank.takeUnused(used))
            }
        }

        private fun score(id: String): Double = scores[id] ?: 0.0
    }
}

private fun Iterator<String>.takeUnused(used: MutableSet<String>): String? {
    while (hasNext()) {
        val id = next()
        if (used.add(id)) return id
    }
    return null
}
