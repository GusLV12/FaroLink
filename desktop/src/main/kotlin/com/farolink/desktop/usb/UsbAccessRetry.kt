package com.farolink.desktop.usb

/** Allows a previous USB handle time to close without masking persistent driver errors. */
internal class UsbAccessRetry(private val limitNanos: Long = 10_000_000_000L) {
    private var firstFailure: Long? = null

    fun isRetryable(message: String?): Boolean {
        if (message == null) return false
        if (message.contains("LIBUSB_ERROR_ACCESS") || message.contains("LIBUSB_ERROR_BUSY")) return true
        return Regex("^No se pudo (abrir WinUSB AOA|iniciar WinUSB AOA): error (5|32)$").matches(message)
    }

    fun shouldRetry(message: String?, now: Long): Boolean {
        if (!isRetryable(message)) return false
        val start = firstFailure ?: now.also { firstFailure = it }
        return now >= start && now - start < limitNanos
    }
}
