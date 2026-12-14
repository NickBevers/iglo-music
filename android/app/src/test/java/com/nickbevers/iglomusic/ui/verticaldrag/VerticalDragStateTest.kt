package com.nickbevers.iglomusic.ui.verticaldrag

import org.junit.Assert.assertEquals
import org.junit.Test

class VerticalDragStateTest {
    private val queue = listOf(0f, 0.45f, 1f)
    private val player = listOf(0f, 1f)

    @Test
    fun slowReleaseUsesTheNearestAnchor() {
        assertEquals(0f, settleAnchor(queue, 0.22f, 0.49f, 0.5f))
        assertEquals(0.45f, settleAnchor(queue, 0.23f, -0.49f, 0.5f))
        assertEquals(0.45f, settleAnchor(queue, 0.72f, 0f, 0.5f))
        assertEquals(1f, settleAnchor(queue, 0.73f, 0f, 0.5f))
        assertEquals(0f, settleAnchor(player, 0.49f, 0f, 0.5f))
        assertEquals(1f, settleAnchor(player, 0.51f, 0f, 0.5f))
    }

    @Test
    fun fastReleaseUsesTheNextAnchorInTheFlingDirection() {
        assertEquals(0.45f, settleAnchor(queue, 0.1f, 0.5f, 0.5f))
        assertEquals(0.45f, settleAnchor(queue, 0.9f, -0.5f, 0.5f))
        assertEquals(1f, settleAnchor(queue, 0.45f, 0.5f, 0.5f))
        assertEquals(0f, settleAnchor(queue, 0.45f, -0.5f, 0.5f))
        assertEquals(1f, settleAnchor(player, 0.1f, 0.5f, 0.5f))
    }

    @Test
    fun aFlickCanOpenOrCloseTheQueueCardBeforeTheMidpoint() {
        val anchors = listOf(0f, 1f)
        assertEquals(1f, settleAnchor(anchors, 0.8f, -0.49f, 0.5f))
        assertEquals(0f, settleAnchor(anchors, 0.8f, -0.5f, 0.5f))
        assertEquals(0f, settleAnchor(anchors, 0.2f, 0.49f, 0.5f))
        assertEquals(1f, settleAnchor(anchors, 0.2f, 0.5f, 0.5f))
    }

    @Test
    fun outwardFlingStaysAtTheEnd() {
        assertEquals(0f, settleAnchor(queue, 0f, -0.5f, 0.5f))
        assertEquals(1f, settleAnchor(queue, 1f, 0.5f, 0.5f))
    }
}
