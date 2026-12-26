package com.farolink.desktop.usb

import com.farolink.protocol.DuplexTransport
import com.farolink.desktop.VirtualCameraOutput
import java.nio.file.Path
import java.nio.file.Files
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg

/** The installed COM server can also serve a development build when its binary is identical. */
internal fun compatibleCameraServer(expected: Path, registeredPath: String): Boolean = runCatching {
    val registered = Path.of(registeredPath).toAbsolutePath().normalize()
    val local = expected.toAbsolutePath().normalize()
    Files.isRegularFile(local) && Files.isRegularFile(registered) &&
        (Files.isSameFile(local, registered) || Files.mismatch(local, registered) == -1L)
}.getOrDefault(false)

object NativeLibraries {
    fun directory(): Path {
        val resources = System.getProperty("compose.application.resources.dir")
        return System.getProperty("farolink.native.dir")?.let(Path::of)
            ?: resources?.let { Path.of(it, "native") }
            ?: Path.of("build", "native", "Release").toAbsolutePath()
    }
    @Synchronized fun load() {
        if (loaded) return
        val directory = directory()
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
    external fun list(): String
    external fun accessoryStatus(): String
    external fun webcams(): String
    external fun open(): Long
    external fun read(handle: Long, buffer: ByteArray): Int
    external fun write(handle: Long, bytes: ByteArray)
    external fun close(handle: Long)
}
object NativeVideo {
    external fun create(width: Int, height: Int, fps: Int): Long
    external fun decode(handle: Long, bytes: ByteArray, timestampUs: Long): ByteArray?
    external fun destroy(handle: Long)
}
object NativeWebcam {
    external fun open(link: String): Long
    external fun read(handle: Long): ByteArray?
    external fun cancel(handle: Long)
    external fun close(handle: Long)
}
object NativeVirtualCamera {
    external fun start()
    external fun publish(pixels: ByteArray, rotation: Int)
    external fun clear()
    external fun stop()
}
class WindowsVirtualCameraOutput : VirtualCameraOutput {
    private fun registered(dll: Path): Boolean = runCatching {
        val key = "SOFTWARE\\Classes\\CLSID\\{AD92D0A1-8ED8-4EBA-9D79-442A656843F1}\\InprocServer32"
        compatibleCameraServer(dll, Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE, key, ""))
    }.getOrDefault(false)
    override fun start() {
        NativeLibraries.load()
        val directory = NativeLibraries.directory().toAbsolutePath().normalize()
        val dll = directory.resolve("VirtualCameraMediaSource.dll")
        check(Files.isRegularFile(dll)) { "Falta el componente de cámara virtual. Reinstala FaroLink." }
        check(registered(dll)) { "La cámara virtual no está registrada. Instala o repara FaroLink con el MSI." }
        NativeVirtualCamera.start()
    }
    override fun publish(rgba: ByteArray, rotation: Int) = NativeVirtualCamera.publish(rgba, rotation)
    override fun clear() = NativeVirtualCamera.clear()
    override fun close() = NativeVirtualCamera.stop()
}
class NativeUsbTransport(private val handle: Long) : DuplexTransport {
    override fun read(destination: ByteArray) = NativeUsb.read(handle, destination)
    override fun write(bytes: ByteArray) = NativeUsb.write(handle, bytes)
    override fun close() = NativeUsb.close(handle)
}
