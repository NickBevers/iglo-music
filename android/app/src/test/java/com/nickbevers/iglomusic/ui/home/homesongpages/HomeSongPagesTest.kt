package com.nickbevers.iglomusic.ui.home.homesongpages

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSongPagesTest {
    @Test
    fun shortShelfUsesOneColumn() {
        assertEquals(1, songPageCount(4))
        assertEquals(listOf(0..3), songPageColumns(4, 0))
    }

    @Test
    fun pagesHoldTwoColumnsInPlaybackOrder() {
        assertEquals(2, songPageCount(14))
        assertEquals(listOf(0..3, 4..7), songPageColumns(14, 0))
        assertEquals(listOf(8..11, 12..13), songPageColumns(14, 1))
    }

    @Test
    fun incompleteLastPageKeepsItsRemainingSongs() {
        assertEquals(2, songPageCount(9))
        assertEquals(listOf(8..8), songPageColumns(9, 1))
        assertEquals(0, songPageCount(0))
    }
}
