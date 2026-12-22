package com.farolink.desktop

import com.farolink.protocol.*
import org.junit.Assert.*
import org.junit.Test

class DesktopViewModelTest {
    private class Host : UsbAccessoryHost {
        var id = 0L
        var listener: UsbHostListener? = null
        val sent = mutableListOf<ProtocolFrame>()
        var permitted = false
        var closes = 0
        var failClose = false
        override fun connect(id: Long, identity: TlsIdentity, listener: UsbHostListener) { this.id = id; this.listener = listener }
        override fun send(frame: ProtocolFrame) { sent += frame }
        override fun authorizeVideo(allowed: Boolean) { permitted = allowed }
        override fun close() { permitted = false; closes++; if (failClose) throw IllegalStateException("close failed") }
    }
    private class Store : DesktopSecureStore {
        val identity = IdentityCertificates.create()
        var devices = emptyList<PairedDevice>()
        override fun loadIdentity() = identity
        override fun loadPairedDevices() = devices
        override fun savePairedDevices(devices: List<PairedDevice>) { this.devices = devices }
    }
    private val phone = IdentityCertificates.create()
    private class Camera : VirtualCameraOutput {
        var frames = 0
        var clears = 0
        override fun start() = Unit
        override fun publish(rgba: ByteArray, rotation: Int) { frames++ }
        override fun clear() { clears++ }
        override fun close() = Unit
    }
    private fun request(model: DesktopViewModel, host: Host, ticket: PairingTicket?) {
        host.listener!!.onAuthenticated(host.id, VerifiedUsbPeer.afterTls(phone.tls.certificate))
        host.listener!!.onFrame(host.id, ProtocolFrame(FrameType.HELLO, SessionMessages.hello("Motorola", ticket)))
    }
    @Test fun `rejection never permits media and stale frames are ignored`() {
        val host = Host(); val model = DesktopViewModel(host, Store())
        model.use {
            model.generateQr()
            val ticket = (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket
            request(model, host, ticket)
            assertEquals(SessionState.AWAITING_APPROVAL, model.state().session)
            assertFalse(host.permitted)
            model.decideAuthorization(false, false)
            assertEquals(SessionState.REJECTED, model.state().session)
            assertArrayEquals(byteArrayOf(0), host.sent.single().payload)
            model.onVideo(host.id, byteArrayOf(1))
            assertEquals(0, model.state().framesReceived)
            val stale = host.id
            model.generateQr()
            model.onFrame(stale, ProtocolFrame(FrameType.STREAM_STARTED))
            assertEquals(SessionState.UNPAIRED, model.state().session)
        }
    }
    @Test fun `virtual camera receives frames only after consent and clears on stop`() {
        val host = Host(); val camera = Camera()
        DesktopViewModel(host, Store(), virtualCamera = camera).use { model ->
            val active = java.util.concurrent.CountDownLatch(1)
            model.observe { if (it.virtualCameraEnabled) active.countDown() }.use {
                model.enableVirtualCamera()
                assertTrue(active.await(3, java.util.concurrent.TimeUnit.SECONDS))
                model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
                model.onVideo(host.id, byteArrayOf(1)); assertEquals(0, camera.frames)
                model.decideAuthorization(true, false)
                model.onVideo(host.id, byteArrayOf(1)); assertEquals(1, camera.frames)
                val clears = camera.clears
                model.disconnect(); assertTrue(camera.clears > clears)
                model.onVideo(host.id, byteArrayOf(1)); assertEquals(1, camera.frames)
            }
        }
    }
    @Test fun `permit is not reported as video until a decoded frame arrives`() {
        val host = Host(); val model = DesktopViewModel(host, Store())
        model.use {
            model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
            model.decideAuthorization(true, false)
            assertEquals(SessionState.APPROVED, model.state().session)
            assertTrue(host.permitted)
            model.onVideo(host.id, byteArrayOf(1))
            assertEquals(SessionState.TRANSMITTING, model.state().session)
            model.reconnect(); request(model, host, null)
            assertEquals(SessionState.AWAITING_APPROVAL, model.state().session)
        }
    }
    @Test fun `remembered authorization requires verified identity and revocation persists`() {
        val host = Host(); val model = DesktopViewModel(host, Store())
        model.use {
            model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
            model.decideAuthorization(true, true)
            model.reconnect(); request(model, host, null)
            assertEquals(SessionState.APPROVED, model.state().session)
            model.forget(KeyFingerprints.sha256(phone.publicKey))
            assertTrue(model.state().devices.isEmpty())
            model.reconnect(); request(model, host, null)
            assertEquals(SessionState.FAILED, model.state().session)
            assertFalse(host.permitted)
        }
    }
    @Test fun `replaced qr cannot enroll and storage failure stays closed`() {
        val host = Host(); val model = DesktopViewModel(host, Store())
        model.use {
            model.generateQr(); val old = (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket
            model.generateQr(); request(model, host, old)
            assertEquals(SessionState.FAILED, model.state().session)
        }
        DesktopViewModel(Host(), UnavailableSecureStore).use {
            it.generateQr(); assertTrue(it.state().qrPayload.isEmpty()); assertEquals(SessionState.FAILED, it.state().session)
        }
    }

    @Test fun `late dialog response cannot authorize a replacement session`() {
        val host = Host()
        DesktopViewModel(host, Store()).use { model ->
            model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
            val stale = model.state().authorization!!.sessionId
            model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
            model.decideAuthorization(true, true, stale)
            assertEquals(SessionState.AWAITING_APPROVAL, model.state().session)
            assertFalse(host.permitted)
            assertTrue(model.state().devices.isEmpty())
        }
    }

    @Test fun `usb failure clears qr and displays the error`() {
        val host = Host()
        DesktopViewModel(host, Store()).use { model ->
            model.generateQr()
            assertTrue(model.state().qrPayload.isNotEmpty())
            host.listener!!.onClosed(host.id, "Windows no permite abrir el accesorio AOA")
            assertTrue(model.state().qrPayload.isEmpty())
            assertEquals(SessionState.DISCONNECTED, model.state().session)
            assertEquals("Windows no permite abrir el accesorio AOA", model.state().status)
        }
    }

    @Test fun `usb read error 31 explains interruption without asserting cause`() {
        val host = Host()
        DesktopViewModel(host, Store()).use { model ->
            model.generateQr()
            host.listener!!.onClosed(host.id, "Lectura USB falló: error 31")
            assertEquals(SessionState.DISCONNECTED, model.state().session)
            assertTrue(model.state().status.contains("comunicación USB"))
            assertTrue(model.state().status.contains("error 31"))
            assertTrue(model.state().status.contains("Restablecer conexión"))
        }
        assertTrue(usbErrorMessage("Escritura USB falló: error 1167").contains("ya no está conectado"))
        assertTrue(usbErrorMessage("Lectura USB falló: error 433").contains("ya no está conectado (error 433)"))
        assertTrue(usbErrorMessage("Lectura USB falló: error 121").contains("tiempo de espera"))
        for (code in listOf(31, 121, 433, 1167)) {
            val message = usbErrorMessage("Escritura USB falló: error $code")
            for (button in listOf("Restablecer conexión", "Reconectar teléfono vinculado", "Reconectar con PC vinculada")) assertTrue(message.contains(button))
        }
        assertEquals("Lectura USB falló: error 310", usbErrorMessage("Lectura USB falló: error 310"))
        assertEquals("Otro fallo", usbErrorMessage("Otro fallo"))
    }

    @Test fun `reset closes session clears video and keeps paired devices`() {
        val host = Host(); val store = Store(); val camera = Camera()
        DesktopViewModel(host, store, virtualCamera = camera).use { model ->
            val active = java.util.concurrent.CountDownLatch(1)
            model.observe { if (it.virtualCameraEnabled) active.countDown() }.use {
                model.enableVirtualCamera()
                assertTrue(active.await(3, java.util.concurrent.TimeUnit.SECONDS))
                model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
                model.decideAuthorization(true, false)
                model.onVideo(host.id, byteArrayOf(1))
                val stale = host.id
                val closes = host.closes
                val clears = camera.clears
                model.resetConnection()
                assertTrue(host.closes > closes)
                assertFalse(host.permitted)
                assertNull(model.state().rgba)
                assertEquals(0, model.state().framesReceived)
                assertTrue(camera.clears > clears)
                assertEquals(1, model.state().devices.size)
                assertEquals(1, store.devices.size)
                model.onVideo(stale, byteArrayOf(2))
                assertEquals(0, model.state().framesReceived)
            }
        }
    }

    @Test fun `reset invalidates a pending qr`() {
        val host = Host()
        DesktopViewModel(host, Store()).use { model ->
            model.generateQr()
            val old = (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket
            model.resetConnection()
            assertTrue(model.state().qrPayload.isEmpty())
            model.reconnect(); request(model, host, old)
            assertEquals(SessionState.FAILED, model.state().session)
        }
    }

    @Test fun `reset still clears video if host close fails`() {
        val host = Host(); val camera = Camera()
        DesktopViewModel(host, Store(), virtualCamera = camera).use { model ->
            val active = java.util.concurrent.CountDownLatch(1)
            model.observe { if (it.virtualCameraEnabled) active.countDown() }.use {
                model.enableVirtualCamera()
                assertTrue(active.await(3, java.util.concurrent.TimeUnit.SECONDS))
                model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
                model.decideAuthorization(true, false); model.onVideo(host.id, byteArrayOf(1))
                val clears = camera.clears
                host.failClose = true
                model.resetConnection()
                host.failClose = false
                assertTrue(camera.clears > clears)
                assertNull(model.state().rgba)
                assertEquals(SessionState.FAILED, model.state().session)
                assertTrue(model.state().status.contains("No se pudo cerrar"))
            }
        }
    }

    @Test fun `unanswered authorization expires as rejection`() {
        val host = Host()
        DesktopViewModel(host, Store(), authorizationTimeoutMillis = 50).use { model ->
            val rejected = java.util.concurrent.CountDownLatch(1)
            model.observe { if (it.session == SessionState.REJECTED) rejected.countDown() }.use {
                model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
                assertTrue(rejected.await(2, java.util.concurrent.TimeUnit.SECONDS))
                assertFalse(host.permitted)
                assertArrayEquals(byteArrayOf(0), host.sent.single().payload)
                model.decideAuthorization(true, true)
                assertEquals(SessionState.REJECTED, model.state().session)
            }
        }
    }
}
