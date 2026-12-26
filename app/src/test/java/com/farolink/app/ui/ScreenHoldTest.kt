package com.farolink.app.ui

import com.farolink.app.CameraFacing
import com.farolink.app.RecordingPhase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenHoldTest {
    @Test fun thePhoneTapsWhenTheRecordingBeginsAndEnds() {
        assertTrue(recordingTurned(RecordingPhase.STARTING, RecordingPhase.RECORDING))
        assertTrue(recordingTurned(RecordingPhase.RECORDING, RecordingPhase.STOPPING))
        assertTrue(recordingTurned(RecordingPhase.RECORDING, RecordingPhase.IDLE))
        assertFalse(recordingTurned(RecordingPhase.IDLE, RecordingPhase.STARTING))
        assertFalse(recordingTurned(RecordingPhase.STOPPING, RecordingPhase.IDLE))
        assertFalse(recordingTurned(RecordingPhase.RECORDING, RecordingPhase.RECORDING))
    }

    @Test fun onlyA60FpsRecordingHoldsTheScreen() {
        assertTrue(turningWouldEndRecording(RecordingPhase.STARTING, CameraFacing.BACK, 60))
        assertTrue(turningWouldEndRecording(RecordingPhase.RECORDING, CameraFacing.BACK, 60))
        assertFalse(turningWouldEndRecording(RecordingPhase.IDLE, CameraFacing.BACK, 60))
        assertFalse(turningWouldEndRecording(RecordingPhase.RECORDING, CameraFacing.BACK, 30))
        assertFalse(turningWouldEndRecording(RecordingPhase.RECORDING, CameraFacing.FRONT, 60))
    }
}
