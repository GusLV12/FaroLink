package com.farolink.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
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

    @Test fun `phones with the same name are told apart by their fingerprint`() {
        val other = PairedDevice("other", "Motorola", "0123456789abcdef0123456789abcdef")
        store.devices = listOf(phone, other)
        show()
        compose.onNodeWithText("Huella: fingerprint").assertExists()
        compose.onNodeWithContentDescription("Olvidar Motorola, huella 0123456789abcdef01234567…").performScrollTo().performClick()
        compose.onNodeWithText("Huella: 0123456789abcdef01234567…\n\nSi está", substring = true).assertExists()
        compose.onNodeWithText("Olvidar teléfono").performClick()
        compose.waitForIdle()
        assertEquals(listOf(phone), store.devices)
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

    /** 800 x 560 is what the first window leaves for the content. */
    @Test fun `the whole video and the stop button fit in the first window`() {
        val model = DesktopViewModel(host, store).also { it.start() }
        val assistant = ConnectionAssistant(UsbScanner { emptyList() }, object : AdbMonitor {
            override fun serverRunning() = false
            override fun closeServer() = true
        })
        val state = model.state().copy(session = SessionState.TRANSMITTING, audioInUse = "Micrófono")
        compose.setContent { FaroDesktopTheme { Box(Modifier.requiredSize(800.dp, 560.dp)) { DesktopScreen(state, model, assistant.state(), assistant) } } }
        val video = compose.onNodeWithTag("video").getUnclippedBoundsInRoot()
        val stop = compose.onNodeWithText("Desconectar").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("El vídeo termina en ${video.bottom} y el botón empieza en ${stop.top}", video.bottom <= stop.top)
        assertTrue(video.bottom - video.top >= 200.dp)
    }

    @Test fun `the preview keeps the proportions of the image`() {
        val image = java.nio.ByteBuffer.allocate(8).putInt(1280).putInt(720).array()
        assertEquals(16f / 9f, previewAspect(null, 0), .001f)
        assertEquals(16f / 9f, previewAspect(image, 180), .001f)
        assertEquals(9f / 16f, previewAspect(image, 90), .001f)
    }

    @Test fun `session panel tells when PC audio is in use`() {
        show { it.copy(session = SessionState.TRANSMITTING, audioInUse = "Micrófono") }
        compose.onNodeWithText("Audio de la PC: en uso").assertExists()
        compose.onNodeWithText("Audio de la PC: desactivado").assertDoesNotExist()
    }
}
