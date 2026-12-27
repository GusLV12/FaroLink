package com.farolink.desktop

import com.farolink.protocol.*
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class AuthorizationRequest(val deviceId: String, val deviceName: String, val fingerprint: String, val sessionId: Long)
data class DesktopUiState(
    val pcName: String = "FaroLink PC", val qrPayload: String = "", val qrFingerprint: String = "",
    val session: SessionState = SessionState.UNPAIRED,
    /** An attempt is open, from the button until the first image, the end or a failure. */
    val connecting: Boolean = false, val devices: List<PairedDevice> = emptyList(),
    val authorization: AuthorizationRequest? = null, val status: String = "Genera un QR o reconecta un teléfono vinculado.",
    val settingsVisible: Boolean = false, val selectedMode: ConnectionMode = ConnectionMode.SECURE_FAROLINK,
    /** The webcam that was chosen, until another camera is; null means the phone. */
    val webcam: UvcCamera? = null,
    val uvcCameras: List<UvcCamera> = emptyList(), val uvcStatus: String = "", val uvcBusy: Boolean = false, val rgba: ByteArray? = null,
    val framesReceived: Long = 0, val receivedFps: Double = 0.0, val averageReceivedFps: Double = 0.0,
    val freezes: Long = 0, val longestGapMillis: Long = 0, val videoRotation: Int = 0,
    val virtualCameraEnabled: Boolean = false, val virtualCameraBusy: Boolean = false,
    val virtualCameraStatus: String = "Cámara virtual desactivada.",
    val audioInUse: String = "",
    /** At most one of the two is on. */
    val blurStrength: BlurStrength = BlurStrength.NORMAL,
    val backgroundBlur: Boolean = false, val backgroundImage: Boolean = false,
    val backgroundPicture: BackgroundPicture? = null, val pictureBusy: Boolean = false, val pictureProblem: String = "",
    /** Whether the background waits for a face to show someone. */
    val backgroundNobody: Boolean = false,
    val backgroundStatus: String = "", val backgroundFps: Double = 0.0,
    val faces: FaceUiState = FaceUiState(),
)
class DesktopViewModel(
    private val usbHost: UsbAccessoryHost,
    private val secureStore: DesktopSecureStore = UnavailableSecureStore,
    private val uvcProvider: UvcCameraProvider = UvcCameraProvider { throw UnsupportedOperationException("Detección de webcams no disponible") },
    private val authorizationTimeoutMillis: Long = 60_000,
    private val virtualCamera: VirtualCameraOutput = UnavailableVirtualCameraOutput,
    private val audio: AudioCaptureProvider = UnavailableAudioCapture,
    private val segmenter: () -> PersonSegmenter = { throw UnsupportedOperationException("Fondo no disponible") },
    faceReader: () -> FaceReader = { throw UnsupportedOperationException("Rostros no disponibles") },
    faceVault: FaceVault = UnavailableFaceVault,
    faceAlbum: FaceAlbum = UnavailableFaceAlbum,
    private val faceFinder: () -> FaceFinder = { throw UnsupportedOperationException("Rostros no disponibles") },
    private val backgroundChoice: BackgroundChoice = ForgottenBackgroundChoice,
    private val pictures: BackgroundPictures = NoBackgroundPictures,
    private val clock: () -> Long = System::nanoTime,
    private val webcams: WebcamSource = UnavailableWebcamSource,
) : UsbHostListener, AutoCloseable {
    private val tickets = PairingTicketRegistry()
    private val receivedRate = FrameRateMeter()
    private val receivedStatistics = VideoStatisticsMeter()
    private val backgroundRate = FrameRateMeter()
    private var background: BackgroundStage? = null
    private var backgroundFaces: BackgroundFaces? = null
    private var backgroundMode = BackgroundMode.REAL
    private var backgroundRestored = false
    private var pictureGeneration = 0L
    @Volatile private var state = DesktopUiState()
    private var identity: DesktopIdentity? = null
    private var generation = 0L
    /** The camera of this session: the phone or a webcam. */
    private var source: CameraSource = usbHost
    private var peer: VerifiedUsbPeer? = null
    private var enrolled = false
    private var permitted = false
    private var virtualGeneration = 0L
    private var disposed = false
    private var audioCapture: AutoCloseable? = null
    private var audioGeneration = 0L
    private var uvcGeneration = 0L
    private val observers = mutableSetOf<(DesktopUiState) -> Unit>()
    private val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "farolink-deadlines").apply { isDaemon = true } }
    private val log = ConnectionLog()
    private val faceWatch = FaceWatch(faceReader, faceVault, log = log::add, album = faceAlbum, changed = ::onFaces)
    private var loggedSession = SessionState.UNPAIRED
    private var lastFrameNanos = 0L
    private var stalled = false
    init { timer.scheduleWithFixedDelay({ runCatching { checkStall() }; runCatching { faceWatch.checkStale() } }, 1, 1, TimeUnit.SECONDS); timer.scheduleWithFixedDelay({ runCatching { faceWatch.purge() } }, 1, 1, TimeUnit.HOURS) }
    fun connectionLog(): String = log.text()
    /** The USB channel can stay open while no image arrives; say so instead of still claiming that video is being received. */
    @Synchronized internal fun checkStall() {
        if (stalled || state.session != SessionState.TRANSMITTING || clock() - lastFrameNanos < STALL_NANOS) return
        stalled = true
        log.add("Sin imagen desde hace ${STALL_NANOS / 1_000_000_000} s, con la conexión abierta. Fotogramas: ${state.framesReceived}.")
        state = state.copy(status = if (state.webcam == null) "No llega imagen del teléfono, aunque la conexión sigue abierta. Si no vuelve, pulsa Desconectar y reconecta."
            else "No llega imagen de la webcam. Si no vuelve, pulsa Desconectar y elígela otra vez.")
        publish()
    }
    private fun logSession() {
        val previous = loggedSession
        if (state.session == previous) return
        loggedSession = state.session
        log.add("Sesión: $previous -> ${state.session}")
        if (previous == SessionState.TRANSMITTING) {
            val statistics = receivedStatistics.snapshot(clock())
            log.add("Vídeo terminado: ${state.framesReceived} fotogramas, ${"%.1f".format(java.util.Locale.ROOT, statistics.averageFps)} FPS de promedio, ${statistics.freezes} pausas, la mayor de ${statistics.longestGapMillis} ms.")
        }
        if (state.session == SessionState.FAILED) log.add("Fallo: ${state.status}")
    }
    @Synchronized fun observe(observer: (DesktopUiState) -> Unit): AutoCloseable {
        observers += observer; observer(state)
        return AutoCloseable { synchronized(this) { observers -= observer } }
    }
    @Synchronized fun start() {
        restoreBackground()
        try {
            identity = secureStore.loadIdentity()
            state = state.copy(devices = secureStore.loadPairedDevices())
        } catch (_: Exception) { state = state.copy(session = SessionState.FAILED, status = "No se pudo abrir la identidad DPAPI. No borres el almacén; revisa el usuario de Windows.") }
        faceWatch.load()
        publish()
    }
    fun state(): DesktopUiState {
        val current = state
        if (current.session != SessionState.TRANSMITTING) return current.copy(receivedFps = 0.0)
        val now = clock()
        val statistics = receivedStatistics.snapshot(now)
        return current.copy(receivedFps = receivedRate.rate(now), averageReceivedFps = statistics.averageFps,
            freezes = statistics.freezes, longestGapMillis = statistics.longestGapMillis)
    }
    @Synchronized fun generateQr() {
        if (identity == null) start()
        val key = identity ?: return
        log.add("Acción: generar QR")
        reset()
        val ticket = tickets.issue(key.publicKey)
        state = state.copy(connecting = true, qrPayload = PairingQr.encode(ticket), qrFingerprint = ticket.desktopFingerprint, status = "QR válido durante cinco minutos. Confirma la huella en Android.")
        usbHost.connect(generation, key.tls, this); publish()
    }
    @Synchronized fun reconnect() {
        if (identity == null) start()
        val key = identity ?: return
        log.add("Acción: reconectar teléfono vinculado")
        reset(); tickets.invalidate()
        state = state.copy(connecting = true, status = "Esperando teléfono vinculado. En Android pulsa Reconectar con PC vinculada.")
        usbHost.connect(generation, key.tls, this); publish()
    }
    /** Turns on one of the webcams of the list. Its images follow the same path as those of the phone. */
    @Synchronized fun useWebcam(cameraId: String) {
        val camera = state.uvcCameras.firstOrNull { it.id == cameraId } ?: return
        if (disposed) return
        log.add("Acción: usar una webcam")
        reset(); tickets.invalidate()
        source = webcams; permitted = true
        val id = generation
        state = state.copy(connecting = true, webcam = camera, status = "Encendiendo ${camera.displayName}…")
        try {
            webcams.open(id, camera, this)
            timer.schedule({ synchronized(this) { if (id == generation && state.connecting) fail("La webcam no envió ninguna imagen. Desconéctala, vuelve a conectarla e inténtalo de nuevo.") } }, WEBCAM_START_MILLIS, TimeUnit.MILLISECONDS)
        } catch (e: Exception) { fail(e.message ?: "No se pudo usar la webcam.") }
        publish()
    }
    /** Ends the current attempt without deleting identity or remembered devices. */
    @Synchronized fun resetConnection() {
        log.add("Acción: restablecer conexión")
        tickets.invalidate()
        try {
            reset()
            state = state.copy(status = "Conexión restablecida. Genera un QR nuevo o reconecta un teléfono vinculado.")
        } catch (_: Exception) {
            state = state.copy(session = SessionState.FAILED, connecting = false, authorization = null, qrPayload = "", rgba = null,
                status = "No se pudo cerrar la conexión de FaroLink. Cierra y vuelve a abrir la aplicación.")
        }
        publish()
    }
    /** The channel stays open briefly after a stop to deliver it; nothing received meanwhile may act on the session. */
    private fun stopped() = state.session == SessionState.DISCONNECTED
    private fun reset() {
        generation++; stopAudio(); faceWatch.sessionEnded()
        val closeFailure = runCatching { source.close() }.exceptionOrNull()
        source = usbHost; peer = null; enrolled = false; permitted = false
        val hadVideo = state.session == SessionState.TRANSMITTING
        if (hadVideo) { state = state.copy(session = SessionState.UNPAIRED); logSession() }
        receivedRate.reset(); receivedStatistics.reset(); backgroundRate.reset()
        if (state.virtualCameraEnabled) runCatching { virtualCamera.clear() }
        state = state.copy(session = SessionState.UNPAIRED, connecting = false, webcam = null, authorization = null, qrPayload = "", rgba = null, framesReceived = 0, receivedFps = 0.0, averageReceivedFps = 0.0, freezes = 0, longestGapMillis = 0, backgroundFps = 0.0)
        if (closeFailure != null) throw closeFailure
    }
    @Synchronized override fun onStatus(id: Long, message: String) { if (id == generation) { log.add("USB: $message"); state = state.copy(status = message); publish() } }
    @Synchronized override fun onAuthenticated(id: Long, peer: VerifiedUsbPeer) {
        if (id != generation || stopped()) return
        this.peer = peer
        state = state.copy(session = SessionState.USB_CONNECTED, status = "USB cifrado. Verificando vínculo."); publish()
        timer.schedule({ synchronized(this) { if (id == generation && !enrolled) fail("El teléfono no completó la vinculación.") } }, 15, TimeUnit.SECONDS)
    }
    /** Only for the log: a version that cannot work together already ended the session with its own message. */
    @Synchronized override fun onPeerVersion(id: Long, version: String?) {
        if (id != generation || stopped()) return
        log.add(when (version) {
            null -> "El teléfono usa una versión de FaroLink anterior a la 0.2.26"
            com.farolink.protocol.BuildInfo.VERSION -> "El teléfono usa la misma versión de FaroLink"
            else -> "El teléfono usa FaroLink $version"
        })
        publish()
    }
    @Synchronized override fun onFrame(id: Long, frame: ProtocolFrame) {
        if (id != generation || stopped()) return
        try {
            when (frame.type) {
                FrameType.HELLO -> {
                    check(!enrolled)
                    val verified = peer ?: error("Identidad no autenticada")
                    val (name, ticket) = SessionMessages.readHello(frame.payload)
                    val known = state.devices.firstOrNull { it.id == verified.fingerprint && it.publicKeyBase64 == Base64.getEncoder().encodeToString(verified.publicKey) }
                    check(if (ticket != null) tickets.consume(ticket) else known != null) { "Vínculo desconocido o QR inválido, vencido o reutilizado" }
                    enrolled = true
                    state = state.copy(session = SessionState.AWAITING_APPROVAL, qrPayload = "", authorization = AuthorizationRequest(verified.fingerprint, name, verified.fingerprint, id), status = "¿Permitir la cámara de $name?")
                    if (known?.automaticallyApprove == true) decideAuthorization(true, true)
                    else timer.schedule({ synchronized(this) { if (id == generation && state.authorization != null) decideAuthorization(false, false, id) } }, authorizationTimeoutMillis, TimeUnit.MILLISECONDS)
                }
                FrameType.STREAM_STARTED -> { check(permitted); log.add("El teléfono inició la cámara"); state = state.copy(status = "Cámara iniciada. Esperando primer fotograma.") }
                FrameType.STOP -> { log.add("El teléfono pidió detener"); disconnect() }
                FrameType.ERROR -> fail("El teléfono no pudo iniciar o mantener la cámara.")
                FrameType.CLOCK_PING -> {
                    check(permitted)
                    usbHost.send(ProtocolFrame(FrameType.CLOCK_PONG, AudioMessages.encodePong(AudioMessages.decodePing(frame.payload), System.nanoTime() / 1_000)))
                }
                FrameType.AUDIO_DEVICES_REQUEST -> { check(permitted); sendAudioDevices(id) }
                FrameType.AUDIO_SELECT -> { check(permitted); val (deviceId, requested) = AudioMessages.decodeSelect(frame.payload); selectAudio(id, deviceId, requested) }
                else -> throw ProtocolViolation("Mensaje inesperado")
            }
        } catch (e: Exception) { fail(e.message ?: "Solicitud inválida") }
        publish()
    }
    private fun sendAudioDevices(id: Long) {
        timer.execute {
            val devices = runCatching { audio.devices() }.getOrDefault(emptyList())
            synchronized(this) { if (id == generation && permitted) runCatching { usbHost.send(ProtocolFrame(FrameType.AUDIO_DEVICES, AudioMessages.encodeDevices(devices))) } }
        }
    }
    /** Captures PC audio only while the authorized phone is recording with it; an empty id stops it. */
    private fun selectAudio(id: Long, deviceId: String, requested: Long) {
        stopAudio()
        if (deviceId.isEmpty()) { publish(); return }
        audioGeneration = requested
        timer.execute {
            synchronized(this) {
                if (id != generation || !permitted || audioGeneration != requested) return@execute
                try {
                    val name = audio.devices().firstOrNull { it.id == deviceId }?.name ?: error("Dispositivo de audio no encontrado")
                    audioCapture = audio.open(deviceId,
                        { pts, pcm -> usbHost.sendAudio(ProtocolFrame(FrameType.AUDIO_DATA, AudioMessages.encodeData(AudioChunk(requested, pts, pcm)))) },
                        { audioLost(id, requested) })
                    state = state.copy(audioInUse = name)
                } catch (e: Exception) {
                    runCatching { usbHost.send(ProtocolFrame(FrameType.AUDIO_LOST, AudioMessages.encodeGeneration(requested))) }
                    state = state.copy(audioInUse = "", status = "No se pudo abrir el audio de la PC: ${e.message}")
                }
                publish()
            }
        }
    }
    @Synchronized private fun audioLost(id: Long, requested: Long) {
        if (id != generation || audioGeneration != requested) return
        audioCapture = null
        state = state.copy(audioInUse = "", status = "Se perdió la fuente de audio de la PC.")
        runCatching { usbHost.send(ProtocolFrame(FrameType.AUDIO_LOST, AudioMessages.encodeGeneration(requested))) }
        publish()
    }
    @Synchronized fun stopAudio() {
        audioGeneration++
        runCatching { audioCapture?.close() }
        audioCapture = null
        if (state.audioInUse.isNotEmpty()) { state = state.copy(audioInUse = ""); publish() }
    }
    @Synchronized fun decideAuthorization(permit: Boolean, remember: Boolean, expectedSession: Long = generation) {
        if (expectedSession != generation) return
        val request = state.authorization ?: return
        try {
            if (permit) {
                val verified = peer ?: error("Sin identidad")
                val record = PairedDevice(verified.fingerprint, request.deviceName, verified.fingerprint, remember, Base64.getEncoder().encodeToString(verified.publicKey))
                val devices = state.devices.filterNot { it.id == record.id } + record
                secureStore.savePairedDevices(devices)
                state = state.copy(devices = devices)
                usbHost.send(ProtocolFrame(FrameType.PAIRED))
                permitted = true; usbHost.authorizeVideo(true)
            }
            usbHost.send(ProtocolFrame(FrameType.AUTHORIZATION_RESULT, byteArrayOf(if (permit) 1 else 0)))
            state = state.copy(authorization = null, session = if (permit) SessionState.APPROVED else SessionState.REJECTED, connecting = permit, status = if (permit) "Permitido. Esperando cámara." else "Solicitud rechazada.")
        } catch (e: Exception) { fail("No se pudo completar la autorización: ${e.message}") }
        publish()
    }
    @Synchronized override fun onVideo(id: Long, rgba: ByteArray, rotation: Int) {
        if (id != generation || !permitted) return
        val now = clock()
        if (stalled) { stalled = false; log.add("La imagen volvió tras ${(now - lastFrameNanos) / 1_000_000} ms.") }
        lastFrameNanos = now
        receivedRate.mark(now)
        receivedStatistics.mark(now)
        // Faces are read from the original image; nothing of it is kept or shown.
        faceWatch.submit(rgba, rotation)
        val stage = background
        if (stage == null) show(rgba, rotation) else stage.submit(id, rgba, rotation)
        state = state.copy(framesReceived = state.framesReceived + 1, receivedFps = receivedRate.rate(now), session = SessionState.TRANSMITTING, connecting = false, status = state.webcam?.let { "Usando ${it.displayName}." } ?: "Recibiendo vídeo local cifrado."); publish()
    }
    /** The only way an image reaches the window and the other applications. */
    private fun show(rgba: ByteArray, rotation: Int) {
        if (state.virtualCameraEnabled) {
            runCatching { virtualCamera.publish(rgba, rotation) }.onFailure {
                runCatching { virtualCamera.clear() }
                state = state.copy(virtualCameraStatus = "No se pudo enviar video a la cámara virtual.")
            }
        }
        state = state.copy(rgba = rgba, videoRotation = rotation)
    }
    private fun restoreBackground() {
        if (backgroundRestored) return
        backgroundRestored = true
        val wanted = backgroundChoice.read()
        val picture = runCatching { pictures.load() }.onFailure { log.add("Fondo: no se pudo leer la imagen guardada (${it.javaClass.simpleName})") }.getOrNull()
        // Without its picture, the blur is what still hides the room.
        val lost = wanted == BackgroundMode.IMAGE && picture == null
        state = state.copy(backgroundPicture = picture, pictureProblem = if (lost) PICTURE_LOST else "", blurStrength = backgroundChoice.readStrength())
        if (wanted != BackgroundMode.REAL) switchBackground(if (lost) BackgroundMode.BLUR else wanted)
    }
    @Synchronized fun setBackgroundBlur(enabled: Boolean) = chooseBackground(BackgroundMode.BLUR, enabled)
    /** Does nothing until a picture has been chosen with [chooseBackgroundPicture]. */
    @Synchronized fun setBackgroundImage(enabled: Boolean) { if (!enabled || state.backgroundPicture != null) chooseBackground(BackgroundMode.IMAGE, enabled) }
    private fun chooseBackground(mode: BackgroundMode, enabled: Boolean) {
        if (disposed || enabled == (backgroundMode == mode)) return
        backgroundRestored = true
        // A picture still being read must not replace what was chosen after it.
        pictureGeneration++; state = state.copy(pictureBusy = false, pictureProblem = "")
        switchBackground(if (enabled) mode else BackgroundMode.REAL)
        rememberBackground()
        publish()
    }
    @Synchronized fun setBlurStrength(strength: BlurStrength) {
        if (disposed || strength == state.blurStrength) return
        state = state.copy(blurStrength = strength); background?.strength = strength
        remember { backgroundChoice.writeStrength(strength) }
        publish()
    }
    private fun rememberBackground() = remember { backgroundChoice.write(backgroundMode) }
    private fun remember(write: () -> Unit) {
        runCatching(write).onFailure {
            log.add("Fondo: no se pudo recordar la elección (${it.javaClass.simpleName})")
            state = state.copy(status = "No se pudo recordar el fondo elegido. Compruébalo la próxima vez que abras FaroLink.")
        }
    }
    /**
     * Asks for a picture with [pick], reads it and turns it on, all on its own thread. Until then, if it fails or if [pick]
     * gives none, the background stays as it was.
     */
    @Synchronized fun chooseBackgroundPicture(pick: () -> java.nio.file.Path?) {
        if (disposed || state.pictureBusy) return
        backgroundRestored = true
        val id = ++pictureGeneration
        state = state.copy(pictureBusy = true, pictureProblem = ""); publish()
        Thread({
            val result = try { Result.success(pick()?.let(pictures::choose)) } catch (e: Throwable) { Result.failure(e) }
            synchronized(this) {
                if (disposed) return@synchronized
                val picture = result.getOrNull()
                if (picture != null) state = state.copy(backgroundPicture = picture)
                if (id != pictureGeneration) { publish(); return@synchronized }
                state = state.copy(pictureBusy = false)
                if (picture != null) { switchBackground(BackgroundMode.IMAGE); rememberBackground() }
                else result.exceptionOrNull()?.let { error ->
                    log.add("Fondo: no se pudo usar la imagen elegida (${error.javaClass.simpleName})")
                    state = state.copy(pictureProblem = (error as? java.io.IOException)?.takeIf { it !is java.nio.file.FileSystemException }?.message ?: "No se pudo usar la imagen elegida.")
                }
                publish()
            }
        }, "farolink-picture").apply { isDaemon = true }.start()
    }
    private fun switchBackground(mode: BackgroundMode) {
        val enabled = mode != BackgroundMode.REAL
        backgroundMode = mode
        background?.close(); backgroundFaces?.close(); backgroundRate.reset()
        val finder = if (enabled) BackgroundFaces(faceFinder, log = log::add) else null
        backgroundFaces = finder
        background = if (enabled) BackgroundStage(segmenter, picture = if (mode == BackgroundMode.IMAGE) state.backgroundPicture else null, faces = { rgba, rotation -> faceWatch.state.run { if (this.enabled && faces != null) marks else null } ?: finder?.near(rgba, rotation) }, onFrame = ::onBackground).also { it.strength = state.blurStrength } else null
        // The last image still shows the room, and the virtual camera would keep repeating it for a second.
        if (enabled) { if (state.virtualCameraEnabled) runCatching { virtualCamera.clear() }; state = state.copy(rgba = null) }
        state = state.copy(backgroundBlur = mode == BackgroundMode.BLUR, backgroundImage = mode == BackgroundMode.IMAGE, backgroundFps = 0.0, backgroundNobody = false,
            backgroundStatus = when (mode) { BackgroundMode.REAL -> ""; BackgroundMode.BLUR -> BLUR_WAITING; BackgroundMode.IMAGE -> IMAGE_WAITING })
    }
    @Synchronized private fun onBackground(stage: BackgroundStage, result: BackgroundStage.Result) {
        if (stage !== background || result.session != generation || !permitted) return
        if (result.rgba == null) {
            if (state.virtualCameraEnabled) runCatching { virtualCamera.clear() }
            state = state.copy(rgba = null)
        } else {
            show(result.rgba, result.rotation)
            val now = clock(); backgroundRate.mark(now)
            state = state.copy(backgroundFps = backgroundRate.rate(now))
        }
        state = state.copy(backgroundNobody = result.nobody)
        val image = backgroundMode == BackgroundMode.IMAGE
        val status = when { result.rgba == null -> BLUR_BLANK; result.recognized -> if (image) IMAGE_ACTIVE else BLUR_ACTIVE; else -> if (image) IMAGE_WHOLE else BLUR_WHOLE }
        if (status != state.backgroundStatus) { if (!result.recognized) log.add("Fondo: $status Causa: ${result.problem}"); state = state.copy(backgroundStatus = status) }
        publish()
    }
    /** Reads the newest state here, because two threads may report theirs in the wrong order. */
    @Synchronized private fun onFaces() { state = state.copy(faces = faceWatch.state); publish() }
    // Not synchronized: the watch has its own lock and reports back through onFaces.
    fun setFaceDetection(enabled: Boolean) { if (!disposed) { log.add("Rostros: ${if (enabled) "activar" else "desactivar"}"); faceWatch.setEnabled(enabled) } }
    fun enrollFace(name: String) = faceWatch.enroll(name)
    fun cancelFaceEnrollment() = faceWatch.cancelEnroll()
    fun removeFace(id: String) = faceWatch.remove(id)
    fun forgetFaceVisits() = faceWatch.forgetVisits()
    fun eraseFaces() = faceWatch.eraseAll()
    fun setFaceCaptures(enabled: Boolean) = faceWatch.setCapturing(enabled)
    fun nameFaceCapture(id: String, name: String) = faceWatch.nameCapture(id, name)
    fun deleteFaceCapture(id: String) = faceWatch.deleteCapture(id)
    fun deleteFaceCaptures() = faceWatch.deleteCaptures()
    @Synchronized override fun onClosed(id: Long, reason: String) {
        if (id != generation) return
        log.add(if (state.webcam == null) "Conexión USB cerrada: $reason" else "Webcam cerrada: $reason")
        generation++
        permitted = false; peer = null; stopAudio(); faceWatch.sessionEnded()
        if (state.virtualCameraEnabled) runCatching { virtualCamera.clear() }
        tickets.invalidate()
        state = state.copy(session = if (state.session == SessionState.REJECTED) SessionState.REJECTED else SessionState.DISCONNECTED, status = if (state.session == SessionState.DISCONNECTED) state.status else if (state.webcam != null) reason else usbErrorMessage(reason), connecting = false, authorization = null, qrPayload = "", rgba = null); publish()
    }
    private fun fail(reason: String) {
        generation++; permitted = false; peer = null; stopAudio(); faceWatch.sessionEnded(); source.close(); tickets.invalidate()
        if (state.virtualCameraEnabled) runCatching { virtualCamera.clear() }
        state = state.copy(session = SessionState.FAILED, connecting = false, authorization = null, qrPayload = "", rgba = null, status = reason)
        publish()
    }
    @Synchronized fun disconnect() {
        val phone = source === usbHost
        if (phone) runCatching { usbHost.send(ProtocolFrame(FrameType.STOP)) }
        val current = generation
        permitted = false; stopAudio(); faceWatch.sessionEnded(); usbHost.authorizeVideo(false)
        if (state.virtualCameraEnabled) runCatching { virtualCamera.clear() }
        tickets.invalidate()
        state = state.copy(session = SessionState.DISCONNECTED, connecting = false, authorization = null, qrPayload = "", rgba = null, status = if (phone) "Desconectado." else "Webcam apagada.")
        // The phone needs a moment to receive the stop; a webcam is turned off at once.
        if (!phone) { generation++; runCatching { source.close() } }
        else timer.schedule({ synchronized(this) { if (generation == current) { generation++; usbHost.close() } } }, 150, TimeUnit.MILLISECONDS)
        publish()
    }
    @Synchronized fun forget(id: String) {
        // Stop first: a storage failure must not keep the camera of a revoked phone running.
        if (peer?.fingerprint == id) disconnect()
        try {
            val devices = state.devices.filterNot { it.id == id }; secureStore.savePairedDevices(devices)
            state = state.copy(devices = devices)
        } catch (_: Exception) { state = state.copy(status = "No se pudo guardar la revocación. El teléfono sigue vinculado; vuelve a pulsar Olvidar.") }
        publish()
    }
    @Synchronized fun selectMode(mode: ConnectionMode) { disconnect(); state = state.copy(selectedMode = mode, webcam = null); if (mode == ConnectionMode.UVC_WEBCAM) refreshUvc() else publish() }
    @Synchronized fun refreshUvc() {
        if (disposed) return
        val id = ++uvcGeneration
        state = state.copy(uvcBusy = true, uvcStatus = "Buscando webcams…"); publish()
        Thread({
            val result = runCatching { uvcProvider.cameras() }
            synchronized(this) {
                if (disposed || id != uvcGeneration) return@synchronized
                val cameras = result.getOrDefault(emptyList())
                state = state.copy(uvcBusy = false, uvcCameras = cameras, uvcStatus = when {
                    result.isFailure -> "No se pudieron leer las cámaras de Windows. Pulsa Actualizar detección para volver a intentarlo."
                    cameras.isEmpty() -> "Windows no reconoce ninguna webcam USB."
                    cameras.size == 1 -> "Windows reconoce una webcam USB."
                    else -> "Windows reconoce ${cameras.size} webcams USB."
                }); publish()
            }
        }, "farolink-webcams").apply { isDaemon = true }.start()
    }
    @Synchronized fun showSettings(show: Boolean) { state = state.copy(settingsVisible = show); publish() }
    @Synchronized fun setPcName(value: String) { state = state.copy(pcName = value.take(48)); publish() }
    @Synchronized fun enableVirtualCamera() {
        if (disposed || state.virtualCameraBusy || state.virtualCameraEnabled) return
        val id = ++virtualGeneration
        state = state.copy(virtualCameraBusy = true, virtualCameraStatus = "Activando cámara virtual…"); publish()
        Thread({
            val result = runCatching { virtualCamera.start() }
            synchronized(this) {
                if (disposed || id != virtualGeneration) { if (result.isSuccess) runCatching { virtualCamera.close() }; return@synchronized }
                state = state.copy(virtualCameraBusy = false, virtualCameraEnabled = result.isSuccess,
                    virtualCameraStatus = if (result.isSuccess) "Cámara virtual activa. Selecciona FaroLink en la otra aplicación. Si no puede abrirla, cierra antes la que ya la esté usando." else (result.exceptionOrNull()?.message ?: "No se pudo activar la cámara virtual."))
                publish()
            }
        }, "farolink-virtual-camera").apply { isDaemon = true; start() }
    }
    @Synchronized fun disableVirtualCamera() {
        virtualGeneration++
        if (state.virtualCameraEnabled) { runCatching { virtualCamera.clear() }; runCatching { virtualCamera.close() } }
        state = state.copy(virtualCameraEnabled = false, virtualCameraBusy = false, virtualCameraStatus = "Cámara virtual desactivada."); publish()
    }
    private fun publish() {
        logSession()
        if (state.session != SessionState.TRANSMITTING) stalled = false
        observers.toList().forEach { it(state) }
    }
    internal companion object {
        const val WEBCAM_START_MILLIS = 12_000L
        const val STALL_NANOS = 3_000_000_000L
        const val BLUR_WAITING = "El fondo se desenfocará en cuanto llegue la imagen."
        const val BLUR_ACTIVE = "Fondo desenfocado. Lo ven así las aplicaciones que usan la cámara FaroLink."
        const val BLUR_WHOLE = "No se pudo separar a la persona. Se desenfoca toda la imagen para no mostrar el lugar real; FaroLink volverá a intentarlo cada pocos segundos."
        const val BLUR_BLANK = "No se pudo ocultar el fondo. La imagen no se muestra para no enseñar el lugar real."
        const val IMAGE_WAITING = "Tu imagen aparecerá detrás de ti en cuanto llegue el vídeo."
        const val IMAGE_ACTIVE = "Tu imagen sustituye el lugar real. Lo ven así las aplicaciones que usan la cámara FaroLink."
        const val IMAGE_WHOLE = "No se pudo separar a la persona. Solo se muestra tu imagen, para no enseñar el lugar real; FaroLink volverá a intentarlo cada pocos segundos."
        const val PICTURE_LOST = "No se pudo abrir la imagen guardada, así que se desenfoca el fondo. Elige otra imagen."
    }
    @Synchronized override fun close() { disposed = true; background?.close(); background = null; backgroundFaces?.close(); faceWatch.close(); stopAudio(); disableVirtualCamera(); generation++; permitted = false; source.close(); timer.shutdownNow() }
}
