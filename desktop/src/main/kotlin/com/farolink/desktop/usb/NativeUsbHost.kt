package com.farolink.desktop.usb

import com.farolink.desktop.*
import com.farolink.protocol.*
import java.util.concurrent.atomic.AtomicLong

class NativeUsbHost : UsbAccessoryHost {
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
            var rotation = 0
            var reason = "Desconectado."
            try {
                NativeLibraries.load()
                listener.onStatus(id, "Conecta el Motorola por USB y acepta el permiso en Android.")
                val deadline = System.nanoTime() + 300_000_000_000L
                var switched = false
                var handle = 0L
                while (generation.get() == attempt && handle == 0L) {
                    handle = try { NativeUsb.open() } catch (e: java.io.IOException) {
                        if (e.message?.contains("LIBUSB_ERROR_ACCESS") == true) {
                            throw java.io.IOException("Windows no permite abrir el accesorio AOA. Revisa su controlador WinUSB y que otra aplicación no lo esté usando.", e)
                        }
                        if (e.message?.contains("Esperando accesorio AOA") == true) 0L else throw e
                    }
                    if (handle == 0L && !switched) {
                        try { NativeUsb.negotiate(0x22b8, 0x2e81, true); switched = true }
                        catch (e: Exception) {
                            if (e.message?.contains("ACCESS") == true) throw java.io.IOException("USB ocupado. Cierra la depuración de Android Studio/ADB y vuelve a conectar.")
                        }
                    }
                    if (System.nanoTime() > deadline) throw java.io.IOException("No se abrió AOA. Revisa el cable, el permiso Android y la asociación WinUSB del accesorio.")
                    if (handle == 0L) Thread.sleep(100)
                }
                if (generation.get() != attempt) { if (handle != 0L) NativeUsb.close(handle); return@Thread }
                local = SecureChannel(NativeUsbTransport(handle), TlsEngines.create(identity, false, null), handshakeTimeoutMillis = 300_000)
                channel = local
                var assembler = VideoAssembler()
                local.run({ cert -> listener.onAuthenticated(id, VerifiedUsbPeer.afterTls(cert)) }) { frame ->
                    if (generation.get() != attempt) throw java.io.IOException("Sesión sustituida")
                    when (frame.type) {
                        FrameType.VIDEO_CONFIG -> {
                            if (stopping) return@run
                            check(allowed) { "Vídeo sin autorización" }
                            val dimensions = SessionMessages.decode(frame.payload) { Triple(readInt(), readInt(), readInt()) }
                            check(dimensions.third in listOf(0, 90, 180, 270)) { "Orientación inválida" }
                            rotation = dimensions.third
                            if (decoder == 0L || videoWidth != dimensions.first || videoHeight != dimensions.second) {
                                assembler = VideoAssembler()
                                if (decoder != 0L) NativeVideo.destroy(decoder)
                                decoder = NativeVideo.create(dimensions.first, dimensions.second)
                                videoWidth = dimensions.first
                                videoHeight = dimensions.second
                            }
                        }
                        FrameType.VIDEO_DATA -> {
                            if (stopping) return@run
                            check(allowed && decoder != 0L) { "Vídeo no autorizado o sin configuración" }
                            assembler.accept(frame.payload)?.let { sample ->
                                NativeVideo.decode(decoder, sample.bytes, sample.timestampUs)?.let { listener.onVideo(id, it, rotation) }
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
                if (generation.get() == attempt) { channel = null; allowed = false; listener.onClosed(id, reason) }
            }
        }, "farolink-usb").apply { isDaemon = true; start() }
    }
    override fun send(frame: ProtocolFrame) = (channel ?: throw java.io.IOException("USB sin sesión")).send(frame)
    override fun authorizeVideo(allowed: Boolean) { stopping = !allowed; this.allowed = allowed }
    override fun close() { generation.incrementAndGet(); stopping = true; allowed = false; channel?.close(); channel = null }
}
