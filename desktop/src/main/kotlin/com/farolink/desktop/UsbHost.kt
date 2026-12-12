package com.farolink.desktop

import com.farolink.protocol.*
import java.security.cert.X509Certificate

class VerifiedUsbPeer private constructor(val certificate: X509Certificate) {
    val publicKey: ByteArray get() = certificate.publicKey.encoded
    val fingerprint: String get() = KeyFingerprints.sha256(publicKey)
    internal companion object { fun afterTls(certificate: X509Certificate) = VerifiedUsbPeer(certificate) }
}
interface UsbHostListener {
    fun onStatus(id: Long, message: String)
    fun onAuthenticated(id: Long, peer: VerifiedUsbPeer)
    fun onFrame(id: Long, frame: ProtocolFrame)
    fun onClosed(id: Long, reason: String)
    fun onVideo(id: Long, rgba: ByteArray, rotation: Int = 0)
}
interface UsbAccessoryHost : AutoCloseable {
    fun connect(id: Long, identity: TlsIdentity, listener: UsbHostListener)
    fun send(frame: ProtocolFrame)
    fun authorizeVideo(allowed: Boolean)
    /** Best-effort audio path; hosts without one drop the block. */
    fun sendAudio(frame: ProtocolFrame): Boolean = false
}
class DesktopIdentity internal constructor(val tls: TlsIdentity, internal val encodedPrivateKey: ByteArray) {
    val publicKey: ByteArray get() = tls.publicKey
}
interface DesktopSecureStore {
    fun loadIdentity(): DesktopIdentity
    fun loadPairedDevices(): List<PairedDevice>
    fun savePairedDevices(devices: List<PairedDevice>)
}
interface VirtualCameraOutput : AutoCloseable {
    fun start()
    fun publish(rgba: ByteArray, rotation: Int)
    fun clear()
}
object UnavailableVirtualCameraOutput : VirtualCameraOutput {
    override fun start() = throw UnsupportedOperationException("Cámara virtual no disponible")
    override fun publish(rgba: ByteArray, rotation: Int) = Unit
    override fun clear() = Unit
    override fun close() = Unit
}
object UnavailableSecureStore : DesktopSecureStore {
    override fun loadIdentity(): DesktopIdentity = throw SecurityException("Almacenamiento seguro no disponible")
    override fun loadPairedDevices(): List<PairedDevice> = throw SecurityException("Almacenamiento seguro no disponible")
    override fun savePairedDevices(devices: List<PairedDevice>) = throw SecurityException("Almacenamiento seguro no disponible")
}
data class UvcCamera(val id: String, val displayName: String)
interface UvcCameraProvider { val availabilityMessage: String; fun cameras(): List<UvcCamera> }
class UnavailableUvcCameraProvider : UvcCameraProvider {
    override val availabilityMessage = "UVC no forma parte de la entrega 0.2.0."
    override fun cameras() = emptyList<UvcCamera>()
}
