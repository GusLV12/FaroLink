package com.farolink.desktop

/** User-facing guidance for Win32 errors emitted by the native USB transport. */
internal fun usbErrorMessage(reason: String): String {
    val match = Regex("^(Lectura|Escritura) USB falló: error ([0-9]+)$").matchEntire(reason) ?: return reason
    val action = if (match.groupValues[1] == "Lectura") "recibir" else "enviar"
    return when (match.groupValues[2]) {
        "31" -> "Se interrumpió la comunicación USB al $action datos (Windows, error 31). Revisa el cable y el teléfono; después pulsa Restablecer conexión y vuelve a conectar."
        "1167" -> "Windows indica que el dispositivo USB ya no está conectado (error 1167). Revisa el cable y vuelve a conectar el teléfono."
        "121" -> "La comunicación USB agotó el tiempo de espera al $action datos (Windows, error 121). Revisa el cable y vuelve a conectar."
        else -> reason
    }
}
