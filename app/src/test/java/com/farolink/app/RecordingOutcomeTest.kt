package com.farolink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingOutcomeTest {
    @Test fun aFailureHalfwayKeepsAClosedFile() {
        val outcome = recordingOutcome("Falló la escritura.", hasVideo = true, closeError = null)
        assertTrue(outcome.keep)
        assertEquals("Falló la escritura. Se conservó lo grabado hasta ese momento.", outcome.message)
    }

    @Test fun aFileThatCannotBeClosedOrHasNoVideoIsDiscarded() {
        assertEquals(RecordingOutcome(false, "No se pudo cerrar el archivo: error"), recordingOutcome(null, true, "error"))
        assertEquals(RecordingOutcome(false, "Falló la escritura."), recordingOutcome("Falló la escritura.", true, "error"))
        assertEquals(RecordingOutcome(false, "No se grabó ningún fotograma."), recordingOutcome(null, false, null))
    }

    @Test fun aNormalStopKeepsTheFileWithoutAWarning() = assertEquals(RecordingOutcome(true, null), recordingOutcome(null, true, null))

    @Test fun recordingNeedsAMinimumOfFreeSpace() {
        assertFalse(hasRecordingSpace(MIN_RECORDING_BYTES - 1))
        assertTrue(hasRecordingSpace(MIN_RECORDING_BYTES))
        assertTrue(hasRecordingSpace(null))
    }
}
