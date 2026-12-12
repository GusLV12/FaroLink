package com.farolink.desktop.usb

enum class SupportLevel { VERIFIED, UNTESTED }

/**
 * Hints about a manufacturer. A vendor missing here is still selectable by hand.
 * [auto] is false for makers whose PC peripherals share the ID, so they are never chosen automatically.
 */
data class VendorProfile(val vendor: Int, val name: String, val level: SupportLevel, val note: String, val auto: Boolean = true)

object CompatibilityProfiles {
    private const val UNTESTED = "Sin probar con FaroLink; la compatibilidad se valida por dispositivo."
    val vendors: List<VendorProfile> = listOf(
        VendorProfile(0x22b8, "Motorola", SupportLevel.VERIFIED, "Motorola One Fusion con Android 11: AOA versión 2, transmisión, zoom y grabación comprobados."),
        VendorProfile(0x04e8, "Samsung", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x22d9, "Oppo", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x18d1, "Google", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x2717, "Xiaomi", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x12d1, "Huawei", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x2a70, "OnePlus", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x2d95, "Vivo", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x1004, "LG", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x0fce, "Sony", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x0bb4, "HTC", SupportLevel.UNTESTED, UNTESTED),
        VendorProfile(0x0b05, "Asus", SupportLevel.UNTESTED, UNTESTED, auto = false),
        VendorProfile(0x17ef, "Lenovo", SupportLevel.UNTESTED, UNTESTED, auto = false),
        VendorProfile(0x19d2, "ZTE", SupportLevel.UNTESTED, UNTESTED),
    )
    fun vendor(id: Int): VendorProfile? = vendors.firstOrNull { it.vendor == id }
    /** Android accessory function IDs, whatever the phone maker is. */
    fun isAccessory(id: UsbId) = id.vendor == 0x18d1 && id.product in 0x2d00..0x2d05
    fun isPhoneCandidate(device: UsbDevice) = isAccessory(device.id) || vendor(device.id.vendor)?.auto == true
    fun label(device: UsbDevice): String =
        if (isAccessory(device.id)) "Teléfono en modo accesorio" else vendor(device.id.vendor)?.name ?: device.manufacturer.ifBlank { "Dispositivo USB" }
}
