package com.farolink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingOutcomeTest {
    @Test fun onlyAVideoThatWasKeptCanBeOpened() {
        assertTrue(recordingWasKept(androidx.camera.video.VideoRecordEvent.Finalize.ERROR_NONE))
        assertTrue(recordingWasKept(androidx.camera.video.VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE))
        assertFalse(recordingWasKept(androidx.camera.video.VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA))
        assertFalse(recordingWasKept(androidx.camera.video.VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED))
    }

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

    @Test fun audioIsAlignedToTheCaptureOfTheFirstFrame() {
        assertEquals(10_000_000L, firstFrameTimeUs(10_000_000, arrivalUs = 10_080_000))
        assertEquals(10_000_000L, firstFrameTimeUs(10_000_000, arrivalUs = 10_000_000))
    }

    @Test fun aFrameDatedByAnotherClockUsesItsArrival() {
        assertEquals(10_000_000L, firstFrameTimeUs(0, arrivalUs = 10_000_000))
        assertEquals(10_000_000L, firstFrameTimeUs(12_000_000, arrivalUs = 10_000_000))
        assertEquals(10_000_000L, firstFrameTimeUs(9_499_999, arrivalUs = 10_000_000))
    }

    @Test fun onlyTheMeasuredAacEncoderIsCorrected() {
        assertEquals(42_666L, aacDelayUs("c2.android.aac.encoder", 48_000))
        assertEquals(46_439L, aacDelayUs("OMX.google.aac.encoder", 44_100))
        assertEquals(0L, aacDelayUs("c2.vendor.aac.encoder", 48_000))
    }

    @Test fun aVideoWithoutAudioSamplesGetsTheLastOneSkipped() {
        val guard = EmptyAudioGuard()
        assertEquals(null, guard.missingSample())
        guard.skipped(byteArrayOf(1)); guard.skipped(byteArrayOf(2))
        assertEquals(listOf<Byte>(2), guard.missingSample()?.toList())
    }

    @Test fun recordedAudioNeedsNoReplacement() {
        val guard = EmptyAudioGuard()
        guard.skipped(byteArrayOf(1)); guard.written(); guard.skipped(byteArrayOf(2))
        assertEquals(null, guard.missingSample())
    }

    @Test fun recordingNeedsAMinimumOfFreeSpace() {
        assertFalse(hasRecordingSpace(MIN_RECORDING_BYTES - 1))
        assertTrue(hasRecordingSpace(MIN_RECORDING_BYTES))
        assertTrue(hasRecordingSpace(null))
    }
}
