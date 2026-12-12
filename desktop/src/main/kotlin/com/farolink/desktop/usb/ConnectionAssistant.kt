package com.farolink.desktop.usb

import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Path
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
    /** Asks the user's own adb to stop its server. Returns false if adb cannot be found. */
    fun closeServer(): Boolean
}

class LocalAdbMonitor : AdbMonitor {
    override fun serverRunning() = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5037), 200); true } }.getOrDefault(false)
    override fun closeServer(): Boolean {
        val executable = ProcessHandle.allProcesses()
            .map { it.info().command().orElse("") }
            .filter { it.isNotEmpty() && Path.of(it).fileName.toString().equals("adb.exe", ignoreCase = true) }
            .findFirst().orElse(null) ?: return false
        val process = ProcessBuilder(executable, "kill-server").redirectErrorStream(true).start()
        if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroy(); return false }
        return process.exitValue() == 0
    }
}

object ConnectionDiagnosis {
    fun evaluate(devices: List<UsbDevice>, selected: UsbId?, adbRunning: Boolean, aoa: AoaResult): List<ConnectionCheck> {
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
            checks += ConnectionCheck("Controlador de Windows", CheckStatus.INFO,
                if (device.driver.isBlank()) "Windows no informa el controlador de este dispositivo." else "Windows lo gestiona con ${device.driver}.")
            checks += when {
                CompatibilityProfiles.isAccessory(device.id) -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.OK, "El teléfono ya está en modo accesorio.")
                aoa is AoaResult.NotChecked -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.INFO, "Pulsa Comprobar teléfono para consultar si admite AOA.")
                aoa is AoaResult.Checking -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.INFO, "Comprobando…")
                aoa is AoaResult.Supported -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.OK, "El teléfono admite AOA versión ${aoa.version}.")
                aoa is AoaResult.Failed -> ConnectionCheck("Modo accesorio (AOA)", CheckStatus.PROBLEM, adviceFor(aoa.message, adbRunning))
                else -> error("unreachable")
            }
        }
        checks += if (adbRunning) ConnectionCheck("Servidor ADB", CheckStatus.WARNING,
            "ADB está abierto y puede bloquear el USB (error de acceso). Ciérralo antes de conectar; cerrarlo también detiene la depuración en Android Studio.")
        else ConnectionCheck("Servidor ADB", CheckStatus.OK, "No hay un servidor ADB abierto.")
        return checks
    }
    fun adviceFor(message: String, adbRunning: Boolean): String = when {
        message.contains("LIBUSB_ERROR_ACCESS") || message.contains("Acceso USB") ->
            if (adbRunning) "Windows no deja abrir el teléfono porque ADB lo está usando. Cierra ADB y vuelve a comprobar."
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
) : UsbTargetResolver {
    @Volatile private var current = AssistantState()
    fun state() = current

    @Synchronized private fun update(change: (AssistantState) -> AssistantState) {
        val next = change(current)
        current = next.copy(checks = ConnectionDiagnosis.evaluate(next.devices, next.selected, next.adbRunning, next.aoa))
    }

    fun refresh() = executor.execute {
        update { it.copy(busy = true) }
        try {
            val devices = scanner.scan()
            val running = adb.serverRunning()
            update { old ->
                val candidates = devices.filter(CompatibilityProfiles::isPhoneCandidate)
                val keep = old.selected?.takeIf { id -> devices.any { it.id == id } }
                val selected = keep ?: candidates.singleOrNull()?.id
                old.copy(devices = devices, adbRunning = running, selected = selected, busy = false, notice = "",
                    aoa = if (selected == old.selected) old.aoa else AoaResult.NotChecked)
            }
        } catch (e: Exception) {
            update { it.copy(busy = false, notice = "No se pudo leer la lista USB: ${e.message}") }
        }
    }

    fun select(id: UsbId?) = update { it.copy(selected = id, aoa = AoaResult.NotChecked) }

    fun probeSelected() = executor.execute {
        val id = current.selected ?: return@execute
        update { it.copy(aoa = AoaResult.Checking, busy = true) }
        val result = try { AoaResult.Supported(probe(id)) } catch (e: Exception) { AoaResult.Failed(e.message.orEmpty()) }
        val running = adb.serverRunning()
        update { it.copy(aoa = result, adbRunning = running, busy = false) }
    }

    fun closeAdb() = executor.execute {
        update { it.copy(busy = true) }
        val closed = adb.closeServer()
        val running = adb.serverRunning()
        update { it.copy(adbRunning = running, busy = false,
            notice = if (closed) "Servidor ADB cerrado." else if (running) "No se encontró adb.exe en ejecución; ciérralo desde su herramienta." else "") }
    }

    override fun resolve(): TargetResolution {
        val devices = scanner.scan()
        val selected = current.selected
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
            appendLine("Servidor ADB abierto: ${if (s.adbRunning) "sí" else "no"}")
            appendLine("Resultado AOA: ${when (val r = s.aoa) { AoaResult.NotChecked -> "sin comprobar"; AoaResult.Checking -> "comprobando"; is AoaResult.Supported -> "versión ${r.version}"; is AoaResult.Failed -> "falló: ${r.message}" }}")
            s.devices.filter(CompatibilityProfiles::isPhoneCandidate).forEach {
                appendLine("${if (it.id == s.selected) "*" else "-"} ${CompatibilityProfiles.label(it)} ${it.id} controlador=${it.driver.ifBlank { "?" }}")
            }
            s.checks.forEach { appendLine("[${it.status}] ${it.title}: ${it.advice}") }
        }
    }
}
