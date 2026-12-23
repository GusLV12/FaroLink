package com.farolink.app.ui

import com.farolink.app.AndroidUiState
import com.farolink.app.RECORDING_MESSAGE
import com.farolink.app.RecordingAudio
import com.farolink.app.RecordingPhase
import com.farolink.protocol.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveControlsTest {
    private val ready = RecordingControls(supported = true)

    @Test fun zoomOffersOnlyWhatTheCameraReaches() {
        assertEquals(emptyList<Float>(), zoomStops(1f, 1f))
        assertEquals(listOf(1f, 2f, 4f), zoomStops(1f, 8f))
        assertEquals(listOf(.6f, 1f, 2f), zoomStops(.6f, 3f))
        assertEquals(listOf(1f, 1.5f), zoomStops(1f, 1.5f))
    }

    @Test fun noteStaysSilentWhileAllGoesWell() {
        assertEquals("", liveNote(true, "Transmitiendo por USB cifrado.", ready, QualityControls(status = "Vídeo recibido.")))
        assertEquals("", liveNote(true, "", ready.copy(phase = RecordingPhase.RECORDING, message = RECORDING_MESSAGE, audio = RecordingAudio.ACTIVE), QualityControls()))
    }

    @Test fun noteExplainsWhatNeedsAttention() {
        assertEquals("Iniciando", liveNote(false, "Iniciando", ready, QualityControls()))
        assertEquals("Aplicando", liveNote(true, "", ready.copy(message = "Otro"), QualityControls(pending = true, status = "Aplicando")))
        assertEquals("Sin espacio", liveNote(true, "", ready.copy(message = "Sin espacio"), QualityControls()))
        assertTrue(liveNote(true, "", RecordingControls(), QualityControls()).contains("no está disponible"))
        val lost = ready.copy(phase = RecordingPhase.RECORDING, message = RECORDING_MESSAGE, audio = RecordingAudio.UNAVAILABLE)
        assertTrue(liveNote(true, "", lost, QualityControls()).contains("sin audio"))
    }

    @Test fun darkCameraScreenOnlyWhenNothingCoversIt() {
        assertTrue(AndroidUiState(deviceName = "Prueba", session = SessionState.TRANSMITTING).cameraScreenVisible)
        assertFalse(AndroidUiState(deviceName = "Prueba", session = SessionState.TRANSMITTING, settingsVisible = true).cameraScreenVisible)
        assertFalse(AndroidUiState(deviceName = "Prueba", session = SessionState.AWAITING_APPROVAL).cameraScreenVisible)
    }
}
