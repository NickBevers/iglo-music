package com.nickbevers.iglomusic.playback

import androidx.media3.common.Player
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueEditorTest {
    @Test
    fun removingCurrentStartsTheSuccessorAndClearsOnlyItsFailedSlot() {
        val fixture = Fixture(3, current = 1)
        fixture.editor.removeAt(1)
        assertEquals(listOf(0, 2), fixture.slots)
        assertEquals(listOf(0, 2), fixture.order.original)
        assertEquals(setOf(0), fixture.skipped)
        assertEquals(setOf(0), fixture.failed)
        assertEquals(listOf("remove:1", "play:1"), fixture.actions)
        assertFalse(fixture.stopped)
    }

    @Test
    fun removingTheOnlyItemStopsAndEmptiesTheQueue() {
        val fixture = Fixture(1, current = 0)
        fixture.editor.removeAt(0)
        assertTrue(fixture.slots.isEmpty())
        assertTrue(fixture.stopped)
        assertEquals(listOf("pause", "remove:0", "stop"), fixture.actions)
    }

    @Test
    fun removingTheCurrentTailStopsAtThePreviousItemOrWrapsWithRepeatAll() {
        val fixture = Fixture(3, current = 2)
        fixture.editor.removeAt(2)
        assertEquals(listOf("pause", "remove:2", "stop", "seek:1"), fixture.actions)
        assertTrue(fixture.stopped)

        val repeating = Fixture(3, current = 2, repeat = Player.REPEAT_MODE_ALL)
        repeating.editor.removeAt(2)
        assertEquals(listOf("remove:2", "play:0"), repeating.actions)
        assertFalse(repeating.stopped)
    }

    @Test
    fun clearStopsPlaybackAndDropsItemsAndFailuresFromBothOrders() {
        val fixture = Fixture(3, current = 1)
        fixture.editor.clear()
        assertEquals(listOf("pause", "stop", "clear"), fixture.actions)
        assertTrue(fixture.stopped)
        assertTrue(fixture.slots.isEmpty())
        assertTrue(fixture.order.original.isEmpty())
        assertTrue(fixture.skipped.isEmpty())
        assertTrue(fixture.failed.isEmpty())
    }

    @Test
    fun rejectsAddsAndReplacementPlaysThatWouldExceedTenThousand() {
        val editor = Fixture(9_999, current = 0).editor
        editor.checkCapacity(QueueEdit.PLAY, 10_000)
        editor.checkCapacity(QueueEdit.ADD, 1)
        assertThrows(QueueLimitExceeded::class.java) {
            editor.checkCapacity(QueueEdit.PLAY, 10_001)
        }
        assertThrows(QueueLimitExceeded::class.java) {
            editor.checkCapacity(QueueEdit.ADD, 2)
        }
    }

    private class Fixture(count: Int, current: Int, repeat: Int = Player.REPEAT_MODE_OFF) {
        val slots = (0 until count).toMutableList()
        val actions = mutableListOf<String>()
        val order = QueueOrder().apply { restore(true, slots, slots) }
        val skipped = mutableSetOf(0, 1)
        val failed = skipped.toMutableSet()
        var stopped = false

        private val player = Proxy.newProxyInstance(
            Player::class.java.classLoader, arrayOf(Player::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getMediaItemCount" -> slots.size
                "getCurrentMediaItemIndex" -> current
                "getRepeatMode" -> repeat
                "pause", "stop" -> actions.add(method.name)
                "removeMediaItem" -> {
                    val index = args[0] as Int
                    actions.add("remove:$index")
                    slots.removeAt(index)
                }
                "clearMediaItems" -> {
                    actions.add("clear")
                    slots.clear()
                }
                "seekToDefaultPosition" -> actions.add("seek:${args[0]}")
                else -> error("Unexpected call to ${method.name}")
            }
        } as Player

        val editor = QueueEditor(
            player, order, skipped, failed, slots::get,
            playAt = { actions.add("play:$it") },
            markStopped = { stopped = true },
        )
    }
}
