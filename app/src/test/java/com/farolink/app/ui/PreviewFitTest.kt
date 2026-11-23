package com.farolink.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewFitTest {
    @Test fun landscapeFrameFitsPortraitViewAfterRotation() {
        val (x, y) = previewFit(400, 800, 1280, 720, 90, 0)
        assertEquals(400f, 400 * x, 0.01f)
        assertEquals(711.111f, 800 * y, 0.01f)
    }

    @Test fun landscapeFrameIsCenteredWithoutCropping() {
        val (x, y) = previewFit(800, 400, 1280, 720, 90, 90)
        assertEquals(400f, 800 * x, 0.01f)
        assertEquals(711.111f, 400 * y, 0.01f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidRotation() { previewFit(800, 400, 1280, 720, 90, 45) }

    @Test fun inverseOrientationsRetainTheSameFit() {
        val portrait = previewFit(400, 800, 1920, 1080, 90, 0)
        val portraitUpsideDown = previewFit(400, 800, 1920, 1080, 90, 180)
        val landscape = previewFit(800, 400, 1920, 1080, 90, 90)
        val landscapeReverse = previewFit(800, 400, 1920, 1080, 90, 270)
        assertEquals(portrait.first, portraitUpsideDown.first, 0.0001f)
        assertEquals(portrait.second, portraitUpsideDown.second, 0.0001f)
        assertEquals(landscape.first, landscapeReverse.first, 0.0001f)
        assertEquals(landscape.second, landscapeReverse.second, 0.0001f)
    }
}
