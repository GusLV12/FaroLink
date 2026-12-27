package com.farolink.desktop.usb

/** [owner] is whoever keeps the port of ADB, which also keeps the phone. */
internal fun busyPhone(owner: PortOwner?): String = when {
    owner == null || !owner.isAdb -> "Windows no permite acceder al teléfono. Revisa WinUSB y cierra las aplicaciones que puedan usarlo."
    owner.program == null -> "Otro programa abrió ADB y puede estar usando el teléfono. Ciérralo y vuelve a conectar."
    else -> "${owner.program} abrió ADB y puede estar usando el teléfono. Cierra ese programa y vuelve a conectar."
}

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
