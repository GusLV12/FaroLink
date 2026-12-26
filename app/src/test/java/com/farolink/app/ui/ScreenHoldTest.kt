package com.farolink.app.ui

import com.farolink.app.RecordingPhase
import org.junit.Assert.assertEquals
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

    @Test fun theScreenIsHeldUntilTheRecordingIsSaved() {
        RecordingPhase.entries.forEach { assertEquals(it.name, it != RecordingPhase.IDLE, turningWouldEndRecording(it)) }
    }
}
