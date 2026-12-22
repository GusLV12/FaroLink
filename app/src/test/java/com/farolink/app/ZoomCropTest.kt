package com.farolink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ZoomCropTest {
    @Test fun noZoomUsesTheWholeSensor() = assertEquals(ZoomCrop(0, 0, 4000, 3000), zoomCrop(4000, 3000, 1f))

    @Test fun zoomIsCenteredAndKeepsTheProportions() {
        assertEquals(ZoomCrop(1000, 750, 3000, 2250), zoomCrop(4000, 3000, 2f))
        assertEquals(ZoomCrop(1500, 1125, 2500, 1875), zoomCrop(4000, 3000, 4f))
    }

    @Test fun rejectsAnAreaLargerThanTheSensor() {
        listOf(0.5f, 0f, Float.NaN).forEach { ratio -> assertThrows(IllegalArgumentException::class.java) { zoomCrop(4000, 3000, ratio) } }
    }
}
