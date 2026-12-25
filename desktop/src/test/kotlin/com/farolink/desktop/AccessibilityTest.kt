package com.farolink.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.farolink.desktop.usb.*
import com.farolink.protocol.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AccessibilityTest {
    @get:Rule val compose = createComposeRule()
    private val store = object : DesktopSecureStore {
        private val identity = IdentityCertificates.create()
        override fun loadIdentity() = identity
        override fun loadPairedDevices() = listOf(PairedDevice("a", "Motorola", "x"), PairedDevice("b", "Otro teléfono", "y"))
        override fun savePairedDevices(devices: List<PairedDevice>) = Unit
    }
    private val host = object : UsbAccessoryHost {
        override fun connect(id: Long, identity: TlsIdentity, listener: UsbHostListener) = Unit
        override fun send(frame: ProtocolFrame) = Unit
        override fun authorizeVideo(allowed: Boolean) = Unit
        override fun close() = Unit
    }
    private fun show(scale: Float = 1f, change: (DesktopUiState) -> DesktopUiState = { it }) {
        val model = DesktopViewModel(host, store).also { it.start() }
        val assistant = ConnectionAssistant(UsbScanner { emptyList() }, object : AdbMonitor {
            override fun serverRunning() = false
            override fun closeServer() = true
        })
        compose.setContent {
            FaroDesktopTheme(scale) { Box(Modifier.requiredSize(480.dp, 700.dp)) { DesktopScreen(change(model.state()), model, assistant.state(), assistant) } }
        }
    }
    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
    private fun assertNoClippedText() {
        val nodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty())
        nodes.forEach { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.forEach { layout ->
                // hasVisualOverflow compares with the available width, so measure the lines that were really drawn.
                val lines = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
                val text = "Texto cortado: ${layout.layoutInput.text}"
                assertTrue(text, lines <= layout.size.width + 1 && !layout.didOverflowHeight)
                // Bounds are clipped by the window; only vertical scrolling may hide text.
                val visible = node.boundsInRoot
                if (visible.height > 0) assertTrue(text, visible.width >= layout.size.width - 1)
            }
        }
    }

    @Test fun `only text sizes that Windows offers are used`() {
        assertEquals(1.5f, textScale(150)); assertEquals(2.25f, textScale(225))
        listOf(null, 0, 99, 226, -1).forEach { assertEquals(1f, textScale(it)) }
    }
    @Test fun `largest text is not cut with faces registered`() {
        show(2.25f) { it.copy(session = SessionState.TRANSMITTING, faces = FaceUiState(enabled = true, status = FaceWatch.ACTIVE, notice = FaceWatch.UNREADABLE, faces = 3, present = listOf("Ana"),
            people = listOf(FacePersonRow("a", "Ana", 0)), visits = listOf(FaceVisitRow("Ana", 0, 1, true)))) }
        assertNoClippedText()
    }
    @Test fun `largest text is not cut on the start screen`() { show(2.25f); assertNoClippedText() }
    @Test fun `largest text is not cut while transmitting`() {
        show(2.25f) { it.copy(session = SessionState.TRANSMITTING, audioInUse = "Micrófono", status = "No llega imagen del teléfono, aunque la conexión sigue abierta. Si no vuelve, pulsa Desconectar y reconecta.") }
        assertNoClippedText()
    }
    @Test fun `largest text reaches the permission dialog and its option is one labelled checkbox`() {
        show(2.25f) { it.copy(authorization = AuthorizationRequest("a", "Motorola", "0123456789abcdef0123456789abcdef", 1)) }
        assertNoClippedText()
        compose.onNode(hasRole(Role.Checkbox) and hasText("Recordar este dispositivo")).assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("Permitir").assertIsDisplayed()
        compose.onNodeWithText("Rechazar").assertIsDisplayed()
    }
    @Test fun `each forget button names its phone and the camera state is not a button`() {
        show()
        compose.onNodeWithContentDescription("Olvidar Motorola").assertHasClickAction()
        compose.onNodeWithContentDescription("Olvidar Otro teléfono").assertHasClickAction()
        compose.onNodeWithText("○ Cámara apagada").assertHasNoClickAction()
    }
    @Test fun `each connection check says its result, not only its colour`() {
        val model = DesktopViewModel(host, store).also { it.start() }
        val assistant = ConnectionAssistant(UsbScanner { emptyList() }, object : AdbMonitor {
            override fun serverRunning() = false
            override fun closeServer() = true
        })
        val checks = listOf(ConnectionCheck("Uno", CheckStatus.OK, ""), ConnectionCheck("Dos", CheckStatus.INFO, ""), ConnectionCheck("Tres", CheckStatus.WARNING, ""), ConnectionCheck("Cuatro", CheckStatus.PROBLEM, ""))
        compose.setContent { FaroDesktopTheme { DesktopScreen(model.state(), model, AssistantState(checks = checks), assistant) } }
        listOf("Correcto", "Información", "Aviso", "Problema").forEach { compose.onNodeWithContentDescription(it).assertExists() }
    }
    @Test fun `the pairing code is described`() {
        show { it.copy(qrPayload = "test", qrFingerprint = "abcd") }
        compose.onNodeWithContentDescription("Código QR para vincular el teléfono").assertExists()
    }
}
