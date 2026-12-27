package com.farolink.app.usb

import android.app.PendingIntent
import android.content.*
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.farolink.protocol.*
import org.conscrypt.Conscrypt
import java.util.concurrent.atomic.AtomicLong

/** After a session the phone stays in accessory mode, so it can open USB long before the user reconnects on the PC. */
private const val PC_WAIT_MS = 60_000L

class AndroidConnection(private val context: Context) : AutoCloseable {
    private val manager = context.getSystemService(UsbManager::class.java)
    private val generation = AtomicLong()
    @Volatile private var channel: SecureChannel? = null
    private var pendingClose: SecureChannel? = null
    @Volatile private var denied = false
    private val closer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { Thread(it, "farolink-usb-close").apply { isDaemon = true } }
    private val action = "com.farolink.app.USB_PERMISSION"
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == action && intent.getLongExtra("attempt", -1) == generation.get()) denied = !intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            if (intent.action == UsbManager.ACTION_USB_ACCESSORY_DETACHED) channel?.close()
        }
    }
    init {
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action).apply { addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED) }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    @Synchronized fun connect(pin: String, ticket: PairingTicket?, name: String, status: (String) -> Unit, authenticated: (ByteArray) -> Unit, frame: (ProtocolFrame) -> Unit, lost: (String) -> Unit, peer: (PeerInfo?) -> Unit) {
        cancel(); denied = false
        val attempt = generation.incrementAndGet()
        Thread({
            var local: SecureChannel? = null
            var reason = "Desconectado."
            try {
                val identity = AndroidIdentity.load()
                val deadline = System.nanoTime() + PC_WAIT_MS * 1_000_000
                var requested = false
                while (generation.get() == attempt) {
                    if (denied) error("Permiso USB rechazado. Vuelve a conectar para intentarlo otra vez.")
                    if (System.nanoTime() > deadline) error("No llegó el accesorio FaroLink. Abre Desktop y revisa USB.")
                    val accessory = manager.accessoryList?.singleOrNull { it.manufacturer == "FaroLink" && it.model == "FaroLink" }
                    if (accessory == null) { status("QR confirmado. Esperando FaroLink por USB."); Thread.sleep(150); continue }
                    if (!manager.hasPermission(accessory)) {
                        if (!requested) {
                            requested = true
                            val pending = PendingIntent.getBroadcast(context, attempt.toInt(), Intent(action).setPackage(context.packageName).putExtra("attempt", attempt), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                            manager.requestPermission(accessory, pending)
                            status("Acepta el permiso USB de Android.")
                        }
                        Thread.sleep(100); continue
                    }
                    val descriptor = manager.openAccessory(accessory) ?: error("No se pudo abrir el accesorio USB")
                    val engine = TlsEngines.create(identity, true, pin, Conscrypt.newProvider())
                    Conscrypt.setApplicationProtocols(engine, arrayOf(VersionGreeting.NAME))
                    local = SecureChannel(AndroidAccessoryTransport(descriptor), engine, handshakeTimeoutMillis = PC_WAIT_MS, greeted = { Conscrypt.getApplicationProtocol(engine) == VersionGreeting.NAME }, onIdleTimeout = {
                        if (generation.compareAndSet(attempt, attempt + 1)) {
                            channel = null
                            lost("Se perdió la respuesta USB. Cámara detenida.")
                        }
                    }, onPeer = { if (generation.get() == attempt) peer(it) })
                    val active = local
                    synchronized(this) { if (generation.get() == attempt) channel = active else active.close() }
                    if (generation.get() != attempt) break
                    local.run({ cert ->
                        if (generation.get() != attempt) throw java.io.IOException("Sesión cancelada")
                        authenticated(cert.publicKey.encoded)
                        status("PC autenticada. Esperando aprobación en Windows.")
                        local.send(ProtocolFrame(FrameType.HELLO, SessionMessages.hello(name, ticket)))
                    }) { if (generation.get() == attempt) frame(it) }
                    break
                }
            } catch (e: Exception) { reason = e.message ?: "Error de conexión segura" }
            finally {
                local?.close()
                val notify = synchronized(this) { if (generation.get() == attempt) { channel = null; true } else false }
                if (notify) lost(reason)
            }
        }, "farolink-usb").apply { isDaemon = true; start() }
    }
    fun send(frame: ProtocolFrame) = (channel ?: error("Sesión USB no disponible")).send(frame)
    fun offerVideo(sample: VideoSample, onSent: () -> Unit = {}) = channel?.offerVideo(VideoFragments.split(sample), onSent) == true
    @Synchronized fun stop() {
        generation.incrementAndGet()
        val active = channel
        channel = null
        active?.stop()
        if (active != null) {
            pendingClose?.close()
            pendingClose = active
            closer.schedule({ synchronized(this) { active.close(); if (pendingClose === active) pendingClose = null } }, 150, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }
    @Synchronized fun cancel() { generation.incrementAndGet(); pendingClose?.close(); pendingClose = null; channel?.close(); channel = null }
    override fun close() { cancel(); closer.shutdown(); context.unregisterReceiver(receiver) }
}
