package com.farolink.desktop.usb

import com.farolink.desktop.*
import com.farolink.protocol.*
import java.util.concurrent.atomic.AtomicLong

class NativeUsbHost(private val targets: UsbTargetResolver = UsbTargetResolver { TargetResolution.Found(UsbId(0x22b8, 0x2e81)) }) : UsbAccessoryHost {
    private val generation = AtomicLong()
    @Volatile private var channel: SecureChannel? = null
    @Volatile private var allowed = false
    @Volatile private var stopping = false
    override fun connect(id: Long, identity: TlsIdentity, listener: UsbHostListener) {
        close()
        stopping = false
        val attempt = generation.incrementAndGet()
        Thread({
            var local: SecureChannel? = null
            var decoder = 0L
            var videoWidth = 0
            var videoHeight = 0
            var videoFps = 0
            var rotation = 0
            var acceptingVideo = false
            var waitingForFrame: VideoConfiguration? = null
            var reason = "Desconectado."
            try {
                NativeLibraries.load()
                listener.onStatus(id, "Conecta el teléfono por USB y acepta el permiso en Android.")
                val deadline = System.nanoTime() + 300_000_000_000L
                val switchRetry = UsbSwitchRetry()
                var handle = 0L
                val accessRetry = UsbAccessRetry()
                val driverWait = UsbDriverWait()
                var reportedBusy = false
                var lastMissing = ""
                fun waitForUsbAccess(e: Exception) {
                    if (!accessRetry.shouldRetry(e.message, System.nanoTime())) throw java.io.IOException("Windows no permite acceder al teléfono. Revisa WinUSB y cierra las aplicaciones que puedan usarlo.", e)
                    if (!reportedBusy) {
                        listener.onStatus(id, "Esperando a que Windows libere el teléfono USB…")
                        reportedBusy = true
                    }
                }
                while (generation.get() == attempt && handle == 0L) {
                    handle = try { NativeUsb.open() } catch (e: java.io.IOException) {
                        if (driverWait.shouldWait(e.message, System.nanoTime())) { Thread.sleep(100); continue }
                        when {
                            accessRetry.isRetryable(e.message) -> { waitForUsbAccess(e); 0L }
                            e.message?.contains("Esperando accesorio AOA") == true -> 0L
                            else -> throw e
                        }
                    }
                    if (handle == 0L && switchRetry.ready(System.nanoTime())) {
                        when (val target = targets.resolve()) {
                            is TargetResolution.Missing -> if (target.message != lastMissing) { lastMissing = target.message; listener.onStatus(id, target.message) }
                            is TargetResolution.Found -> try { NativeUsb.negotiate(target.id.vendor, target.id.product, true) }
                            catch (e: Exception) {
                                val message = e.message.orEmpty()
                                if (accessRetry.isRetryable(message)) waitForUsbAccess(e)
                                else if (!message.contains("Teléfono seleccionado no encontrado")) throw e
                            }
                        }
                    }
                    if (System.nanoTime() > deadline) throw java.io.IOException("No se abrió AOA. Revisa el cable, el permiso Android y la asociación WinUSB del accesorio.")
                    if (handle == 0L) Thread.sleep(100)
                }
                if (generation.get() != attempt) { if (handle != 0L) NativeUsb.close(handle); return@Thread }
                local = try {
                    SecureChannel(NativeUsbTransport(handle), TlsEngines.create(identity, false, null), handshakeTimeoutMillis = 300_000)
                } catch (e: Exception) { NativeUsb.close(handle); throw e }
                synchronized(this) {
                    if (generation.get() != attempt) return@Thread
                    channel = local
                }
                val active = local
                var assembler = VideoAssembler()
                active.run({ cert -> listener.onAuthenticated(id, VerifiedUsbPeer.afterTls(cert)) }) { frame ->
                    if (generation.get() != attempt) throw java.io.IOException("Sesión sustituida")
                    when (frame.type) {
                        FrameType.VIDEO_CONFIG -> {
                            if (stopping) return@run
                            check(allowed) { "Vídeo sin autorización" }
                            val configuration = VideoConfiguration.decode(frame.payload)
                            val profile = configuration.profile
                            acceptingVideo = false
                            waitingForFrame = null
                            val accepted = try {
                                if (decoder == 0L || videoWidth != profile.width || videoHeight != profile.height || videoFps != profile.fps) {
                                    val replacement = NativeVideo.create(profile.width, profile.height, profile.fps)
                                    if (decoder != 0L) NativeVideo.destroy(decoder)
                                    decoder = replacement
                                    videoWidth = profile.width; videoHeight = profile.height; videoFps = profile.fps
                                }
                                assembler = VideoAssembler()
                                rotation = configuration.rotation
                                acceptingVideo = true
                                waitingForFrame = configuration
                                true
                            } catch (_: Exception) { false }
                            active.send(ProtocolFrame(FrameType.VIDEO_CONFIG_RESULT, VideoConfigurationResult(configuration, accepted).encode()))
                        }
                        FrameType.VIDEO_DATA -> {
                            if (stopping) return@run
                            check(allowed) { "Vídeo no autorizado" }
                            if (!acceptingVideo) return@run
                            check(decoder != 0L) { "Vídeo sin configuración" }
                            assembler.accept(frame.payload)?.let { sample ->
                                NativeVideo.decode(decoder, sample.bytes, sample.timestampUs)?.let {
                                    listener.onVideo(id, it, rotation)
                                    waitingForFrame?.let { configuration ->
                                        active.send(ProtocolFrame(FrameType.VIDEO_CONFIG_READY, configuration.encode()))
                                        waitingForFrame = null
                                    }
                                }
                            }
                        }
                        else -> listener.onFrame(id, frame)
                    }
                }
            } catch (e: Exception) { reason = e.message ?: "Fallo de USB seguro" }
            catch (_: LinkageError) { reason = "No se pudo cargar el puente nativo. Reinstala FaroLink." }
            finally {
                local?.close()
                if (decoder != 0L) NativeVideo.destroy(decoder)
                val notify = synchronized(this) {
                    if (generation.get() == attempt) { channel = null; allowed = false; true } else false
                }
                if (notify) listener.onClosed(id, reason)
            }
        }, "farolink-usb").apply { isDaemon = true; start() }
    }
    override fun send(frame: ProtocolFrame) = (channel ?: throw java.io.IOException("USB sin sesión")).send(frame)
    override fun sendAudio(frame: ProtocolFrame): Boolean = channel?.offerAudio(frame) == true
    override fun authorizeVideo(allowed: Boolean) { stopping = !allowed; this.allowed = allowed }
    @Synchronized override fun close() { generation.incrementAndGet(); stopping = true; allowed = false; channel?.close(); channel = null }
}
