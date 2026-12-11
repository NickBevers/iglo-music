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
        order.restore(true, (0..5).toList(), (0..5).toList())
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
    fun insertsAtTheEndOrAfterTheCurrentTrackInBothOrders() {
        val order = QueueOrder(Random(123))
        val queue = order.newOrder(4, 1)
        assertEquals(4, queueInsertIndex(queue.size, 1, next = false))
        assertEquals(2, queueInsertIndex(queue.size, 1, next = true))
        assertEquals(0, queueInsertIndex(0, -1, next = true))

        val shuffled = order.setShuffle(queue, 1, true).toMutableList()
        shuffled.addAll(queueInsertIndex(shuffled.size, 1, next = true), order.add(1, afterSlot = shuffled[1]))
        shuffled.addAll(queueInsertIndex(shuffled.size, 1, next = false), order.add(2, afterSlot = null))
        assertEquals(listOf(0, 1, 4), shuffled.take(3))
        assertEquals(listOf(5, 6), shuffled.takeLast(2))
        assertEquals(listOf(0, 1, 4, 2, 3, 5, 6), order.setShuffle(shuffled, 1, false))
    }

    @Test
    fun movesStayInShuffledOrderAndRemovalUsesTheExactDuplicateSlot() {
        val order = QueueOrder(Random(123))
        val tracks = listOf("a", "b", "a", "c")
        val shuffled = order.setShuffle(order.newOrder(tracks.size, 1), 1, true).toMutableList()
        shuffled.add(2, shuffled.removeAt(3))
        val added = order.add(1, afterSlot = shuffled[1]).single()
        shuffled.add(2, added)
        val titles = tracks + "d"
        assertEquals(listOf("a", "b", "d", "a", "c"), order.setShuffle(shuffled, 1, false).map(titles::get))

        val secondShuffle = order.setShuffle(listOf(0, 1, 2, 3), 0, true).toMutableList()
        secondShuffle.remove(2)
        order.remove(2)
        assertEquals(listOf("a", "b", "c"), order.setShuffle(secondShuffle, 0, false).map(tracks::get))
    }

    @Test
    fun clearDropsBothOrdersAndTheNextAddWorksWhileShuffleIsOn() {
        val order = QueueOrder(Random(123))
        order.newOrder(3, 0, shuffle = true)
        order.clear()
        assertEquals(emptyList<Int>(), order.original)
        val added = order.add(2, afterSlot = null)
        assertEquals(added, order.setShuffle(added, 0, false))
    }

    @Test
    fun removingTheCurrentEntryPlaysItsSuccessorOrStopsAtTheEnd() {
        assertEquals(QueueSelection(0, false), selectionAfterRemoval(0, 1, 3, repeatAll = false))
        assertEquals(QueueSelection(1, false), selectionAfterRemoval(2, 1, 3, repeatAll = false))
        assertEquals(QueueSelection(1, true), selectionAfterRemoval(1, 1, 3, repeatAll = false))
        assertEquals(QueueSelection(1, false), selectionAfterRemoval(2, 2, 3, repeatAll = false))
        assertEquals(QueueSelection(0, true), selectionAfterRemoval(2, 2, 3, repeatAll = true))
        assertEquals(QueueSelection(-1, false), selectionAfterRemoval(0, 0, 1, repeatAll = true))
    }

    @Test
    fun replacingOrClearingTheQueueDoesNotReuseRowKeys() {
        val order = QueueOrder(Random(123))
        val first = order.newOrder(4, 0)
        val replacement = order.newOrder(4, 1, shuffle = true)
        assertEquals(5, replacement.first())
        assertEquals(emptySet<Int>(), first.toSet().intersect(replacement.toSet()))

        order.clear()
        val added = order.add(1, afterSlot = null)
        assertEquals(emptySet<Int>(), replacement.toSet().intersect(added.toSet()))
    }

    @Test
    fun nextWrapsOnlyWithRepeatAll() {
        assertEquals(2, nextIndex(1, 3, repeatAll = false))
        assertEquals(0, nextIndex(2, 3, repeatAll = true))
        assertNull(nextIndex(2, 3, repeatAll = false))
        assertNull(nextIndex(0, 0, repeatAll = true))
    }
}
