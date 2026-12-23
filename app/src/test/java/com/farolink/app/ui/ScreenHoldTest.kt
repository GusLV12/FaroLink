package com.farolink.app.ui

import com.farolink.app.CameraFacing
import com.farolink.app.RecordingPhase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenHoldTest {
    @Test fun onlyA60FpsRecordingHoldsTheScreen() {
        assertTrue(turningWouldEndRecording(RecordingPhase.STARTING, CameraFacing.BACK, 60))
        assertTrue(turningWouldEndRecording(RecordingPhase.RECORDING, CameraFacing.BACK, 60))
        assertFalse(turningWouldEndRecording(RecordingPhase.IDLE, CameraFacing.BACK, 60))
        assertFalse(turningWouldEndRecording(RecordingPhase.RECORDING, CameraFacing.BACK, 30))
        assertFalse(turningWouldEndRecording(RecordingPhase.RECORDING, CameraFacing.FRONT, 60))
    }
}
