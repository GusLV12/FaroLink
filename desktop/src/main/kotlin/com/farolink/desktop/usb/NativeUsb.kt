package com.farolink.desktop.usb

import com.farolink.protocol.DuplexTransport
import java.nio.file.Path
import java.nio.file.Files

object NativeLibraries {
    @Synchronized fun load() {
        if (loaded) return
        val resources = System.getProperty("compose.application.resources.dir")
        val directory = System.getProperty("farolink.native.dir")?.let(Path::of)
            ?: resources?.let { Path.of(it, "native") }
            ?: Path.of("build", "native", "Release").toAbsolutePath()
        for (name in listOf("vcruntime140.dll", "vcruntime140_1.dll", "msvcp140.dll", "libusb-1.0.dll", "farolink_usb_host.dll")) {
            val file = directory.resolve(name).toAbsolutePath()
            check(Files.isRegularFile(file)) { "Falta $name. Reinstala FaroLink o ejecuta la compilación completa." }
            System.load(file.toString())
        }
        loaded = true
    }
    private var loaded = false
}
object NativeUsb {
    external fun negotiate(vendor: Int, product: Int, start: Boolean): Int
    external fun open(): Long
    external fun read(handle: Long, buffer: ByteArray): Int
    external fun write(handle: Long, bytes: ByteArray)
    external fun close(handle: Long)
}
object NativeVideo {
    external fun create(width: Int, height: Int): Long
    external fun decode(handle: Long, bytes: ByteArray, timestampUs: Long): ByteArray?
    external fun destroy(handle: Long)
}
class NativeUsbTransport(private val handle: Long) : DuplexTransport {
    override fun read(destination: ByteArray) = NativeUsb.read(handle, destination)
    override fun write(bytes: ByteArray) = NativeUsb.write(handle, bytes)
    override fun close() = NativeUsb.close(handle)
}
