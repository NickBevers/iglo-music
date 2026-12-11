package com.nickbevers.iglomusic.ui.downloads

import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.PinState
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.DownloadStatus
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPresentationTest {
    @Test
    fun mapsAllPinStates() {
        assertEquals(DownloadStatus.Label(R.string.download_action, R.drawable.ic_tab_downloads), PinState.None.status())
        assertEquals(DownloadStatus.Label(R.string.download_done, R.drawable.ic_download_done), PinState.Done.status())
        assertEquals(DownloadStatus.Progress(3, 12, R.string.download_queued_announcement), PinState.Queued(3, 12).status())
        assertEquals(
            DownloadStatus.Progress(3, 12, R.string.download_progress_count),
            PinState.Downloading(3, 12, 42).status(),
        )
        val reason = "The library token was rejected."
        assertEquals(DownloadStatus.Failure(reason), PinState.Failed(reason).status())
    }

    @Test
    fun progressCountsSongsAndHandlesAnEmptyTotal() {
        assertEquals(0.25f, DownloadStatus.Progress(3, 12, R.string.download_progress_count).fraction, 0f)
        assertEquals(0f, DownloadStatus.Progress(0, 0, R.string.download_progress_count).fraction, 0f)
    }

    @Test
    fun spaceUsesTheFormatterResultAndPassesThroughTheByteCount() {
        val formatSize: (Long) -> String = { bytes ->
            when (bytes) {
                0L -> "0 B"
                1_200_000_000L -> "1.2 GB"
                else -> error("Unexpected size")
            }
        }
        val label: (String) -> String = { size -> "$size on this phone" }
        assertEquals("0 B on this phone", downloadSpaceText(0, formatSize, label))
        assertEquals("1.2 GB on this phone", downloadSpaceText(1_200_000_000, formatSize, label))
    }

    @Test
    fun waitsOnlyWhenAnUnmeteredNetworkIsRequiredAndUnavailable() {
        assertTrue(waitingForWifi(hasPendingPins = true, allowMobileData = false, hasUnmeteredNetwork = false))
        assertFalse(waitingForWifi(hasPendingPins = false, allowMobileData = false, hasUnmeteredNetwork = false))
        assertFalse(waitingForWifi(hasPendingPins = true, allowMobileData = false, hasUnmeteredNetwork = true))
        assertFalse(waitingForWifi(hasPendingPins = true, allowMobileData = true, hasUnmeteredNetwork = false))
        assertFalse(waitingForWifi(hasPendingPins = true, allowMobileData = true, hasUnmeteredNetwork = true))
    }
}
