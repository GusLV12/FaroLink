package com.farolink.desktop.usb

/**
 * After the phone switches to accessory mode, Windows lists it slightly before its WinUSB interface is ready.
 * Waits briefly for that interface; a driver that is really missing is still reported when the limit ends.
 */
internal class UsbDriverWait(private val limitNanos: Long = 8_000_000_000L) {
    private var firstFailure: Long? = null

    fun shouldWait(message: String?, now: Long): Boolean {
        if (message?.startsWith("Accesorio AOA detectado, pero falta WinUSB") != true) { firstFailure = null; return false }
        val start = firstFailure ?: now.also { firstFailure = it }
        return now - start < limitNanos
    }
}
