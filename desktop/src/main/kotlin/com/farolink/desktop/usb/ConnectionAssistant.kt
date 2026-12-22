package com.farolink.desktop.usb

import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executor
import java.util.concurrent.Executors

enum class CheckStatus { OK, INFO, WARNING, PROBLEM }
data class ConnectionCheck(val title: String, val status: CheckStatus, val advice: String)

sealed interface AoaResult {
    data object NotChecked : AoaResult
    data object Checking : AoaResult
    data class Supported(val version: Int) : AoaResult
    data class Failed(val message: String) : AoaResult
}

data class AssistantState(
    val devices: List<UsbDevice> = emptyList(),
    val selected: UsbId? = null,
    val adbRunning: Boolean = false,
    val adbOwner: PortOwner? = null,
    /** Accessory functions seen by Windows; null when they could not be read. */
    val accessory: List<AccessoryFunction>? = emptyList(),
    val aoa: AoaResult = AoaResult.NotChecked,
    val checks: List<ConnectionCheck> = emptyList(),
    val busy: Boolean = false,
    val notice: String = "",
)

sealed interface TargetResolution {
    data class Found(val id: UsbId) : TargetResolution
    data class Missing(val message: String) : TargetResolution
}
fun interface UsbTargetResolver { fun resolve(): TargetResolution }

interface AdbMonitor {
    fun serverRunning(): Boolean
    /** Asks the local ADB server to stop. Returns false if it cannot be verified or stopped. */
    fun closeServer(): Boolean
    /** Best-effort identification of the process that holds the port; null when it is unknown. */
    fun owner(): PortOwner? = null
}

class LocalAdbMonitor(private val port: Int = 5037) : AdbMonitor {
    override fun serverRunning() = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200); true } }.getOrDefault(false)
    override fun owner() = WindowsPortOwners.find(port)
    override fun closeServer(): Boolean {
        return runCatching {
            fun request(command: String, readVersion: Boolean): Boolean = Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 500)
                socket.soTimeout = 1000
                val payload = command.toByteArray(Charsets.US_ASCII)
                socket.getOutputStream().write("%04x".format(payload.size).toByteArray(Charsets.US_ASCII) + payload)
                if (!readVersion) return@use true
                val response = socket.getInputStream().readNBytes(12).toString(Charsets.US_ASCII)
                response.matches(Regex("OKAY0004[0-9a-fA-F]{4}"))
            }
            if (!request("host:version", true)) return false
            request("host:kill", false)
            repeat(10) { if (!serverRunning()) return true; Thread.sleep(100) }
            false
        }.getOrDefault(false)
    }
}

object ConnectionDiagnosis {
    fun evaluate(devices: List<UsbDevice>, selected: UsbId?, adbRunning: Boolean, aoa: AoaResult, adbOwner: PortOwner? = null, accessory: List<AccessoryFunction>? = emptyList()): List<ConnectionCheck> {
        val candidates = devices.filter(CompatibilityProfiles::isPhoneCandidate)
        val device = devices.firstOrNull { it.id == selected }
        val checks = mutableListOf<ConnectionCheck>()
        checks += when {
            device != null -> {
                val profile = CompatibilityProfiles.vendor(device.id.vendor)
                val note = profile?.note ?: "Fabricante sin perfil: se intentará el modo accesorio estándar de Android."
                ConnectionCheck("Dispositivo elegido", CheckStatus.OK, "${CompatibilityProfiles.label(device)} (${device.id}). $note")
            }
            candidates.isEmpty() -> ConnectionCheck("Dispositivo elegido", CheckStatus.PROBLEM,
                "No se detecta un teléfono Android. Usa un cable de datos, no solo de carga, desbloquea el teléfono y acepta el aviso USB. Si es otra marca o una cámara, elígela en la lista.")
            else -> ConnectionCheck("Dispositivo elegido", CheckStatus.WARNING, "Hay ${candidates.size} posibles teléfonos. Elige cuál usar.")
        }
        if (device != null) {
            checks += when {
                CompatibilityProfiles.isAccessory(device.id) -> AccessoryDriver.check(accessory)
                // Windows owns the phone as a file-transfer device, so libusb cannot ask it to switch modes.
                CompatibilityProfiles.isPhoneCandidate(device) && device.driver.equals("WUDFWpdMtp", ignoreCase = true) -> ConnectionCheck("Controlador de Windows", CheckStatus.WARNING,
                    "Windows usa el teléfono solo para transferir archivos (${device.driver}) y FaroLink no puede iniciar la conexión. Activa la depuración USB en las opciones de desarrollador del teléfono y pulsa Actualizar.")
                device.driver.isBlank() -> ConnectionCheck("Controlador de Windows", CheckStatus.INFO, "Windows no informa el controlador de este dispositivo.")
                else -> ConnectionCheck("Controlador de Windows", CheckStatus.INFO, "Windows lo gestiona con ${device.driver}.")
            }
            checks += when {
                CompatibilityProfiles.isAccessory(device.id) -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.INFO, "Se detectó un accesorio AOA. La conexión debe comprobarse al iniciar la sesión.")
                aoa is AoaResult.NotChecked -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.INFO, "Pulsa Comprobar teléfono para consultar si admite AOA.")
                aoa is AoaResult.Checking -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.INFO, "Comprobando…")
                aoa is AoaResult.Supported -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.OK, "El teléfono admite AOA versión ${aoa.version}.")
                aoa is AoaResult.Failed -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.PROBLEM, adviceFor(aoa.message, adbRunning))
                else -> error("unreachable")
            }
        }
        checks += if (adbRunning) ConnectionCheck("Puerto ADB", CheckStatus.WARNING,
            ownerAdvice(adbOwner))
        else ConnectionCheck("Puerto ADB", CheckStatus.OK, "El puerto local 5037 está libre.")
        return checks
    }
    fun ownerAdvice(owner: PortOwner?): String {
        if (owner == null) return "El puerto local 5037 está ocupado; podría ser ADB y bloquear el USB. Cerrarlo puede detener la depuración en otras aplicaciones."
        val program = owner.program?.let { " ($it)" }.orEmpty()
        if (!owner.isAdb) return "El puerto local 5037 lo usa ${owner.processName}$program, que no parece ser ADB. Si el teléfono no conecta, cierra ese programa."
        return when (owner.scope) {
            OwnerScope.SERVICE -> "ADB está abierto por un servicio de Windows$program y podría bloquear el USB. Al cerrarlo, el servicio puede volver a abrirlo; si ocurre, desactiva la conexión USB en ese programa o detén su servicio mientras usas FaroLink."
            OwnerScope.OTHER_SESSION -> "ADB está abierto en la sesión de otro usuario de Windows$program y podría bloquear el USB. Cerrarlo puede interrumpir su trabajo; pide que lo cierre o cierra esa sesión."
            OwnerScope.THIS_SESSION -> "ADB está abierto en tu sesión$program y podría bloquear el USB. Cerrarlo puede detener la depuración en otras aplicaciones."
            OwnerScope.UNKNOWN -> "ADB está abierto$program y podría bloquear el USB. Cerrarlo puede detener la depuración en otras aplicaciones."
        }
    }
    fun adviceFor(message: String, adbRunning: Boolean): String = when {
        message.contains("LIBUSB_ERROR_ACCESS") || message.contains("Acceso USB") ->
            if (adbRunning) "Windows no deja abrir el teléfono. ADB podría estar usando el USB; ciérralo y vuelve a comprobar el controlador."
            else "Windows no deja abrir el teléfono. Comprueba el controlador (WinUSB) y que ninguna otra aplicación lo use."
        message.contains("Versión AOA") || message.contains("Consulta AOA") ->
            "El teléfono no responde al modo accesorio. Puede no admitirlo, o el USB está en modo solo carga."
        message.contains("no encontrado") -> "El teléfono dejó de estar conectado. Revisa el cable y vuelve a intentarlo."
        else -> message
    }
}

class ConnectionAssistant(
    private val scanner: UsbScanner,
    private val adb: AdbMonitor,
    private val probe: (UsbId) -> Int = { NativeUsb.negotiate(it.vendor, it.product, false) },
    private val executor: Executor = Executors.newSingleThreadExecutor { Thread(it, "farolink-usb-assistant").apply { isDaemon = true } },
    private val accessory: AccessoryInspector = AccessoryInspector { emptyList() },
) : UsbTargetResolver {
    @Volatile private var current = AssistantState()
    private var selectionRevision = 0L
    fun state() = current

    @Synchronized private fun update(change: (AssistantState) -> AssistantState) {
        val next = change(current)
        current = next.copy(checks = ConnectionDiagnosis.evaluate(next.devices, next.selected, next.adbRunning, next.aoa, next.adbOwner, next.accessory))
    }

    private fun ownerIf(running: Boolean) = if (running) runCatching { adb.owner() }.getOrNull() else null

    private fun readAccessory(devices: List<UsbDevice>) =
        if (devices.any { CompatibilityProfiles.isAccessory(it.id) }) runCatching { accessory.inspect() }.getOrNull() else emptyList()

    fun refresh() = executor.execute {
        update { it.copy(busy = true) }
        try {
            val devices = scanner.scan()
            val functions = readAccessory(devices)
            val running = adb.serverRunning()
            val owner = ownerIf(running)
            update { old ->
                val candidates = devices.filter(CompatibilityProfiles::isPhoneCandidate)
                val keep = old.selected?.takeIf { id -> devices.count { it.id == id } == 1 }
                val selected = keep ?: candidates.singleOrNull()?.id
                if (selected != old.selected) selectionRevision++
                old.copy(devices = devices, accessory = functions, adbRunning = running, adbOwner = owner, selected = selected, busy = false, notice = "",
                    aoa = if (selected == old.selected) old.aoa else AoaResult.NotChecked)
            }
        } catch (e: Exception) {
            update { it.copy(busy = false, notice = "No se pudo leer la lista USB: ${e.message}") }
        }
    }

    @Synchronized fun select(id: UsbId?) {
        selectionRevision++
        update { it.copy(selected = id, aoa = AoaResult.NotChecked) }
    }

    fun probeSelected() = executor.execute {
        val (id, revision) = synchronized(this) {
            val id = current.selected ?: return@execute
            val revision = selectionRevision
            update { it.copy(aoa = AoaResult.Checking, busy = true) }
            id to revision
        }
        val result = try { AoaResult.Supported(probe(id)) } catch (e: Exception) { AoaResult.Failed(e.message.orEmpty()) }
        val running = adb.serverRunning()
        val owner = ownerIf(running)
        update { it.copy(aoa = if (it.selected == id && selectionRevision == revision) result else it.aoa, adbRunning = running, adbOwner = owner, busy = false) }
    }

    fun closeAdb() = executor.execute {
        update { it.copy(busy = true) }
        val closed = runCatching { adb.closeServer() }.getOrDefault(false)
        val running = runCatching { adb.serverRunning() }.getOrDefault(true)
        val owner = ownerIf(running)
        update { it.copy(adbRunning = running, adbOwner = owner, busy = false,
            notice = if (!running) "Servidor ADB cerrado." else if (closed) "El puerto ADB sigue ocupado; revisa la aplicación que lo utiliza." else "No se pudo cerrar el servidor ADB; ciérralo desde su aplicación y vuelve a comprobar.") }
    }

    /** Refreshes detection and, on explicit request, attempts to stop a local ADB server. */
    fun recover() = executor.execute {
        update { it.copy(busy = true, notice = "Restableciendo la conexión…") }
        val wasRunning = runCatching { adb.serverRunning() }.getOrDefault(true)
        if (wasRunning) runCatching { adb.closeServer() }
        val running = runCatching { adb.serverRunning() }.getOrDefault(true)
        val owner = ownerIf(running)
        try {
            val devices = scanner.scan()
            val functions = readAccessory(devices)
            update { old ->
                val keep = old.selected?.takeIf { id -> devices.count { it.id == id } == 1 }
                val selected = keep ?: devices.filter(CompatibilityProfiles::isPhoneCandidate).singleOrNull()?.id
                if (selected != old.selected) selectionRevision++
                old.copy(devices = devices, accessory = functions, selected = selected, adbRunning = running, adbOwner = owner, aoa = AoaResult.NotChecked, busy = false,
                    notice = when {
                        running -> "No se pudo liberar el puerto ADB. Cierra la aplicación que lo usa y vuelve a intentarlo."
                        wasRunning -> "Detección actualizada y servidor ADB cerrado."
                        else -> "Detección USB actualizada; el puerto ADB está libre."
                    })
            }
        } catch (_: Exception) {
            update { it.copy(adbRunning = running, adbOwner = owner, busy = false, notice = "No se pudo actualizar la lista USB. Vuelve a intentarlo.") }
        }
    }

    override fun resolve(): TargetResolution {
        val devices = scanner.scan()
        val selected = current.selected
        if (selected != null && devices.count { it.id == selected } > 1)
            return TargetResolution.Missing("Hay varios dispositivos con el mismo identificador USB. Desconecta los demás y vuelve a intentarlo.")
        if (selected != null && devices.any { it.id == selected }) return TargetResolution.Found(selected)
        val phones = devices.filter { CompatibilityProfiles.isPhoneCandidate(it) && !CompatibilityProfiles.isAccessory(it.id) }
        return when (phones.size) {
            0 -> TargetResolution.Missing("Conecta el teléfono por USB con un cable de datos y acepta el permiso en Android.")
            1 -> TargetResolution.Found(phones.single().id)
            else -> TargetResolution.Missing("Hay varios teléfonos conectados. Elige uno en el asistente de conexión.")
        }
    }

    /** Plain-text summary to share when a device does not work. It contains no serial numbers. */
    fun report(version: String): String {
        val s = current
        return buildString {
            appendLine("FaroLink $version · ${System.getProperty("os.name")}")
            appendLine("Puerto local 5037 ocupado: ${if (s.adbRunning) "sí" else "no"}")
            appendLine("Resultado AOA: ${when (val r = s.aoa) { AoaResult.NotChecked -> "sin comprobar"; AoaResult.Checking -> "comprobando"; is AoaResult.Supported -> "versión ${r.version}"; is AoaResult.Failed -> "falló: ${r.message}" }}")
            s.devices.filter(CompatibilityProfiles::isPhoneCandidate).forEach {
                appendLine("${if (it.id == s.selected) "*" else "-"} ${CompatibilityProfiles.label(it)} ${it.id} controlador=${it.driver.ifBlank { "?" }}")
            }
            s.checks.forEach { appendLine("[${it.status}] ${it.title}: ${it.advice}") }
        }
    }
}
