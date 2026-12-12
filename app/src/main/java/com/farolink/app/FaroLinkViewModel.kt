package com.farolink.app

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.farolink.app.usb.AndroidConnection
import com.farolink.protocol.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

enum class CameraFacing { FRONT, BACK }
data class AndroidUiState(
    val session: SessionState = SessionState.UNPAIRED, val message: String = "Sin conexión",
    val scannerVisible: Boolean = false, val modePickerVisible: Boolean = false,
    val uvcNoticeVisible: Boolean = false, val uvcGuideVisible: Boolean = false,
    val connectionMode: ConnectionMode? = null,
    val uvcCompatibility: UvcCompatibility = UvcCompatibilityPolicy.evaluate(Build.VERSION.SDK_INT),
    val settingsVisible: Boolean = false, val cameraFacing: CameraFacing = CameraFacing.BACK,
    val microphoneEnabled: Boolean = false, val deviceName: String = Build.MODEL,
    val fingerprint: String? = null, val confirmFingerprint: Boolean = false,
    val pairedFingerprint: String? = null, val encodedFrames: Long = 0, val capturedFps: Double = 0.0, val encodedFps: Double = 0.0, val sentFps: Double = 0.0, val sessionId: Long = 0,
    val profiles: List<VideoProfile> = emptyList(), val selectedProfile: VideoProfile = VideoProfile.DEFAULT,
    val profilePending: Boolean = false, val profileStatus: String = "Consultando capacidades…",
    val zoomRatio: Float = 1f, val zoomMin: Float = 1f, val zoomMax: Float = 1f,
)
class FaroLinkViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("farolink-pairs", 0)
    private val state = MutableStateFlow(AndroidUiState(pairedFingerprint = preferences.getString("pc-pin", null), deviceName = preferences.getString("name", Build.MODEL) ?: Build.MODEL))
    val uiState: StateFlow<AndroidUiState> = state
    private val connection = AndroidConnection(application)
    private val captureRate = FrameRateMeter()
    private val encodeRate = FrameRateMeter()
    private val sentRate = FrameRateMeter()
    private var sensorAnchor: Long? = null
    private var clockAnchor: Long = 0
    private var lastWorkingProfile = VideoProfile.DEFAULT
    private var fallbackProfile: VideoProfile? = null
    private var stableFallbackProfile: VideoProfile? = null
    private var pendingConfiguration: VideoConfiguration? = null
    private var captureReady = false
    private var lastCaptureArrival = 0L
    private var captureGeneration = 0L
    private var configurationGeneration = 0L
    init {
        refreshProfiles()
        viewModelScope.launch {
            while (true) {
                delay(1_000)
                synchronized(this@FaroLinkViewModel) {
                    if (permitted) {
                        val now = System.nanoTime()
                        update { it.copy(capturedFps = captureRate.rate(now), encodedFps = encodeRate.rate(now), sentFps = sentRate.rate(now)) }
                        if (captureReady && state.value.selectedProfile.fps == 60 && lastCaptureArrival != 0L && now - lastCaptureArrival > 4_000_000_000L) {
                            captureReady = false
                            recoverProfile(state.value.selectedProfile, "La captura se interrumpió.")
                        }
                    }
                }
            }
        }
    }
    private var ticket: PairingTicket? = null
    private val attempt = AtomicLong()
    @Volatile private var permitted = false
    @Volatile var closeCapture: (() -> Unit)? = null
    @Synchronized private fun update(change: (AndroidUiState) -> AndroidUiState) { state.value = change(state.value) }
    fun showScanner(show: Boolean) = update { it.copy(scannerVisible = show) }
    fun showModePicker(show: Boolean) = update { it.copy(modePickerVisible = show) }
    fun chooseSecureMode() {
        stop()
        update { it.copy(session = SessionState.UNPAIRED, connectionMode = ConnectionMode.SECURE_FAROLINK, modePickerVisible = false, scannerVisible = true) }
    }
    fun chooseUvcMode() = update { it.copy(modePickerVisible = false, uvcNoticeVisible = true) }
    fun dismissUvcNotice() = update { it.copy(uvcNoticeVisible = false) }
    fun confirmUvcNotice() = update { it.copy(uvcNoticeVisible = false, uvcGuideVisible = true) }
    fun closeUvcGuide() = update { it.copy(uvcGuideVisible = false) }
    fun showSettings(show: Boolean) = update { it.copy(settingsVisible = show) }
    fun setFacing(facing: CameraFacing) { update { it.copy(cameraFacing = facing, zoomRatio = 1f, zoomMin = 1f, zoomMax = 1f) }; refreshProfiles() }
    fun setZoomRange(min: Float, max: Float) {
        if (!isValidZoomRange(min, max)) return
        update { it.copy(zoomMin = min, zoomMax = max, zoomRatio = clampZoom(it.zoomRatio, min, max) ?: min) }
    }
    fun setZoom(value: Float) {
        update { state -> clampZoom(value, state.zoomMin, state.zoomMax)?.let { state.copy(zoomRatio = it) } ?: state }
    }
    fun refreshProfiles() {
        val facing = state.value.cameraFacing
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { CameraProfileDiscovery.candidates(getApplication(), facing) }
            synchronized(this@FaroLinkViewModel) {
                if (state.value.cameraFacing != facing) return@synchronized
                val profiles = result.getOrDefault(emptyList())
                update { it.copy(profiles = profiles, profileStatus = if (profiles.isEmpty()) "Sin perfiles detectados; revisa el permiso de cámara." else "Perfiles detectados; la compatibilidad se confirma al iniciar.") }
            }
        }
    }
    @Synchronized fun selectProfile(profile: VideoProfile) {
        if (state.value.profilePending || profile !in state.value.profiles || profile == state.value.selectedProfile) return
        fallbackProfile = if (permitted) lastWorkingProfile else null
        stableFallbackProfile = null
        update { it.copy(selectedProfile = profile, profilePending = permitted, profileStatus = if (permitted) "Aplicando calidad…" else "Calidad seleccionada; se confirmará al iniciar.") }
    }
    fun setDeviceName(name: String) { val value = name.trim().take(48).ifEmpty { Build.MODEL }; preferences.edit().putString("name", value).apply(); update { it.copy(deviceName = value) } }
    @Synchronized fun qrScanned(raw: String) {
        when (val result = PairingQr.decode(raw)) {
            is QrValidation.Invalid -> update { it.copy(message = "QR rechazado: ${result.reason}", scannerVisible = false, session = SessionState.FAILED) }
            is QrValidation.Valid -> {
                ticket = result.ticket
                update { it.copy(session = SessionState.QR_VALIDATED, message = "Compara esta huella con Windows.", scannerVisible = false, fingerprint = result.ticket.desktopFingerprint, confirmFingerprint = true) }
            }
        }
    }
    fun confirmFingerprint() {
        val candidate = ticket ?: return
        if (PairingQr.decode(PairingQr.encode(candidate)) !is QrValidation.Valid) { captureFailed("El QR venció. Genera otro."); return }
        update { it.copy(confirmFingerprint = false) }
        connect(candidate.desktopFingerprint, candidate)
    }
    fun reconnect() {
        val pin = preferences.getString("pc-pin", null) ?: return
        stop(); connect(pin, null)
    }
    fun forgetPc() { stop(); preferences.edit().remove("pc-pin").remove("pc-key").apply(); update { it.copy(pairedFingerprint = null) } }
    @Synchronized private fun connect(pin: String, proof: PairingTicket?) {
        val id = attempt.incrementAndGet()
        var peerKey: ByteArray? = null
        captureRate.reset(); encodeRate.reset(); sentRate.reset(); sensorAnchor = null
        update { it.copy(sessionId = id, session = SessionState.USB_CONNECTED, fingerprint = pin, message = "Esperando USB.", encodedFrames = 0, capturedFps = 0.0, encodedFps = 0.0) }
        connection.connect(pin, proof, state.value.deviceName,
            { message -> synchronized(this) { if (id == attempt.get()) update { it.copy(message = message) } } },
            { key -> synchronized(this) { if (id == attempt.get()) { peerKey = key; update { it.copy(session = SessionState.AWAITING_APPROVAL) } } } },
            { frame -> synchronized(this) { if (id == attempt.get()) {
                when (frame.type) {
                    FrameType.PAIRED -> {
                        val key = peerKey ?: throw ProtocolViolation("PC sin identidad autenticada")
                        check(KeyFingerprints.sha256(key) == pin)
                        check(preferences.edit().putString("pc-pin", pin).putString("pc-key", java.util.Base64.getEncoder().encodeToString(key)).commit()) { "No se pudo guardar el vínculo" }
                        update { it.copy(pairedFingerprint = pin) }; ticket = null
                    }
                    FrameType.AUTHORIZATION_RESULT -> {
                        if (frame.payload.size != 1 || frame.payload[0].toInt() !in 0..1 || permitted) throw ProtocolViolation("Autorización inválida")
                        permitted = frame.payload[0].toInt() == 1
                        update { it.copy(session = if (permitted) SessionState.APPROVED else SessionState.REJECTED, message = if (permitted) "Permitido por Windows. Iniciando cámara." else "La PC rechazó la cámara.") }
                        if (!permitted) connection.stop()
                    }
                    FrameType.VIDEO_CONFIG_RESULT -> {
                        val reply = VideoConfigurationResult.decode(frame.payload)
                        if (reply.configuration == pendingConfiguration) {
                            if (!reply.accepted) recoverProfile(reply.configuration.profile, "La PC no aceptó esta calidad.")
                        }
                    }
                    FrameType.VIDEO_CONFIG_READY -> {
                        val configuration = VideoConfiguration.decode(frame.payload)
                        if (configuration == pendingConfiguration) {
                            captureGeneration++
                            pendingConfiguration = null
                            if (configuration.profile.fps == 60) stableFallbackProfile = fallbackProfile ?: stableFallbackProfile ?: lastWorkingProfile.takeIf { it != configuration.profile }
                            captureReady = true
                            lastWorkingProfile = configuration.profile; fallbackProfile = null
                            update { it.copy(profilePending = false, profileStatus = "Vídeo recibido. La aplicación de PC puede negociar otra resolución.") }
                        }
                    }
                    FrameType.STOP -> stop()
                    else -> throw ProtocolViolation("Mensaje de PC inesperado")
                }
            } } },
            { reason -> synchronized(this) { if (id == attempt.get()) {
                permitted = false; closeCapture?.invoke(); pendingConfiguration = null; fallbackProfile = null; stableFallbackProfile = null; captureReady = false
                captureRate.reset(); encodeRate.reset(); sentRate.reset(); sensorAnchor = null
                update { it.copy(session = if (it.session == SessionState.REJECTED) SessionState.REJECTED else SessionState.DISCONNECTED, message = reason, profilePending = false, capturedFps = 0.0, encodedFps = 0.0, sentFps = 0.0) }
            } } })
    }
    @Synchronized fun <T> withCapturePermission(id: Long, action: () -> T): T? = if (permitted && attempt.get() == id) action() else null
    @Synchronized fun registerCapture(id: Long, close: () -> Unit): Boolean {
        if (!permitted || attempt.get() != id) return false
        closeCapture = close
        captureRate.reset(); encodeRate.reset(); sentRate.reset(); sensorAnchor = null; captureReady = false; lastCaptureArrival = 0
        val generation = ++captureGeneration
        val profile = state.value.selectedProfile
        viewModelScope.launch {
            delay(10_000)
            synchronized(this@FaroLinkViewModel) {
                if (permitted && attempt.get() == id && captureGeneration == generation && state.value.selectedProfile == profile) {
                    captureGeneration++
                    recoverProfile(profile, "La cámara no produjo vídeo con esta calidad.")
                }
            }
        }
        return true
    }
    @Synchronized fun beginVideo(profile: VideoProfile, rotation: Int) {
        check(permitted)
        val configuration = VideoConfiguration(profile, rotation, ++configurationGeneration)
        pendingConfiguration = configuration
        connection.send(ProtocolFrame(FrameType.VIDEO_CONFIG, configuration.encode()))
    }
    @Synchronized fun captureProfileFailed(profile: VideoProfile, message: String) {
        if (state.value.selectedProfile != profile) return
        recoverProfile(profile, message)
    }
    @Synchronized private fun recoverProfile(failed: VideoProfile, message: String) {
        captureGeneration++
        val fallback = fallbackProfile ?: stableFallbackProfile ?: if (failed != lastWorkingProfile) lastWorkingProfile else null
        fallbackProfile = null; stableFallbackProfile = null; pendingConfiguration = null; captureReady = false
        if (fallback != null && fallback != failed && permitted) {
            lastWorkingProfile = fallback
            update { it.copy(selectedProfile = fallback, profilePending = true, profileStatus = "$message Recuperando calidad anterior…") }
        } else captureFailed(message)
    }
    @Synchronized fun noteCapturedFrame(sensorTimestamp: Long? = null) {
        if (!permitted) return
        val now = System.nanoTime()
        lastCaptureArrival = now
        if (sensorTimestamp == null) captureRate.mark(now) else {
            val base = sensorAnchor ?: sensorTimestamp.also { sensorAnchor = it; clockAnchor = now }
            val offset = sensorTimestamp - base
            if (offset >= 0 && offset < 86_400_000_000_000L) captureRate.mark(clockAnchor + offset)
        }
    }
    @Synchronized fun sendVideo(sample: VideoSample): Boolean {
        if (!permitted) return false
        val counted = sample.flags and 2 == 0
        if (counted) encodeRate.mark(System.nanoTime())
        val id = attempt.get()
        val sent = connection.offerVideo(sample) { synchronized(this) { if (permitted && attempt.get() == id && counted) sentRate.mark(System.nanoTime()) } }
        if (sent && sample.flags and 2 == 0) {
            if (state.value.session == SessionState.APPROVED) {
                connection.send(ProtocolFrame(FrameType.STREAM_STARTED))
                update { it.copy(session = SessionState.TRANSMITTING, message = "Transmitiendo por USB cifrado.") }
            }
            update { it.copy(encodedFrames = it.encodedFrames + 1) }
        }
        return sent
    }
    @Synchronized fun captureFailed(message: String) { runCatching { connection.send(ProtocolFrame(FrameType.ERROR)) }; stop(); update { it.copy(session = SessionState.FAILED, message = message) } }
    @Synchronized fun stop() {
        attempt.incrementAndGet(); captureGeneration++; permitted = false; closeCapture?.invoke(); connection.stop(); ticket = null
        captureRate.reset(); encodeRate.reset(); sentRate.reset(); sensorAnchor = null; fallbackProfile = null; stableFallbackProfile = null; pendingConfiguration = null; captureReady = false; lastCaptureArrival = 0
        update { it.copy(session = SessionState.DISCONNECTED, message = "Transmisión detenida.", scannerVisible = false, confirmFingerprint = false, connectionMode = null, capturedFps = 0.0, encodedFps = 0.0, sentFps = 0.0, profilePending = false) }
    }
    override fun onCleared() { permitted = false; closeCapture?.invoke(); connection.close() }
}
