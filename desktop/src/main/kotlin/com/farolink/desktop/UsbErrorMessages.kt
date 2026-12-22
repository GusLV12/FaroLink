package com.farolink.desktop

/** User-facing guidance for Win32 errors emitted by the native USB transport. */
internal fun usbErrorMessage(reason: String): String {
    val match = Regex("^(Lectura|Escritura) USB falló: error ([0-9]+)$").matchEntire(reason) ?: return reason
    val action = if (match.groupValues[1] == "Lectura") "recibir" else "enviar"
    // Plugging the cable back in does not resume the session, so name the buttons on both devices.
    val resume = "Conecta el cable, pulsa Restablecer conexión y después Reconectar teléfono vinculado; en Android pulsa Reconectar con PC vinculada."
    return when (match.groupValues[2]) {
        "31" -> "Se interrumpió la comunicación USB al $action datos (Windows, error 31). $resume"
        "433", "1167" -> "Windows indica que el dispositivo USB ya no está conectado (error ${match.groupValues[2]}). $resume"
        "121" -> "La comunicación USB agotó el tiempo de espera al $action datos (Windows, error 121). $resume"
        else -> reason
    }
}
