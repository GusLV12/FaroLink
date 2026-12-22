package com.farolink.desktop

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.farolink.desktop.usb.AdbMonitor
import com.farolink.desktop.usb.ConnectionAssistant
import com.farolink.desktop.usb.UsbScanner
import com.farolink.protocol.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DesktopScreenTest {
    @get:Rule val compose = createComposeRule()
    private val phone = PairedDevice("phone", "Motorola", "fingerprint")
    private val store = object : DesktopSecureStore {
        var devices = listOf(phone)
        private val identity = IdentityCertificates.create()
        override fun loadIdentity() = identity
        override fun loadPairedDevices() = devices
        override fun savePairedDevices(devices: List<PairedDevice>) { this.devices = devices }
    }
    private val host = object : UsbAccessoryHost {
        override fun connect(id: Long, identity: TlsIdentity, listener: UsbHostListener) = Unit
        override fun send(frame: ProtocolFrame) = Unit
        override fun authorizeVideo(allowed: Boolean) = Unit
        override fun close() = Unit
    }

    private fun show(change: (DesktopUiState) -> DesktopUiState = { it }): DesktopViewModel {
        val model = DesktopViewModel(host, store).also { it.start() }
        val assistant = ConnectionAssistant(UsbScanner { emptyList() }, object : AdbMonitor {
            override fun serverRunning() = false
            override fun closeServer() = true
        })
        compose.setContent { FaroDesktopTheme { DesktopScreen(change(model.state()), model, assistant.state(), assistant) } }
        return model
    }

    @Test fun `a phone can be forgotten while it transmits, after confirming`() {
        show { it.copy(session = SessionState.TRANSMITTING) }
        compose.onNodeWithText("Olvidar").performScrollTo().performClick()
        compose.onNodeWithText("¿Olvidar Motorola?").assertIsDisplayed()
        assertEquals(listOf(phone), store.devices)
        compose.onNodeWithText("Olvidar teléfono").performClick()
        compose.waitForIdle()
        assertTrue(store.devices.isEmpty())
    }

    @Test fun `cancelling keeps the phone paired`() {
        show()
        compose.onNodeWithText("Olvidar").performScrollTo().performClick()
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("¿Olvidar Motorola?").assertDoesNotExist()
        assertEquals(listOf(phone), store.devices)
    }

    @Test fun `the start screen opens webcam detection`() {
        val model = show()
        compose.onNodeWithText("Ver webcams USB").performScrollTo().performClick()
        assertEquals(ConnectionMode.UVC_WEBCAM, model.state().selectedMode)
    }

    @Test fun `webcam screen lists cameras and returns`() {
        show { it.copy(selectedMode = ConnectionMode.UVC_WEBCAM, uvcCameras = listOf(UvcCamera("id", "Webcam integrada"))) }
        compose.onNodeWithText("Webcam integrada").assertExists()
        compose.onNodeWithText("Volver al modo seguro").assertExists()
    }

    @Test fun `session panel tells when PC audio is in use`() {
        show { it.copy(session = SessionState.TRANSMITTING, audioInUse = "Micrófono") }
        compose.onNodeWithText("Audio de la PC: en uso").assertExists()
        compose.onNodeWithText("Audio de la PC: desactivado").assertDoesNotExist()
    }
}
