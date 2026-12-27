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
        var failSave = false
        override fun savePairedDevices(devices: List<PairedDevice>) { if (failSave) throw java.io.IOException("disk full"); this.devices = devices }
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
                assertTrue(model.state().virtualCameraStatus.contains("cierra antes la que ya la esté usando"))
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
    private fun approve(model: DesktopViewModel, host: Host, remember: Boolean) {
        model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
        model.decideAuthorization(true, remember)
    }
    @Test fun `revoking during video stops the camera at once`() {
        val host = Host(); val store = Store()
        DesktopViewModel(host, store).use { model ->
            approve(model, host, true); model.onVideo(host.id, byteArrayOf(1))
            model.forget(KeyFingerprints.sha256(phone.publicKey))
            assertFalse(host.permitted)
            assertEquals(FrameType.STOP, host.sent.last().type)
            assertNull(model.state().rgba)
            assertTrue(store.devices.isEmpty())
            model.onVideo(host.id, byteArrayOf(2))
            assertNull(model.state().rgba)
        }
    }
    @Test fun `revoking stops the camera even if it cannot be saved`() {
        val host = Host(); val store = Store()
        DesktopViewModel(host, store).use { model ->
            approve(model, host, true); model.onVideo(host.id, byteArrayOf(1))
            store.failSave = true
            model.forget(KeyFingerprints.sha256(phone.publicKey))
            assertFalse(host.permitted)
            assertNull(model.state().rgba)
            assertEquals(SessionState.DISCONNECTED, model.state().session)
            assertEquals("The phone is still linked, so it stays listed", 1, model.state().devices.size)
            assertTrue(model.state().status.contains("No se pudo guardar la revocación"))
        }
    }
    @Test fun `messages that arrive while stopping cannot authorize or replace the stop`() {
        val host = Host()
        DesktopViewModel(host, Store()).use { model ->
            approve(model, host, true)
            model.reconnect()
            host.listener!!.onAuthenticated(host.id, VerifiedUsbPeer.afterTls(phone.tls.certificate))
            model.disconnect()
            host.listener!!.onFrame(host.id, ProtocolFrame(FrameType.HELLO, SessionMessages.hello("Motorola", null)))
            assertFalse(host.permitted)
            assertEquals(SessionState.DISCONNECTED, model.state().session)
        }
        val other = Host()
        DesktopViewModel(other, Store()).use { model ->
            approve(model, other, false); model.disconnect()
            other.listener!!.onFrame(other.id, ProtocolFrame(FrameType.STREAM_STARTED))
            assertEquals(SessionState.DISCONNECTED, model.state().session)
            assertEquals("Desconectado.", model.state().status)
            other.listener!!.onAuthenticated(other.id, VerifiedUsbPeer.afterTls(phone.tls.certificate))
            assertEquals(SessionState.DISCONNECTED, model.state().session)
        }
    }
    @Test fun `pc audio needs authorization and ends with the revocation`() {
        class Audio : AudioCaptureProvider {
            val opened = java.util.concurrent.CountDownLatch(1); var closed = false
            override fun devices() = listOf(AudioDevice("mic", "Micrófono"))
            override fun open(id: String, sink: (Long, ByteArray) -> Unit, onLost: () -> Unit): AutoCloseable { opened.countDown(); return AutoCloseable { closed = true } }
        }
        val select = ProtocolFrame(FrameType.AUDIO_SELECT, AudioMessages.encodeSelect("mic", 1))
        val denied = Audio(); val host = Host()
        DesktopViewModel(host, Store(), audio = denied).use { model ->
            model.generateQr(); request(model, host, (PairingQr.decode(model.state().qrPayload) as QrValidation.Valid).ticket)
            host.listener!!.onFrame(host.id, select)
            assertFalse(denied.opened.await(200, java.util.concurrent.TimeUnit.MILLISECONDS))
        }
        val allowed = Audio(); val other = Host()
        DesktopViewModel(other, Store(), audio = allowed).use { model ->
            val active = java.util.concurrent.CountDownLatch(1)
            model.observe { if (it.audioInUse.isNotEmpty()) active.countDown() }.use {
                approve(model, other, true)
                other.listener!!.onFrame(other.id, select)
                assertTrue(active.await(3, java.util.concurrent.TimeUnit.SECONDS))
                model.forget(KeyFingerprints.sha256(phone.publicKey))
                assertTrue(allowed.closed)
                assertEquals("", model.state().audioInUse)
            }
        }
    }
    @Test fun `another phone cannot use an existing link`() {
        val host = Host(); val stranger = IdentityCertificates.create()
        DesktopViewModel(host, Store()).use { model ->
            approve(model, host, true)
            model.reconnect()
            host.listener!!.onAuthenticated(host.id, VerifiedUsbPeer.afterTls(stranger.tls.certificate))
            host.listener!!.onFrame(host.id, ProtocolFrame(FrameType.HELLO, SessionMessages.hello("Motorola", null)))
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

    @Test fun `an attempt is over with the first image or an error`() {
        val host = Host(); val model = DesktopViewModel(host, Store())
        assertFalse(model.state().connecting)
        model.generateQr()
        assertTrue(model.state().connecting)
        approve(model, host, true)
        assertTrue("until the image arrives", model.state().connecting)
        model.onVideo(host.id, testFrame { _, _ -> 0 }, 0)
        assertFalse(model.state().connecting)
        model.reconnect()
        assertTrue(model.state().connecting)
        model.onClosed(host.id, "USB")
        assertFalse(model.state().connecting)
        model.close()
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

    @Test fun `with the background blurred the original image never leaves`() {
        val host = Host(); val published = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        val started = java.util.concurrent.Semaphore(0); val release = java.util.concurrent.Semaphore(0)
        val camera = object : VirtualCameraOutput {
            @Volatile var clears = 0
            override fun start() = Unit
            override fun publish(rgba: ByteArray, rotation: Int) { published += rgba }
            override fun clear() { clears++ }
            override fun close() = Unit
        }
        // The first wide image asks the model three times, and the next one twice.
        val segmenter = FakeSegmenter { _, mask -> started.release(); release.acquire(); mask.fill(0) }
        DesktopViewModel(host, Store(), virtualCamera = camera, segmenter = { segmenter }).use { model ->
            val active = java.util.concurrent.CountDownLatch(1)
            model.observe { if (it.virtualCameraEnabled) active.countDown() }.use {
                model.enableVirtualCamera()
                assertTrue(active.await(3, java.util.concurrent.TimeUnit.SECONDS))
                approve(model, host, false)
                val frame = detailedFrame()
                model.onVideo(host.id, frame)
                assertSame(frame, published.poll()); assertSame(frame, model.state().rgba)

                val clears = camera.clears
                model.setBackgroundBlur(true)
                assertTrue(camera.clears > clears); assertNull(model.state().rgba)
                assertTrue(model.state().backgroundStatus.contains("en cuanto llegue"))
                model.onVideo(host.id, frame)
                assertEquals(2, model.state().framesReceived)
                assertTrue(started.tryAcquire(3, 5, java.util.concurrent.TimeUnit.SECONDS))
                assertTrue(published.isEmpty()); assertNull(model.state().rgba)
                release.release(3)
                val blurred = published.poll(5, java.util.concurrent.TimeUnit.SECONDS)!!
                BackgroundBlur().use { assertArrayEquals(it.hide(frame), blurred) }

                // An image still being processed when the session ends must not appear afterwards.
                model.onVideo(host.id, frame)
                assertTrue(started.tryAcquire(2, 5, java.util.concurrent.TimeUnit.SECONDS))
                model.disconnect(); release.release(3)
                assertNull(published.poll(300, java.util.concurrent.TimeUnit.MILLISECONDS))
                assertNull(model.state().rgba)
            }
        }
    }

    @Test fun `the blur chosen last time is on before the first image`() {
        val choice = object : BackgroundChoice {
            var mode = BackgroundMode.BLUR; var fail = false
            override fun read() = mode
            override fun write(mode: BackgroundMode) { if (fail) throw java.io.IOException("disk full"); this.mode = mode }
        }
        val host = Host(); val frame = detailedFrame()
        DesktopViewModel(host, Store(), segmenter = { FakeSegmenter { _, mask -> mask.fill(0) } }, backgroundChoice = choice).use { model ->
            model.start(); assertTrue(model.state().backgroundBlur)
            approve(model, host, false); model.onVideo(host.id, frame); assertNotSame(frame, model.state().rgba)
            model.setBackgroundBlur(false); assertEquals(BackgroundMode.REAL, choice.mode)
            choice.fail = true; model.setBackgroundBlur(true)
            assertTrue(model.state().backgroundBlur); assertTrue(model.state().status.contains("No se pudo recordar"))
        }
        assertEquals(BackgroundMode.REAL, choice.mode)
        DesktopViewModel(Host(), Store(), backgroundChoice = choice).use { it.start(); assertFalse(it.state().backgroundBlur) }
    }

    @Test fun `the strength of the blur is remembered and changes the next image`() {
        val choice = object : BackgroundChoice {
            var strength = BlurStrength.STRONG
            override fun read() = BackgroundMode.BLUR
            override fun write(mode: BackgroundMode) = Unit
            override fun readStrength() = strength
            override fun writeStrength(strength: BlurStrength) { this.strength = strength }
        }
        val host = Host(); val frame = testFrame(640, 480) { x, _ -> if (x / 64 % 2 == 0) 0xFFFFFF else 0 }
        fun hidden(strength: BlurStrength) = BackgroundBlur().use { it.strength = strength; it.hide(frame) }
        DesktopViewModel(host, Store(), segmenter = { FakeSegmenter { _, mask -> mask.fill(0) } }, backgroundChoice = choice).use { model ->
            fun shown(expected: ByteArray): Boolean {
                val limit = System.nanoTime() + 5_000_000_000
                while (System.nanoTime() < limit && model.state().rgba?.contentEquals(expected) != true) Thread.sleep(5)
                return model.state().rgba.contentEquals(expected)
            }
            model.start(); assertEquals(BlurStrength.STRONG, model.state().blurStrength)
            approve(model, host, false); model.onVideo(host.id, frame); assertTrue(shown(hidden(BlurStrength.STRONG)))
            model.setBlurStrength(BlurStrength.MAXIMUM); assertEquals(BlurStrength.MAXIMUM, choice.strength)
            model.onVideo(host.id, frame); assertTrue(shown(hidden(BlurStrength.MAXIMUM)))
        }
    }

    private class Pictures(private var saved: BackgroundPicture? = null) : BackgroundPictures {
        override fun load() = saved
        override fun choose(source: java.nio.file.Path): BackgroundPicture {
            if (source.toString() == "bad") throw java.io.IOException("No es una imagen")
            return BackgroundPicture(java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB)).also { saved = it }
        }
    }
    private fun await(model: DesktopViewModel, check: (DesktopUiState) -> Boolean) {
        val done = java.util.concurrent.CountDownLatch(1)
        model.observe { if (check(it)) done.countDown() }.use { assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS)) }
    }

    @Test fun `a chosen picture takes the place of the room and is remembered`() {
        val choice = object : BackgroundChoice {
            var mode = BackgroundMode.REAL
            override fun read() = mode
            override fun write(mode: BackgroundMode) { this.mode = mode }
        }
        val host = Host(); val pictures = Pictures(); val segmenter = { FakeSegmenter { _, mask -> mask.fill(0) } }
        DesktopViewModel(host, Store(), segmenter = segmenter, backgroundChoice = choice, pictures = pictures).use { model ->
            model.start(); model.setBackgroundImage(true)
            assertFalse("nothing to show yet", model.state().backgroundImage)
            model.setBackgroundBlur(true)
            model.chooseBackgroundPicture { null }; await(model) { !it.pictureBusy }
            assertTrue("nothing was chosen", model.state().backgroundBlur); assertEquals("", model.state().pictureProblem)
            model.chooseBackgroundPicture { java.nio.file.Path.of("bad") }; await(model) { it.pictureProblem.isNotEmpty() }
            assertTrue("a failure keeps the room hidden", model.state().backgroundBlur); assertFalse(model.state().pictureBusy)
            model.chooseBackgroundPicture { java.nio.file.Path.of("good") }; await(model) { it.backgroundImage }
            assertFalse(model.state().backgroundBlur); assertEquals("", model.state().pictureProblem); assertEquals(BackgroundMode.IMAGE, choice.mode)
            approve(model, host, false); model.onVideo(host.id, detailedFrame()); await(model) { it.rgba != null }
            assertEquals(java.nio.ByteBuffer.wrap(testFrame { _, _ -> 0 }), java.nio.ByteBuffer.wrap(model.state().rgba!!))
            assertEquals(DesktopViewModel.IMAGE_ACTIVE, model.state().backgroundStatus)
        }
        DesktopViewModel(Host(), Store(), segmenter = segmenter, backgroundChoice = choice, pictures = pictures).use { it.start(); assertTrue(it.state().backgroundImage) }
        DesktopViewModel(Host(), Store(), segmenter = segmenter, backgroundChoice = choice, pictures = Pictures()).use {
            it.start(); assertTrue("without the picture the room is blurred", it.state().backgroundBlur); assertEquals(DesktopViewModel.PICTURE_LOST, it.state().pictureProblem)
        }
    }

    @Test fun `without a model the session goes on with the whole image blurred`() {
        val host = Host()
        DesktopViewModel(host, Store(), segmenter = { throw IllegalStateException("missing") }).use { model ->
            approve(model, host, false)
            model.setBackgroundBlur(true)
            val warned = java.util.concurrent.CountDownLatch(1)
            model.observe { if (it.backgroundStatus.contains("toda la imagen")) warned.countDown() }.use {
                val frame = detailedFrame(); model.onVideo(host.id, frame)
                assertTrue(warned.await(5, java.util.concurrent.TimeUnit.SECONDS))
                assertTrue(model.connectionLog().contains("IllegalStateException: missing"))
                BackgroundBlur().use { assertArrayEquals(it.hide(frame), model.state().rgba) }
                assertEquals(SessionState.TRANSMITTING, model.state().session)
                model.setBackgroundBlur(false); model.onVideo(host.id, frame)
                assertSame(frame, model.state().rgba)
            }
        }
    }

    @Test fun `faces are read only from an authorized phone and only while asked`() {
        val host = Host(); val reader = FakeFaceReader().also { it.people = listOf(1) }
        DesktopViewModel(host, Store(), faceReader = { reader }, faceVault = MemoryVault()).use { model ->
            fun await(check: (FaceUiState) -> Boolean) {
                val done = java.util.concurrent.CountDownLatch(1)
                model.observe { if (check(it.faces)) done.countDown() }.use { assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS)) }
            }
            assertFalse(model.state().faces.enabled)
            val frame = detailedFrame()
            model.setFaceDetection(true); model.onVideo(host.id, frame)
            assertNull(model.state().faces.faces)
            approve(model, host, false); model.onVideo(host.id, frame); await { it.faces == 1 }
            assertSame("the image itself is not touched", frame, model.state().rgba)
            model.disconnect(); assertNull(model.state().faces.faces); assertTrue(model.state().faces.enabled)
            model.setFaceDetection(false); await { !it.enabled }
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

    private fun waitForWebcams(model: DesktopViewModel) {
        val end = System.nanoTime() + 3_000_000_000L
        while (model.state().uvcBusy && System.nanoTime() < end) Thread.sleep(10)
        assertFalse(model.state().uvcBusy)
    }
    @Test fun `webcams are listed and a failed read clears them with an explanation`() {
        var fail = false
        val webcam = UvcCamera("id", "Webcam")
        DesktopViewModel(Host(), Store(), uvcProvider = { if (fail) throw java.io.IOException("denied") else listOf(webcam) }).use { model ->
            model.selectMode(ConnectionMode.UVC_WEBCAM); waitForWebcams(model)
            assertEquals(listOf(webcam), model.state().uvcCameras)
            fail = true
            model.refreshUvc(); waitForWebcams(model)
            assertTrue(model.state().uvcCameras.isEmpty())
            assertTrue(model.state().uvcStatus.contains("No se pudieron leer"))
        }
    }
    @Test fun `a slow webcam read does not replace a newer one`() {
        val release = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val started = java.util.concurrent.CountDownLatch(1)
        DesktopViewModel(Host(), Store(), uvcProvider = {
            if (calls.getAndIncrement() == 0) { started.countDown(); release.await(); done.countDown(); listOf(UvcCamera("old", "Old")) } else listOf(UvcCamera("new", "New"))
        }).use { model ->
            model.refreshUvc(); assertTrue(started.await(3, java.util.concurrent.TimeUnit.SECONDS))
            model.refreshUvc(); waitForWebcams(model)
            release.countDown(); assertTrue(done.await(3, java.util.concurrent.TimeUnit.SECONDS)); Thread.sleep(50)
            assertEquals("New", model.state().uvcCameras.single().displayName)
        }
    }
    private class Webcams : WebcamSource {
        var id = 0L
        var opened: UvcCamera? = null
        var closes = 0
        override fun open(id: Long, camera: UvcCamera, listener: CameraListener) { this.id = id; opened = camera }
        override fun close() { closes++; opened = null }
    }
    private fun withWebcam(host: Host, webcams: Webcams, camera: Camera = Camera(), action: (DesktopViewModel) -> Unit) =
        DesktopViewModel(host, Store(), uvcProvider = { listOf(UvcCamera("id", "Webcam HD")) }, virtualCamera = camera, webcams = webcams).use { model ->
            model.selectMode(ConnectionMode.UVC_WEBCAM); waitForWebcams(model)
            assertNull(webcams.opened)
            model.useWebcam("id")
            action(model)
        }
    @Test fun `a chosen webcam reaches the virtual camera and stops at once`() {
        val host = Host(); val webcams = Webcams(); val camera = Camera()
        withWebcam(host, webcams, camera) { model ->
            assertEquals("Webcam HD", webcams.opened!!.displayName)
            assertTrue(model.state().connecting)
            model.enableVirtualCamera()
            val end = System.nanoTime() + 3_000_000_000L; while (!model.state().virtualCameraEnabled && System.nanoTime() < end) Thread.sleep(5)
            host.sent.clear()
            model.onVideo(webcams.id, byteArrayOf(1))
            assertEquals(SessionState.TRANSMITTING, model.state().session); assertFalse(model.state().connecting)
            assertEquals("Usando Webcam HD.", model.state().status); assertEquals(1, camera.frames)
            model.disconnect()
            assertNull(webcams.opened)
            model.onVideo(webcams.id, byteArrayOf(1)); assertEquals(1, camera.frames)
            assertTrue("nothing is sent to a phone", host.sent.isEmpty())
            assertEquals(SessionState.DISCONNECTED, model.state().session)
        }
    }
    @Test fun `a lost webcam says why and can be chosen again`() {
        val webcams = Webcams()
        withWebcam(Host(), webcams) { model ->
            model.onVideo(webcams.id, byteArrayOf(1))
            model.onClosed(webcams.id, "La webcam se desconectó.")
            assertEquals("La webcam se desconectó.", model.state().status); assertNull(model.state().rgba)
            val old = webcams.id
            model.useWebcam("id"); assertNotEquals(old, webcams.id); assertTrue(model.state().connecting)
        }
    }
    @Test fun `connecting a phone turns the webcam off and an unknown webcam is ignored`() {
        val host = Host(); val webcams = Webcams()
        withWebcam(host, webcams) { model ->
            model.useWebcam("other"); assertEquals("id", webcams.opened!!.id)
            model.onVideo(webcams.id, byteArrayOf(1))
            model.generateQr()
            assertNull(webcams.opened); assertNull(model.state().webcam)
            model.onVideo(host.id, byteArrayOf(1))
            assertEquals("the phone still needs permission", 0, model.state().framesReceived)
        }
    }
}
