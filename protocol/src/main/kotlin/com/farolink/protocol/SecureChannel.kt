package com.farolink.protocol

import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Provider
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*

/** read returns zero on timeout (at most 100ms), -1 on EOF. close cancels all I/O. */
interface DuplexTransport : Closeable {
    fun read(destination: ByteArray): Int
    fun read(destination: ByteArray, timeoutMillis: Long): Int = read(destination)
    fun write(bytes: ByteArray)
}

internal fun videoReadTimeoutMillis(lastVideoWrite: Long, now: Long): Long =
    if (lastVideoWrite != 0L && now >= lastVideoWrite && now - lastVideoWrite < 250_000_000L) 2 else 20

/** The private key can be a non-exportable Android Keystore handle. */
class TlsIdentity(val certificate: X509Certificate, private val key: PrivateKey) {
    val publicKey: ByteArray get() = certificate.publicKey.encoded
    fun keyManagers(): Array<KeyManager> = arrayOf(object : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<java.security.Principal>?) = arrayOf("farolink")
        override fun chooseClientAlias(types: Array<String>?, issuers: Array<java.security.Principal>?, socket: java.net.Socket?) = "farolink"
        override fun getServerAliases(keyType: String?, issuers: Array<java.security.Principal>?) = arrayOf("farolink")
        override fun chooseServerAlias(type: String?, issuers: Array<java.security.Principal>?, socket: java.net.Socket?) = "farolink"
        override fun chooseEngineClientAlias(types: Array<String>?, issuers: Array<java.security.Principal>?, engine: SSLEngine?) = "farolink"
        override fun chooseEngineServerAlias(type: String?, issuers: Array<java.security.Principal>?, engine: SSLEngine?) = "farolink"
        override fun getCertificateChain(alias: String?) = arrayOf(certificate)
        override fun getPrivateKey(alias: String?) = key
    })
}

object TlsEngines {
    /** On the host an unpaired certificate is only eligible for enrollment, never authorization. */
    fun create(identity: TlsIdentity, client: Boolean, expectedFingerprint: String?, provider: Provider? = null): SSLEngine {
        require(!client || expectedFingerprint != null) { "Desktop pin required" }
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = validate(chain)
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = validate(chain)
            private fun validate(chain: Array<X509Certificate>) {
                if (chain.size != 1) throw java.security.cert.CertificateException("Cadena de identidad inválida")
                val cert = chain[0]
                cert.checkValidity()
                val publicKey = cert.publicKey as? ECPublicKey ?: throw java.security.cert.CertificateException("Se requiere identidad EC")
                if (publicKey.params.curve.field.fieldSize != 256 || cert.sigAlgOID != "1.2.840.10045.4.3.2") throw java.security.cert.CertificateException("Algoritmo de identidad inválido")
                cert.verify(publicKey)
                if (expectedFingerprint != null && KeyFingerprints.sha256(publicKey.encoded) != expectedFingerprint) throw java.security.cert.CertificateException("La huella de la PC no coincide")
            }
        }
        val context = if (provider == null) SSLContext.getInstance("TLSv1.3") else SSLContext.getInstance("TLSv1.3", provider)
        context.init(identity.keyManagers(), arrayOf(trust), java.security.SecureRandom())
        return context.createSSLEngine().apply {
            useClientMode = client
            enabledProtocols = arrayOf("TLSv1.3")
            if (!client) needClientAuth = true
        }
    }
}

/** One worker owns SSLEngine. UI/camera threads enqueue bounded messages only. */
class SecureChannel(private val transport: DuplexTransport, private val engine: SSLEngine, private val handshakeTimeoutMillis: Long = 20_000, private val idleTimeoutMillis: Long = 4_800, private val onIdleTimeout: () -> Unit = {},
    private val own: PeerInfo = PeerInfo.OWN, private val greeted: () -> Boolean = { false },
    /** Receives null when the other side is too old to say its version. */
    private val onPeer: (PeerInfo?) -> Unit = {}) : Closeable {
    init { require(handshakeTimeoutMillis in 1..300_000); require(idleTimeoutMillis in 100..5_000) }
    private val controls = LinkedBlockingDeque<ProtocolFrame>(64)
    private data class VideoBatch(val frames: List<ProtocolFrame>, val sent: () -> Unit)
    private val video = LinkedBlockingQueue<VideoBatch>(2)
    private val audio = LinkedBlockingQueue<ProtocolFrame>(100)
    private val closed = AtomicBoolean(false)
    @Volatile private var finish = false
    private val encryptedIn = ByteBuffer.allocate(256 * 1024)
    private val encryptedOut = ByteBuffer.allocate(256 * 1024)
    private val plaintext = ByteBuffer.allocate(256 * 1024)
    private var frames = FrameAccumulator()
    private val incoming = ByteArray(65536)
    @Volatile private var lastRead = System.nanoTime()
    fun send(frame: ProtocolFrame) {
        check(!closed.get() && !finish) { "Sesión cerrada" }
        require(frame.payload.size <= 65536)
        if (frame.type == FrameType.VIDEO_CONFIG) video.clear()
        check(controls.offer(frame)) { "Cola de control llena" }
    }
    /** Audio is best effort: a full queue drops the block instead of delaying control messages. */
    fun offerAudio(frame: ProtocolFrame): Boolean = !closed.get() && !finish && frame.type == FrameType.AUDIO_DATA && frame.payload.size <= 65536 && audio.offer(frame)
    fun offerVideo(batch: List<ProtocolFrame>, onSent: () -> Unit = {}): Boolean = !closed.get() && !finish && video.offer(VideoBatch(batch, onSent))
    fun stop() {
        video.clear()
        audio.clear()
        controls.clear()
        controls.offerFirst(ProtocolFrame(FrameType.STOP))
        finish = true
    }
    fun run(onAuthenticated: (X509Certificate) -> Unit, onFrame: (ProtocolFrame) -> Unit) {
        var watchdog: Thread? = null
        try {
            engine.beginHandshake()
            val deadline = System.nanoTime() + handshakeTimeoutMillis * 1_000_000L
            while (engine.handshakeStatus != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
                checkLive(deadline)
                when (engine.handshakeStatus) {
                    SSLEngineResult.HandshakeStatus.NEED_TASK -> tasks()
                    SSLEngineResult.HandshakeStatus.NEED_WRAP -> wrap(ByteBuffer.allocate(0))
                    else -> { if (!unwrap { throw ProtocolViolation("Datos antes de autenticar") }) read() }
                }
            }
            if (engine.session.protocol != "TLSv1.3") throw SSLException("TLS 1.3 requerido")
            lastRead = System.nanoTime()
            watchdog = Thread({
                try {
                    while (!closed.get()) {
                        Thread.sleep(50)
                        if (!finish && System.nanoTime() - lastRead >= idleTimeoutMillis * 1_000_000L) {
                            try { onIdleTimeout() } finally { close() }
                            break
                        }
                    }
                } catch (_: InterruptedException) { }
            }, "farolink-usb-watchdog").apply { isDaemon = true; start() }
            // Both sides reach this answer from the same greeting, so each one knows what the other will send first.
            val informed = greeted()
            var peer: PeerInfo? = null
            frames = FrameAccumulator(skipUnknown = informed)
            if (informed) sendFrame(ProtocolFrame(FrameType.PEER_INFO, own.encode()))
            val receive = { frame: ProtocolFrame ->
                if (frame.type == FrameType.PEER_INFO) {
                    if (!informed || peer != null) throw ProtocolViolation("Mensaje inesperado")
                    peer = PeerInfo.decode(frame.payload).also { own.agree(it); onPeer(it) }
                } else {
                    if (informed && peer == null) throw ProtocolViolation("El otro equipo no informó su versión de FaroLink.")
                    if (frame.type != FrameType.HEARTBEAT) onFrame(frame)
                }
            }
            onAuthenticated(engine.session.peerCertificates.single() as X509Certificate)
            if (!informed) onPeer(null)
            var heartbeat = System.nanoTime()
            var lastVideoWrite = 0L
            var batch: Iterator<ProtocolFrame>? = null
            var batchSent: (() -> Unit)? = null
            while (!closed.get()) {
                checkLive(Long.MAX_VALUE)
                tasks()
                if (engine.handshakeStatus == SSLEngineResult.HandshakeStatus.NEED_WRAP) wrap(ByteBuffer.allocate(0))
                val control = controls.poll()
                if (control != null) {
                    if (control.type == FrameType.VIDEO_CONFIG) { batch = null; batchSent = null }
                    sendFrame(control)
                }
                if (finish && controls.isEmpty()) break
                if (!finish) repeat(3) { audio.poll()?.let(::sendFrame) }
                if (!finish) {
                    if (batch?.hasNext() != true) {
                        val next = video.poll()
                        batch = next?.frames?.iterator(); batchSent = next?.sent
                    }
                    repeat(4) {
                        if (!finish && controls.isEmpty() && batch?.hasNext() == true) {
                            sendFrame(batch!!.next())
                            lastVideoWrite = System.nanoTime()
                            if (batch?.hasNext() == false) { batchSent?.invoke(); batchSent = null }
                        }
                    }
                }
                if (System.nanoTime() - heartbeat >= 1_000_000_000L) {
                    sendFrame(ProtocolFrame(FrameType.HEARTBEAT)); heartbeat = System.nanoTime()
                }
                while (unwrap(receive)) { }
                read(videoReadTimeoutMillis(lastVideoWrite, System.nanoTime()))
                if (System.nanoTime() - lastRead > 5_000_000_000L) throw IOException("Se perdió la respuesta USB")
            }
        } finally { watchdog?.interrupt(); close() }
    }
    private fun checkLive(deadline: Long) {
        if (closed.get() || Thread.currentThread().isInterrupted) throw IOException("Sesión cancelada")
        if (System.nanoTime() > deadline) throw IOException("Tiempo de autenticación agotado")
    }
    private fun tasks() { while (true) (engine.delegatedTask ?: break).run() }
    private fun sendFrame(frame: ProtocolFrame) {
        val buffer = ByteBuffer.allocate(6 + frame.payload.size)
        buffer.put(PROTOCOL_VERSION).put(frame.type.code).putInt(frame.payload.size).put(frame.payload).flip()
        while (buffer.hasRemaining()) wrap(buffer)
    }
    private fun wrap(buffer: ByteBuffer) {
        encryptedOut.clear()
        val result = engine.wrap(buffer, encryptedOut)
        if (result.status != SSLEngineResult.Status.OK) throw SSLException("No se pudo cifrar la sesión")
        encryptedOut.flip()
        if (encryptedOut.hasRemaining()) transport.write(ByteArray(encryptedOut.remaining()).also { encryptedOut.get(it) })
        tasks()
    }
    private fun read(timeoutMillis: Long = 20) {
        val n = transport.read(incoming, timeoutMillis)
        if (n < 0) throw IOException("USB desconectado")
        if (n > 0) {
            if (n > encryptedIn.remaining()) throw ProtocolViolation("Cola TLS excedida")
            encryptedIn.put(incoming, 0, n)
        }
    }
    private fun unwrap(onFrame: (ProtocolFrame) -> Unit): Boolean {
        if (encryptedIn.position() == 0) return false
        encryptedIn.flip(); plaintext.clear()
        val result = engine.unwrap(encryptedIn, plaintext)
        encryptedIn.compact()
        tasks()
        when (result.status) {
            SSLEngineResult.Status.CLOSED -> throw IOException("TLS cerrado")
            SSLEngineResult.Status.BUFFER_OVERFLOW -> throw ProtocolViolation("Bloque TLS excesivo")
            else -> Unit
        }
        if (result.bytesConsumed() > 0 && result.status == SSLEngineResult.Status.OK) lastRead = System.nanoTime()
        plaintext.flip()
        frames.accept(plaintext, onFrame)
        return result.bytesConsumed() > 0 || result.bytesProduced() > 0
    }
    override fun close() {
        if (closed.compareAndSet(false, true)) { video.clear(); audio.clear(); controls.clear(); transport.close() }
    }
}

/** With [skipUnknown] a message from a later version is ignored; otherwise it ends the session. */
internal class FrameAccumulator(private val skipUnknown: Boolean = false) {
    private val buffer = ByteBuffer.allocate(256 * 1024)
    fun accept(bytes: ByteBuffer, receive: (ProtocolFrame) -> Unit) {
        if (bytes.remaining() > buffer.remaining()) throw ProtocolViolation("Acumulador excedido")
        buffer.put(bytes); buffer.flip()
        while (buffer.remaining() >= 6) {
            buffer.mark()
            if (buffer.get() != PROTOCOL_VERSION) throw ProtocolViolation("Versión incompatible. Actualiza FaroLink en Android y Desktop.")
            val type = FrameType.from(buffer.get())
            if (type == null && !skipUnknown) throw ProtocolViolation("Mensaje no admitido")
            val size = buffer.int
            if (size !in 0..65536) throw ProtocolViolation("Longitud inválida")
            if (buffer.remaining() < size) { buffer.reset(); break }
            val payload = ByteArray(size).also { buffer.get(it) }
            if (type != null) receive(ProtocolFrame(type, payload))
        }
        buffer.compact()
    }
}
