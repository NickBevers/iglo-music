package com.nickbevers.iglomusic.ui.home.homeplaylistcover

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistCoverImagesTest {
    @Test
    fun zeroRealImagesLeaveTheLogoSlotEvenWithFourPlaceholderCells() = runTest {
        val placeholders = listOf("orange", "orange", "orange", "blue")
        val images = playlistCoverImages<String>(placeholders) { null }

        assertTrue(images.isEmpty())
    }

    @Test
    fun threeRealImagesUseOnlyTheFirstSuccessfulLoad() = runTest {
        val images = playlistCoverImages(listOf("missing", "a", "b", "c")) {
            it.takeUnless { id -> id == "missing" }
        }

        assertEquals(listOf("a"), images)
    }

    @Test
    fun fourRealImagesFillTheGridInOrderEvenWhenAnEarlierLoadFails() = runTest {
        val images = playlistCoverImages(listOf("a", "missing", "b", "c", "d", "e")) {
            it.takeUnless { id -> id == "missing" }
        }

        assertEquals(listOf("a", "b", "c", "d"), images)
    }
}
