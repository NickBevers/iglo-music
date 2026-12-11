package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.R
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class QueueOrderTest {
    @Test
    fun previousRestartsOnlyAfterThreeSecondsOrAtTheFirstTrack() {
        assertEquals(2, previousIndex(2, 3_001))
        assertEquals(1, previousIndex(2, 3_000))
        assertEquals(0, previousIndex(0, 0))
    }

    @Test
    fun shufflePreservesThePlayedPrefixAndRestoresOriginalSlots() {
        val order = QueueOrder(Random(123))
        val canonical = order.newOrder(7, 2)
        val shuffled = order.setShuffle(canonical, 2, true)
        assertEquals(listOf(0, 1, 2), shuffled.take(3))
        assertEquals(canonical.toSet(), shuffled.toSet())
        assertNotEquals(canonical, shuffled)
        assertEquals(shuffled, order.setShuffle(shuffled, 2, true))
        assertEquals(canonical, order.setShuffle(shuffled, 4, false))
    }

    @Test
    fun aNewShuffledQueueStartsWithTheChosenSlotAndIncludesAllOtherSlots() {
        val order = QueueOrder(Random(123))
        order.setShuffle(emptyList(), 0, true)
        val shuffled = order.newOrder(7, 3)
        assertEquals(3, shuffled.first())
        assertEquals((0..6).toList(), shuffled.sorted())
        assertEquals((0..6).toList(), order.setShuffle(shuffled, 0, false))
    }

    @Test
    fun skipFailedTrackStopsWhenEverySongIsUnplayableEvenWithRepeatAll() {
        val count = 20
        val failed = mutableSetOf<Int>()
        var index: Int? = 0
        repeat(count) {
            val current = checkNotNull(index)
            check(failed.add(current))
            index = nextPlayableIndex(current, count, repeatAll = true, failed::contains)
        }
        assertNull(index)
        assertEquals(count, failed.size)
        assertEquals(R.string.playback_all_skipped, skippedMessage(failed.size, count))
    }

    @Test
    fun largeQueueOnlyReplacesTheTailOncePerToggleAndRestoresOriginalOrder() {
        val order = QueueOrder(Random(123))
        val queue = List(10_000) { Any() }.toMutableList()
        val original = queue.toList()
        val slots = original.withIndex().associate { it.value to it.index }
        val currentIndex = 100
        var changes = 0
        fun replace(from: Int, to: Int, items: List<Any>) {
            assertEquals(currentIndex + 1, from)
            assertEquals(queue.size, to)
            queue.subList(from, to).clear()
            queue.addAll(from, items)
            assertSame(original[currentIndex], queue[currentIndex])
            changes++
        }

        order.shuffle(queue, currentIndex, true, slots::getValue, ::replace)
        assertEquals(1, changes)
        assertNotEquals(original, queue)
        order.shuffle(queue, currentIndex, false, slots::getValue, ::replace)
        assertEquals(2, changes)
        assertEquals(original, queue)
    }

    @Test
    fun restoringOrderAfterAdvancingNeverReplacesTheCurrentItem() {
        val order = QueueOrder(Random(123))
        order.startQueue(shuffle = true)
        val queue = mutableListOf(0, 3, 5, 2, 4, 1)
        var current = 2
        order.shuffle(queue, current, false, { it }) { from, to, items ->
            check(current !in from until to)
            queue.subList(from, to).clear()
            queue.addAll(from, items)
            if (from <= current) current += items.size - (to - from)
            assertEquals(5, queue[current])
        }
        assertEquals((0..5).toList(), queue)
        assertEquals(5, current)
    }

    @Test
    fun nextWrapsOnlyWithRepeatAll() {
        assertEquals(2, nextIndex(1, 3, repeatAll = false))
        assertEquals(0, nextIndex(2, 3, repeatAll = true))
        assertNull(nextIndex(2, 3, repeatAll = false))
        assertNull(nextIndex(0, 0, repeatAll = true))
    }
}
