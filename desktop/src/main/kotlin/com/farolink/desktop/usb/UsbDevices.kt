package com.farolink.desktop.usb

data class UsbId(val vendor: Int, val product: Int) {
    override fun toString() = "%04X:%04X".format(vendor, product)
}
data class UsbDevice(val id: UsbId, val description: String, val manufacturer: String, val driver: String)

fun interface UsbScanner { fun scan(): List<UsbDevice> }

/** Lists present USB devices through Windows setup data; it never opens or claims a device. */
object NativeUsbScanner : UsbScanner {
    override fun scan(): List<UsbDevice> {
        NativeLibraries.load()
        return UsbDeviceParser.parse(NativeUsb.list())
    }
}

object UsbDeviceParser {
    fun parse(text: String): List<UsbDevice> = text.lineSequence().mapNotNull { line ->
        val fields = line.split('\t')
        if (fields.size < 5) return@mapNotNull null
        val vendor = fields[0].trim().toIntOrNull(16) ?: return@mapNotNull null
        val product = fields[1].trim().toIntOrNull(16) ?: return@mapNotNull null
        UsbDevice(UsbId(vendor, product), fields[2].trim(), fields[3].trim(), fields[4].trim())
    }.toList()
}
