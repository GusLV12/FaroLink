package com.farolink.desktop

import com.farolink.protocol.*
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class ConnectionLogTest {
    private class Host : UsbAccessoryHost {
        var id = 0L
        override fun connect(id: Long, identity: TlsIdentity, listener: UsbHostListener) { this.id = id }
        override fun send(frame: ProtocolFrame) = Unit
        override fun authorizeVideo(allowed: Boolean) = Unit
        override fun close() = Unit
    }
    private class Store : DesktopSecureStore {
        private val identity = IdentityCertificates.create()
        override fun loadIdentity() = identity
        override fun loadPairedDevices() = emptyList<PairedDevice>()
        override fun savePairedDevices(devices: List<PairedDevice>) = Unit
    }
    private val phone = IdentityCertificates.create()
    private var now = 1_000_000_000L
    private fun transmitting(check: (DesktopViewModel, Host) -> Unit) {
        val host = Host()
        DesktopViewModel(host, Store(), clock = { now }).use { model ->
            model.generateQr()
            val ticket = (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket
            model.onAuthenticated(host.id, VerifiedUsbPeer.afterTls(phone.tls.certificate))
            model.onFrame(host.id, ProtocolFrame(FrameType.HELLO, SessionMessages.hello("Telefono de prueba", ticket)))
            model.decideAuthorization(true, false)
            model.onVideo(host.id, byteArrayOf(1))
            check(model, host)
        }
    }

    @Test fun `keeps only the latest events and hides the user folder`() {
        val log = ConnectionLog(capacity = 2, home = "C:\\Users\\someone") { LocalTime.of(9, 5, 1) }
        assertEquals("Sin eventos.", log.text())
        log.add("uno"); log.add("dos"); log.add("No se pudo abrir c:\\users\\someone\\x\nfin")
        assertEquals("09:05:01.000 dos\n09:05:01.000 No se pudo abrir ~\\x fin", log.text())
    }

    @Test fun `a frozen image is reported once and its recovery is logged`() = transmitting { model, host ->
        now += 2_900_000_000L; model.checkStall()
        assertEquals("Recibiendo vídeo local cifrado.", model.state().status)
        now += 200_000_000L; model.checkStall(); model.checkStall()
        assertTrue(model.state().status.startsWith("No llega imagen"))
        assertEquals(SessionState.TRANSMITTING, model.state().session)
        assertEquals(1, Regex("Sin imagen desde").findAll(model.connectionLog()).count())
        now += 900_000_000L; model.onVideo(host.id, byteArrayOf(2))
        assertEquals("Recibiendo vídeo local cifrado.", model.state().status)
        assertTrue(model.connectionLog().contains("La imagen volvió tras 4000 ms."))
    }

    @Test fun `a lost cable keeps its cause and the video summary without personal data`() = transmitting { model, host ->
        model.onClosed(host.id, "Lectura USB falló: error 433")
        val log = model.connectionLog()
        assertTrue(log.contains("Conexión USB cerrada: Lectura USB falló: error 433"))
        assertTrue(log.contains("Sesión: TRANSMITTING -> DISCONNECTED"))
        assertTrue(log.contains("Vídeo terminado: 1 fotogramas"))
        assertFalse(log.contains("Telefono de prueba"))
        assertFalse(log.contains(KeyFingerprints.sha256(phone.publicKey)))
    }

    @Test fun `resetting during video logs the action and the summary once`() = transmitting { model, _ ->
        model.resetConnection(); model.reconnect()
        val log = model.connectionLog()
        assertTrue(log.contains("Acción: restablecer conexión"))
        assertTrue(log.contains("Acción: reconectar teléfono vinculado"))
        assertEquals(1, Regex("Vídeo terminado: 1 fotogramas").findAll(log).count())
    }
}
