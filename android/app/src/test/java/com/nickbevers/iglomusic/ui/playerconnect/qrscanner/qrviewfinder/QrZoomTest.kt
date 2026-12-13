package com.nickbevers.iglomusic.ui.playerconnect.qrscanner.qrviewfinder

import org.junit.Assert.assertEquals
import org.junit.Test

class QrZoomTest {
    @Test
    fun zoomClampsToCameraRange() {
        assertEquals(0.7f, clampQrZoom(0.4f, 0.7f, 4f), 0f)
        assertEquals(1.6f, clampQrZoom(1.6f, 0.7f, 4f), 0f)
        assertEquals(4f, clampQrZoom(5f, 0.7f, 4f), 0f)
        assertEquals(1f, clampQrZoom(2f, 1f, 1f), 0f)
    }

    @Test
    fun selectsThePresetAtOneAndTwo() {
        assertEquals(
            listOf(QrZoomChip(1f, "1x", true), QrZoomChip(2f, "2x", false)),
            qrZoomChips(1f, 2f),
        )
        assertEquals(
            listOf(QrZoomChip(1f, "1x", false), QrZoomChip(2f, "2x", true)),
            qrZoomChips(2f, 2f),
        )
    }

    @Test
    fun nearestPresetShowsTheLiveZoom() {
        assertEquals(
            listOf(QrZoomChip(1f, "1.3x", true), QrZoomChip(2f, "2x", false), QrZoomChip(3f, "3x", false)),
            qrZoomChips(1.26f, 4f),
        )
        assertEquals(
            listOf(QrZoomChip(1f, "1x", false), QrZoomChip(2f, "1.6x", true), QrZoomChip(3f, "3x", false)),
            qrZoomChips(1.6f, 4f),
        )
        assertEquals(QrZoomChip(3f, "2.7x", true), qrZoomChips(2.7f, 4f).last())
        assertEquals(QrZoomChip(3f, "4x", true), qrZoomChips(4f, 4f).last())
    }

    @Test
    fun hidesTwoWhenItExceedsTheCameraRange() {
        assertEquals(listOf(QrZoomChip(1f, "1.6x", true)), qrZoomChips(1.6f, 1.8f))
    }

    @Test
    fun hidesThreeWhenItExceedsTheCameraRange() {
        assertEquals(
            listOf(QrZoomChip(1f, "1x", false), QrZoomChip(2f, "2.5x", true)),
            qrZoomChips(2.5f, 2.5f),
        )
    }
}
