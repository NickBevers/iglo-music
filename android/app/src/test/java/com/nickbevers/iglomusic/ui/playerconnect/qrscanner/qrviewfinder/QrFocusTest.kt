package com.nickbevers.iglomusic.ui.playerconnect.qrscanner.qrviewfinder

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrFocusTest {
    private val surface = IntSize(640, 480)

    @Test
    fun mapsTheTapThroughTheViewfinderTransformBeforeCreatingThePoint() {
        val point = mapTapToMeteringPoint(
            Offset(20f, 60f),
            surface,
            transform = { Offset(200f + 2f * it.y, 160f - 2f * it.x) },
            createPoint = { x, y -> Offset(x / surface.width, y / surface.height) },
        )

        assertEquals(Offset(0.5f, 0.25f), point)
    }

    @Test
    fun ignoresTapsThatMapOutsideTheSurface() {
        val point = mapTapToMeteringPoint(
            Offset(20f, 60f),
            surface,
            transform = { Offset(-it.x, it.y) },
            createPoint = { _, _ -> error("The point is outside the surface") },
        )

        assertNull(point)
    }
}
