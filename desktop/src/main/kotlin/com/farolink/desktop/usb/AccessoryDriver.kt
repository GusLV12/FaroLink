package com.farolink.desktop.usb

/** Windows driver data of one accessory function. It never includes the instance ID, which may hold a serial number. */
data class AccessoryFunction(val service: String, val problem: Int, val restartPending: Boolean, val inf: String, val provider: String, val identifiers: Int)

fun interface AccessoryInspector { fun inspect(): List<AccessoryFunction> }

object NativeAccessoryInspector : AccessoryInspector {
    override fun inspect(): List<AccessoryFunction> {
        NativeLibraries.load()
        return AccessoryDriver.parse(NativeUsb.accessoryStatus())
    }
}

enum class AccessoryDriverState { UNREADABLE, NOT_FOUND, AMBIGUOUS, RESTART_PENDING, NO_DRIVER, OTHER_DRIVER, DEVICE_ERROR, NO_IDENTIFIER, SHARED, READY }

/** Read-only diagnosis of the accessory driver. It proposes no automatic repair. */
object AccessoryDriver {
    private const val NO_DRIVER_PROBLEM = 28

    fun parse(text: String): List<AccessoryFunction> = text.lineSequence().filter(String::isNotBlank).map { line ->
        val fields = line.split('\t')
        require(fields.size == 6) { "Estado del accesorio no válido" }
        AccessoryFunction(fields[0].trim(), fields[1].toInt(), fields[2] == "1", fields[3].trim(), fields[4].trim(), fields[5].trim().toInt())
    }.toList()

    fun classify(functions: List<AccessoryFunction>?): AccessoryDriverState {
        if (functions == null) return AccessoryDriverState.UNREADABLE
        if (functions.size > 1) return AccessoryDriverState.AMBIGUOUS
        val function = functions.firstOrNull() ?: return AccessoryDriverState.NOT_FOUND
        return when {
            function.restartPending -> AccessoryDriverState.RESTART_PENDING
            function.problem == NO_DRIVER_PROBLEM || function.service.isBlank() -> AccessoryDriverState.NO_DRIVER
            !function.service.equals("WinUSB", ignoreCase = true) -> AccessoryDriverState.OTHER_DRIVER
            function.problem != 0 -> AccessoryDriverState.DEVICE_ERROR
            function.identifiers == 0 -> AccessoryDriverState.NO_IDENTIFIER
            function.inf.equals("winusb.inf", ignoreCase = true) -> AccessoryDriverState.READY
            else -> AccessoryDriverState.SHARED
        }
    }

    fun check(functions: List<AccessoryFunction>?): ConnectionCheck {
        val function = functions?.firstOrNull()
        val origin = function?.let { listOf(it.provider, it.inf).filter(String::isNotBlank).joinToString(", ") }.orEmpty().ifBlank { "origen desconocido" }
        val (status, advice) = when (classify(functions)) {
            AccessoryDriverState.UNREADABLE -> CheckStatus.WARNING to "No se pudo leer el controlador del accesorio. Pulsa Actualizar para volver a intentarlo."
            AccessoryDriverState.NOT_FOUND -> CheckStatus.WARNING to "Windows aún no muestra la función de accesorio que usa FaroLink. Espera unos segundos y pulsa Actualizar; si continúa, vuelve a conectar el cable."
            AccessoryDriverState.AMBIGUOUS -> CheckStatus.PROBLEM to "Hay más de un accesorio conectado. Deja un solo teléfono y pulsa Actualizar."
            AccessoryDriverState.RESTART_PENDING -> CheckStatus.WARNING to "Windows tiene un cambio de controlador pendiente. Vuelve a conectar el cable y, si continúa, reinicia la PC."
            AccessoryDriverState.NO_DRIVER -> CheckStatus.PROBLEM to "Windows no tiene un controlador para el accesorio. Hay que asociarle WinUSB; consulta la guía de instalación."
            AccessoryDriverState.OTHER_DRIVER -> CheckStatus.PROBLEM to "Windows gestiona el accesorio con ${function?.service} ($origin), que FaroLink no puede usar. No lo quites sin comprobar qué programa lo necesita."
            AccessoryDriverState.DEVICE_ERROR -> CheckStatus.PROBLEM to "Windows informa el error ${function?.problem} en el accesorio. Vuelve a conectar el cable y pulsa Actualizar."
            AccessoryDriverState.NO_IDENTIFIER -> CheckStatus.PROBLEM to "El accesorio usa WinUSB, pero le falta el identificador con el que FaroLink lo abre. Consulta la guía de instalación."
            AccessoryDriverState.SHARED -> CheckStatus.OK to "WinUSB está listo mediante un controlador de otro programa ($origin). Si lo desinstalas, FaroLink puede dejar de conectar."
            AccessoryDriverState.READY -> CheckStatus.OK to "WinUSB está listo para el accesorio."
        }
        return ConnectionCheck("Controlador de Windows", status, advice)
    }
}
