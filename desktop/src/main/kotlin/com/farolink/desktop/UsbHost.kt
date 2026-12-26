package com.farolink.desktop

import com.farolink.protocol.*
import java.security.cert.X509Certificate

class VerifiedUsbPeer private constructor(val certificate: X509Certificate) {
    val publicKey: ByteArray get() = certificate.publicKey.encoded
    val fingerprint: String get() = KeyFingerprints.sha256(publicKey)
    internal companion object { fun afterTls(certificate: X509Certificate) = VerifiedUsbPeer(certificate) }
}
/** What any camera reports. [id] is the session it was opened with, so late news of an earlier one can be told apart. */
interface CameraListener {
    fun onVideo(id: Long, rgba: ByteArray, rotation: Int = 0)
    fun onClosed(id: Long, reason: String)
}
/** Holds at most one open camera. Closing it turns the camera off and may be repeated. */
interface CameraSource : AutoCloseable
/** A camera that belongs to this PC: choosing it is the permission. */
interface WebcamSource : CameraSource { fun open(id: Long, camera: UvcCamera, listener: CameraListener) }
object UnavailableWebcamSource : WebcamSource {
    override fun open(id: Long, camera: UvcCamera, listener: CameraListener) = throw UnsupportedOperationException("Webcams no disponibles")
    override fun close() = Unit
}
interface UsbHostListener : CameraListener {
    fun onStatus(id: Long, message: String)
    fun onAuthenticated(id: Long, peer: VerifiedUsbPeer)
    /** Null means a version from before both sides said theirs. */
    fun onPeerVersion(id: Long, version: String?) = Unit
    fun onFrame(id: Long, frame: ProtocolFrame)
}
/** The camera of a phone, which has to identify itself and be allowed before it sends anything. */
interface UsbAccessoryHost : CameraSource {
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
/** May block while Windows answers, and throws when the cameras cannot be read. */
fun interface UvcCameraProvider { fun cameras(): List<UvcCamera> }
