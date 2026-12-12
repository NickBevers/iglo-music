package com.nickbevers.iglomusic.playback

import kotlin.random.Random

internal const val PREVIOUS_RESTART_MS = 3_000L

internal fun previousIndex(index: Int, positionMs: Long): Int =
    if (index > 0 && positionMs <= PREVIOUS_RESTART_MS) index - 1 else index

internal fun nextIndex(index: Int, count: Int, repeatAll: Boolean): Int? = when {
    index !in 0 until count -> null
    index + 1 < count -> index + 1
    repeatAll -> 0
    else -> null
}

internal fun nextPlayableIndex(index: Int, count: Int, repeatAll: Boolean, failed: (Int) -> Boolean): Int? {
    var next = nextIndex(index, count, repeatAll)
    while (next != null && next != index) {
        if (!failed(next)) return next
        next = nextIndex(next, count, repeatAll)
    }
    return null
}

internal data class QueueSelection(val index: Int, val play: Boolean)

internal fun selectionAfterRemoval(index: Int, current: Int, size: Int, repeatAll: Boolean): QueueSelection =
    when {
        size == 1 -> QueueSelection(-1, false)
        index < current -> QueueSelection(current - 1, false)
        index != current -> QueueSelection(current, false)
        index < size - 1 -> QueueSelection(index, true)
        repeatAll -> QueueSelection(0, true)
        else -> QueueSelection(size - 2, false)
    }

internal fun queueInsertIndex(size: Int, current: Int, next: Boolean): Int =
    if (next && current in 0 until size) current + 1 else size

/** Slots distinguish separate copies of the same track. */
internal class QueueOrder(private val random: Random = Random.Default) {
    var shuffled = false
        private set
    var original: List<Int> = emptyList()
        private set
    private var nextSlot = 0

    fun restore(shuffle: Boolean, original: List<Int>, slots: List<Int>) {
        shuffled = shuffle
        this.original = original.toList()
        nextSlot = (slots.maxOrNull() ?: -1) + 1
    }

    fun newOrder(count: Int, start: Int, shuffle: Boolean = shuffled): List<Int> {
        val slots = List(count) { nextSlot++ }
        shuffled = shuffle
        original = slots.takeIf { shuffle }.orEmpty()
        if (!shuffle || slots.isEmpty()) return slots
        val selected = slots[start]
        return listOf(selected) + slots.filter { it != selected }.shuffled(random)
    }

    fun add(count: Int, afterSlot: Int?): List<Int> {
        val added = List(count) { nextSlot++ }
        if (shuffled) {
            val at = if (afterSlot == null) original.size else original.indexOf(afterSlot) + 1
            original = buildList(original.size + added.size) {
                addAll(original.subList(0, at))
                addAll(added)
                addAll(original.subList(at, original.size))
            }
        }
        return added
    }

    fun remove(slot: Int) {
        if (shuffled) original = original.filterNot { it == slot }
    }

    fun clear() {
        original = emptyList()
    }

    fun setShuffle(current: List<Int>, index: Int, enabled: Boolean): List<Int> {
        if (shuffled == enabled) return current
        shuffled = enabled
        if (!enabled) return original.also { original = emptyList() }
        original = current.toList()
        val prefix = (index + 1).coerceIn(0, current.size)
        return current.take(prefix) + current.drop(prefix).shuffled(random)
    }

    fun <T> shuffle(
        items: List<T>,
        index: Int,
        enabled: Boolean,
        slot: (T) -> Int,
        replace: (Int, Int, List<T>) -> Unit,
    ) {
        val current = items.map(slot)
        val target = setShuffle(current, index, enabled)
        if (target == current) return
        val bySlot = items.associateBy(slot)
        val boundary = (index + 1).coerceIn(0, items.size)
        val targetBoundary = if (index in items.indices) target.indexOf(current[index]) + 1 else boundary

        // Replace each changed range in one edit. Leave the playing source in the timeline.
        val tail = target.drop(targetBoundary)
        if (tail != current.drop(boundary)) {
            replace(boundary, items.size, tail.map(bySlot::getValue))
        }
        val head = target.take((targetBoundary - 1).coerceAtLeast(0))
        val headEnd = (boundary - 1).coerceAtLeast(0)
        if (head != current.take(headEnd)) {
            replace(0, headEnd, head.map(bySlot::getValue))
        }
    }
}
