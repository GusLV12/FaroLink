package com.farolink.app

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import com.farolink.app.usb.AndroidConnection
import com.farolink.protocol.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    val pairedFingerprint: String? = null, val encodedFrames: Long = 0, val sessionId: Long = 0,
)
class FaroLinkViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("farolink-pairs", 0)
    private val state = MutableStateFlow(AndroidUiState(pairedFingerprint = preferences.getString("pc-pin", null), deviceName = preferences.getString("name", Build.MODEL) ?: Build.MODEL))
    val uiState: StateFlow<AndroidUiState> = state
    private val connection = AndroidConnection(application)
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
    fun setFacing(facing: CameraFacing) = update { it.copy(cameraFacing = facing) }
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
        update { it.copy(sessionId = id, session = SessionState.USB_CONNECTED, fingerprint = pin, message = "Esperando USB.", encodedFrames = 0) }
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
                    FrameType.STOP -> stop()
                    else -> throw ProtocolViolation("Mensaje de PC inesperado")
                }
            } } },
            { reason -> synchronized(this) { if (id == attempt.get()) { permitted = false; closeCapture?.invoke(); update { it.copy(session = if (it.session == SessionState.REJECTED) SessionState.REJECTED else SessionState.DISCONNECTED, message = reason) } } } })
    }
    @Synchronized fun <T> withCapturePermission(id: Long, action: () -> T): T? = if (permitted && attempt.get() == id) action() else null
    @Synchronized fun registerCapture(id: Long, close: () -> Unit): Boolean {
        if (!permitted || attempt.get() != id) return false
        closeCapture = close
        return true
    }
    @Synchronized fun beginVideo(rotation: Int) {
        check(permitted)
        require(rotation in listOf(0, 90, 180, 270))
        connection.send(ProtocolFrame(FrameType.VIDEO_CONFIG, SessionMessages.encode { writeInt(1280); writeInt(720); writeInt(rotation) }))
    }
    @Synchronized fun sendVideo(sample: VideoSample): Boolean {
        if (!permitted) return false
        val sent = connection.offerVideo(sample)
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
        attempt.incrementAndGet(); permitted = false; closeCapture?.invoke(); connection.stop(); ticket = null
        update { it.copy(session = SessionState.DISCONNECTED, message = "Transmisión detenida.", scannerVisible = false, confirmFingerprint = false, connectionMode = null) }
    }
    override fun onCleared() { permitted = false; closeCapture?.invoke(); connection.close() }
}
