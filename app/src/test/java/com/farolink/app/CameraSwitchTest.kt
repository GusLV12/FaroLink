package com.farolink.app

import com.farolink.protocol.VideoProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraSwitchTest {
    private val sd30 = VideoProfile(640, 480, 30)
    private val hd15 = VideoProfile(1280, 720, 15)
    private val hd30 = VideoProfile(1280, 720, 30)
    private val hd60 = VideoProfile(1280, 720, 60)
    private val full30 = VideoProfile(1920, 1080, 30)

    @Test fun onlyTheCameraXRouteKeepsOneFile() {
        assertTrue(recordingSurvivesChange(encoderRoute = false, targetFps = 30))
        assertFalse(recordingSurvivesChange(encoderRoute = false, targetFps = 60))
        assertFalse(recordingSurvivesChange(encoderRoute = true, targetFps = 60))
        assertFalse(recordingSurvivesChange(encoderRoute = true, targetFps = 30))
    }

    @Test fun keepsAQualityThatTheOtherCameraOffers() = assertEquals(full30, profileForCamera(full30, listOf(hd30, full30)))

    @Test fun lowersOnlyWhatTheOtherCameraLacks() {
        assertEquals(hd30, profileForCamera(hd60, listOf(sd30, hd15, hd30, full30)))
        assertEquals(hd30, profileForCamera(full30, listOf(sd30, hd15, hd30, hd60)))
    }

    @Test fun usesTheSmallestQualityWhenNothingLowerExists() = assertEquals(hd30, profileForCamera(sd30, listOf(full30, hd30)))

    @Test fun keepsTheSelectionWhenQualitiesAreUnknown() = assertEquals(hd60, profileForCamera(hd60, emptyList()))

    @Test fun aQualityMissingOnTheNewCameraIsNotAWayBack() {
        val fast = VideoProfile(1920, 1080, 60)
        val plain = VideoProfile(1280, 720, 30)
        assertEquals(plain, lastWorkingForCamera(fast, plain, listOf(plain)))
        assertEquals(fast, lastWorkingForCamera(fast, plain, listOf(plain, fast)))
        assertEquals(fast, lastWorkingForCamera(fast, plain, emptyList()))
    }

    @Test fun recordingWaitsForTheNextRouteAfter60Fps() {
        assertFalse(canRecordWhileChanging(supported = true, encoderRoute = true))
        assertTrue(canRecordWhileChanging(supported = true, encoderRoute = false))
        assertFalse(canRecordWhileChanging(supported = false, encoderRoute = false))
    }
}
