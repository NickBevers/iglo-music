package com.nickbevers.iglomusic.ui.downloads.downloadsyncstatus

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadSyncStatusTest {
    @Test
    fun freshSyncUsesJustNowUntilTheFirstMinute() {
        val lastGood = 1_000L
        assertEquals("just now", formatSyncAge(lastGood, lastGood, "just now") { _, _ -> error("Too soon") })
        assertEquals("just now", formatSyncAge(lastGood, 60_999L, "just now") { _, _ -> error("Too soon") })
        assertEquals("1 min ago", formatSyncAge(lastGood, 61_000L, "just now") { _, _ -> "1 min ago" })
    }
}
