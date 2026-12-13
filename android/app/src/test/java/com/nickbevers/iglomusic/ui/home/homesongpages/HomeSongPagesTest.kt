package com.nickbevers.iglomusic.ui.home.homesongpages

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSongPagesTest {
    @Test
    fun onePageFillsTheAvailableWidth() {
        assertEquals(368, pageWidth(pageCount = 1, availableSpace = 368))
    }

    @Test
    fun severalPagesLeaveRoomForTheNextColumn() {
        assertEquals(302, pageWidth(pageCount = 2, availableSpace = 368))
        assertEquals(564, pageWidth(pageCount = 4, availableSpace = 688))
    }

    private fun pageWidth(pageCount: Int, availableSpace: Int): Int = with(songPageSize(pageCount)) {
        Density(1f).calculateMainAxisPageSize(availableSpace, pageSpacing = 8)
    }
}
