package com.farolink.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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

    @Test fun `the background can be blurred from the window`() {
        val model = show()
        compose.onNodeWithText("Desenfocar fondo").performScrollTo().performClick()
        assertTrue(model.state().backgroundBlur)
        model.setBackgroundBlur(false)
        assertEquals("", model.state().backgroundStatus)
        model.close()
    }

    @Test fun `the strength can be chosen only while the room is blurred`() {
        val model = show { it.copy(backgroundBlur = true, blurStrength = BlurStrength.STRONG) }
        compose.onNodeWithContentDescription("Intensidad fuerte").performScrollTo().assertIsSelected()
        compose.onNodeWithContentDescription("Intensidad máxima").assertIsNotSelected().performClick()
        assertEquals(BlurStrength.MAXIMUM, model.state().blurStrength)
        model.close()
    }

    @Test fun `without a blur there is no strength to choose`() {
        show().close()
        compose.onNodeWithContentDescription("Intensidad normal").assertDoesNotExist()
    }

    @Test fun `new faces are captured only when asked and can be seen and deleted`() {
        val photo = java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_RGB).jpeg()
        show { it.copy(session = SessionState.TRANSMITTING, faces = FaceUiState(enabled = true, faces = 1, captures = listOf(FaceCaptureRow("a", 1_800_000_000_000, photo, true)))) }.use {
            compose.onNodeWithText("Capturar rostros nuevos").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Poner nombre").assertDoesNotExist()
            compose.onNodeWithText("Ver capturas (1)").performScrollTo().performClick()
            compose.onNodeWithText("Poner nombre").performScrollTo().performClick()
            compose.onNodeWithText("Registrar").assertIsNotEnabled()
            compose.onNodeWithText("Se usará la cara de la captura, y la foto se borrará.").assertExists()
        }
    }

    @Test fun `the blur is not said to be active once the session ended`() {
        val on = DesktopUiState(backgroundBlur = true, backgroundStatus = DesktopViewModel.BLUR_ACTIVE)
        assertEquals(DesktopViewModel.BLUR_ACTIVE, blurDetail(on.copy(session = SessionState.TRANSMITTING)))
        assertEquals(DesktopViewModel.BLUR_WAITING, blurDetail(on.copy(session = SessionState.DISCONNECTED)))
        assertTrue("mira a la cámara" in blurDetail(on.copy(session = SessionState.TRANSMITTING, backgroundNobody = true)))
    }

    @Test fun `the chosen picture is shown and can be turned off`() {
        val picture = BackgroundPicture(java.awt.image.BufferedImage(16, 9, java.awt.image.BufferedImage.TYPE_INT_RGB))
        show { it.copy(backgroundPicture = picture, backgroundImage = true) }
        compose.onNodeWithText("Fondo con imagen").performScrollTo().assertIsOn()
        compose.onNodeWithText("Desenfocar fondo").performScrollTo().assertIsOff()
        compose.onNodeWithContentDescription("Imagen de fondo elegida").assertExists()
        compose.onNodeWithText("Cambiar imagen").assertExists()
    }

    @Test fun `each effect is a switch that tells its state`() {
        show { it.copy(virtualCameraEnabled = true) }
        compose.onNodeWithText("Cámara virtual").performScrollTo().assertIsOn()
        compose.onNodeWithText("Desenfocar fondo").performScrollTo().assertIsOff()
        compose.onNodeWithText("Detectar rostros").performScrollTo().assertIsOff()
    }

    @Test fun `the first phone is linked, later ones can also reconnect`() {
        store.devices = emptyList()
        show()
        compose.onNodeWithText("Reconectar teléfono vinculado").assertDoesNotExist()
        compose.onNodeWithText("Vincular teléfono").performScrollTo().performClick()
    }

    @Test fun `an attempt says it is connecting and can be cancelled`() {
        val model = show { it.copy(connecting = true, status = "Esperando teléfono.") }
        compose.onNodeWithText("Conectando…").assertExists()
        compose.onNodeWithText("Cámara apagada").assertDoesNotExist()
        compose.onNodeWithText("Reconectar teléfono vinculado").assertDoesNotExist()
        model.reconnect()
        assertTrue(model.state().connecting)
        compose.onNodeWithText("Cancelar conexión").performScrollTo().performClick()
        assertEquals(false, model.state().connecting)
        model.close()
    }

    @Test fun `the search for faces is not announced next to their count`() {
        show { it.copy(session = SessionState.TRANSMITTING, faces = FaceUiState(enabled = true, status = FaceWatch.ACTIVE, faces = 1)) }
        compose.onNodeWithText("1 rostro en la imagen.").assertExists()
        compose.onNodeWithText(FaceWatch.ACTIVE).assertDoesNotExist()
    }

    @Test fun `the faces are framed over the image with their names`() {
        val marks = listOf(FaceMark(.1f, .2f, .2f, .4f, "Ana"), FaceMark(.6f, .7f, .2f, .4f, ""))
        show { it.copy(session = SessionState.TRANSMITTING, rgba = testFrame(64, 36) { _, _ -> 0x808080 }, faces = FaceUiState(enabled = true, faces = 2, marks = marks)) }
        compose.onNodeWithText("Ana").assertIsDisplayed(); compose.onNodeWithText("Desconocido").assertIsDisplayed()
        val video = compose.onNodeWithTag("video").getUnclippedBoundsInRoot(); val face = compose.onAllNodesWithTag("face")[0].getUnclippedBoundsInRoot()
        assertEquals((video.right - video.left).value * .1f, (face.left - video.left).value, 1.5f)
        assertEquals((video.bottom - video.top).value * .4f, (face.bottom - face.top).value, 1.5f)
    }

    @Test fun `what is happening stays in sight while transmitting`() {
        show { it.copy(session = SessionState.TRANSMITTING, status = "No llega imagen del teléfono.") }
        compose.onNodeWithText("No llega imagen del teléfono.").assertIsDisplayed()
        compose.onNodeWithText("● Cámara activa").assertIsDisplayed()
    }

    @Test fun `nobody is registered without a name and consent`() {
        show { it.copy(session = SessionState.TRANSMITTING, faces = FaceUiState(enabled = true, faces = 1)) }
        compose.onNodeWithText("● Detección de rostros activa").assertExists()
        compose.onNodeWithText("Registrar persona").performScrollTo().performClick()
        compose.onNodeWithText("Registrar").assertIsNotEnabled()
        compose.onNodeWithText("Nombre").performTextInput("Ana")
        compose.onNodeWithText("Registrar").assertIsNotEnabled()
        compose.onNodeWithText("Esta persona está aquí", substring = true).performClick()
        compose.onNodeWithText("Registrar").assertIsEnabled()
    }

    @Test fun `the history and the deletion of a person are in the window`() {
        val visit = FaceVisitRow("Ana", 1_800_000_000_000, 1_800_000_060_000, false)
        show { it.copy(faces = FaceUiState(people = listOf(FacePersonRow("a", "Ana", 1_800_000_000_000)), visits = listOf(visit))) }
        compose.onNodeWithText("Ver historial").performScrollTo().performClick()
        compose.onNodeWithText("Ana · ${visitTime(visit)}").assertExists()
        compose.onNodeWithContentDescription("Borrar a Ana").performScrollTo().performClick()
        compose.onNodeWithText("¿Borrar a Ana?").assertIsDisplayed()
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
        compose.onNodeWithContentDescription("Usar Webcam integrada").assertIsEnabled()
        compose.onNodeWithText("Desenfocar fondo").assertExists()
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
