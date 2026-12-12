package com.nickbevers.iglomusic.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingQueueMovesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun invalidLineIsDiscardedOnceAndLaterMovesCanBeSaved() {
        val file = folder.newFile().apply { writeText("old next\nmissing\n") }
        var warnings = 0
        val pending = PendingQueueMoves(file) { warnings++ }

        assertTrue(pending.snapshot().isEmpty())
        assertFalse(file.exists())
        assertTrue(pending.snapshot().isEmpty())
        assertEquals(1, warnings)

        val move = mapOf("before" to "after")
        pending.add(move)
        assertEquals(move, PendingQueueMoves(file) { error("Expected a valid move file") }.snapshot())
    }
}
