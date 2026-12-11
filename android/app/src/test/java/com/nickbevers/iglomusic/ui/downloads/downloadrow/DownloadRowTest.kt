package com.nickbevers.iglomusic.ui.downloads.downloadrow

import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadRowTest {
    @Test
    fun countsSongsAcrossDownloadStates() {
        val progress = listOf(
            PinProgress("one", DownloadState.DONE, 32, null),
            PinProgress("two", DownloadState.QUEUED, 0, null),
            PinProgress("three", DownloadState.FAILED, 0, "Failed"),
            PinProgress("four", null, null, null),
        )

        assertEquals(4, progress.songCount())
    }

    @Test
    fun distinguishesAnEmptyPinFromAMissingPin() {
        assertEquals(0, listOf(PinProgress(null, null, null, null)).songCount())
        assertNull(emptyList<PinProgress>().songCount())
    }
}
