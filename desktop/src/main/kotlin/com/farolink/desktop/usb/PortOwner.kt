package com.farolink.desktop.usb

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.IPHlpAPI
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Kernel32Util
import com.sun.jna.platform.win32.Tlhelp32
import com.sun.jna.platform.win32.W32ServiceManager
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.Winsvc
import com.sun.jna.platform.win32.Wtsapi32
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary

enum class OwnerScope { THIS_SESSION, SERVICE, OTHER_SESSION, UNKNOWN }

/** The process listening on a port. [program] never holds a full path, which could reveal the Windows user name. */
data class PortOwner(val processName: String, val scope: OwnerScope, val program: String? = null) {
    val isAdb get() = processName.equals("adb.exe", ignoreCase = true)
}

internal data class ProcessEntry(val name: String, val parent: Int)

/** Looks up listeners with read-only queries that need no administrator rights and never open the port. */
internal object WindowsPortOwners {
    private const val AF_INET = 2
    private const val AF_INET6 = 23
    private const val TCP_TABLE_OWNER_PID_LISTENER = 3
    private const val MAX_ANCESTORS = 8
    private const val SYSTEM_PROCESS_ID_INFORMATION = 88

    fun find(port: Int): PortOwner? {
        if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) return null
        return runCatching {
            val pid = listenerPid(port, AF_INET) ?: listenerPid(port, AF_INET6) ?: return null
            val sessions = runCatching { sessions() }.getOrDefault(emptyMap())
            describe(pid, processes(), runCatching { services() }.getOrDefault(emptyMap()), sessions[pid],
                sessions[ProcessHandle.current().pid().toInt()], imagePath(pid))
        }.getOrNull()
    }

    fun describe(pid: Int, processes: Map<Int, ProcessEntry>, services: Map<Int, String>, session: Int?, ownSession: Int?, path: String?): PortOwner? {
        val entry = processes[pid] ?: return null
        // Outside session 0 a parent identifier may have been reused by an unrelated service.
        val service = if (session == null || session == 0) ancestors(pid, processes).firstNotNullOfOrNull { services[it] } else null
        val scope = when {
            session == 0 || service != null -> OwnerScope.SERVICE
            session == null -> OwnerScope.UNKNOWN
            session == ownSession -> OwnerScope.THIS_SESSION
            else -> OwnerScope.OTHER_SESSION
        }
        return PortOwner(entry.name, scope, service ?: path?.let(::programFromPath))
    }

    private fun ancestors(pid: Int, processes: Map<Int, ProcessEntry>): List<Int> {
        val chain = LinkedHashSet<Int>()
        var next = pid
        while (chain.size < MAX_ANCESTORS && next != 0 && chain.add(next)) next = processes[next]?.parent ?: break
        return chain.toList()
    }

    /** Only recognizes locations whose folder names the product; other paths are not shown. */
    fun programFromPath(path: String): String? {
        val parts = path.split('\\')
        val installed = parts.indexOfFirst { it.equals("Program Files", true) || it.equals("Program Files (x86)", true) }
        return when {
            parts.any { it.equals("platform-tools", true) } -> "Android SDK"
            // Some makers group their programs in a folder: "ASUS GlideX" says more than "ASUS".
            installed >= 0 && installed + 3 < parts.size && !parts[installed + 2].equals("adb", true) && !parts[installed + 2].equals("bin", true) -> "${parts[installed + 1]} ${parts[installed + 2]}"
            installed >= 0 && installed + 2 < parts.size -> parts[installed + 1]
            else -> null
        }
    }

    private fun listenerPid(port: Int, family: Int): Int? {
        val size = IntByReference(0)
        IPHlpAPI.INSTANCE.GetExtendedTcpTable(null, size, false, family, TCP_TABLE_OWNER_PID_LISTENER, 0)
        // The table can grow between the size query and the read.
        repeat(3) {
            if (size.value < 4) return null
            val table = Memory(size.value.toLong())
            when (IPHlpAPI.INSTANCE.GetExtendedTcpTable(table, size, false, family, TCP_TABLE_OWNER_PID_LISTENER, 0)) {
                WinError.NO_ERROR -> {
                    // MIB_TCPROW_OWNER_PID and MIB_TCP6ROW_OWNER_PID: row size, local port and owner offsets.
                    val (row, portOffset, pidOffset) = if (family == AF_INET) Triple(24L, 8L, 20L) else Triple(56L, 20L, 52L)
                    for (index in 0 until table.getInt(0)) {
                        val base = 4 + index * row
                        val high = table.getByte(base + portOffset).toInt() and 0xff
                        val low = table.getByte(base + portOffset + 1).toInt() and 0xff
                        if (high * 256 + low == port) return table.getInt(base + pidOffset)
                    }
                    return null
                }
                WinError.ERROR_INSUFFICIENT_BUFFER -> Unit
                else -> return null
            }
        }
        return null
    }

    private fun processes(): Map<Int, ProcessEntry> {
        val snapshot = Kernel32.INSTANCE.CreateToolhelp32Snapshot(Tlhelp32.TH32CS_SNAPPROCESS, WinDef.DWORD(0))
        check(snapshot != WinBase.INVALID_HANDLE_VALUE) { "No se pudo leer la lista de procesos" }
        try {
            val entry = Tlhelp32.PROCESSENTRY32.ByReference()
            return buildMap {
                var more = Kernel32.INSTANCE.Process32First(snapshot, entry)
                while (more) {
                    put(entry.th32ProcessID.toInt(), ProcessEntry(Native.toString(entry.szExeFile), entry.th32ParentProcessID.toInt()))
                    more = Kernel32.INSTANCE.Process32Next(snapshot, entry)
                }
            }
        } finally { Kernel32Util.closeHandle(snapshot) }
    }

    /** A process that hosts several services is left out: the one that owns the port cannot be told apart. */
    private fun services(): Map<Int, String> {
        val manager = W32ServiceManager()
        manager.open(Winsvc.SC_MANAGER_CONNECT or Winsvc.SC_MANAGER_ENUMERATE_SERVICE)
        try {
            return manager.enumServicesStatusExProcess(WinNT.SERVICE_WIN32, Winsvc.SERVICE_ACTIVE, null)
                .groupBy({ it.ServiceStatusProcess.dwProcessId }, { it.lpDisplayName })
                .filter { (pid, names) -> pid != 0 && names.size == 1 }.mapValues { it.value.single() }
        } finally { manager.close() }
    }

    /** ProcessIdToSessionId is denied for service processes, so the session comes from the terminal services list. */
    private fun sessions(): Map<Int, Int> {
        val data = PointerByReference()
        val count = IntByReference()
        check(Wtsapi32.INSTANCE.WTSEnumerateProcessesEx(Wtsapi32.WTS_CURRENT_SERVER_HANDLE, IntByReference(Wtsapi32.WTS_PROCESS_INFO_LEVEL_1),
            Wtsapi32.WTS_ANY_SESSION, data, count)) { "No se pudieron leer las sesiones" }
        try {
            if (count.value == 0) return emptyMap()
            return Wtsapi32.WTS_PROCESS_INFO_EX(data.value).toArray(count.value).associate { (it as Wtsapi32.WTS_PROCESS_INFO_EX).let { row -> row.ProcessId to row.SessionId } }
        } finally { Wtsapi32.INSTANCE.WTSFreeMemoryEx(Wtsapi32.WTS_PROCESS_INFO_LEVEL_1, data.value, count.value) }
    }

    private fun imagePath(pid: Int): String? {
        val handle = Kernel32.INSTANCE.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, pid)
            ?: return runCatching { restrictedImagePath(pid) }.getOrNull()
        return try { Kernel32Util.QueryFullProcessImageName(handle, 0) } catch (_: Exception) { null } finally { Kernel32Util.closeHandle(handle) }
    }

    private interface SystemInformation : StdCallLibrary {
        fun NtQuerySystemInformation(type: Int, data: Pointer, size: Int, returned: Pointer?): Int
    }

    /**
     * Windows does not let a normal user open service processes, but still reports their image by identifier.
     * SYSTEM_PROCESS_ID_INFORMATION holds the identifier followed by a UNICODE_STRING; the layout is for 64-bit Windows.
     */
    private fun restrictedImagePath(pid: Int): String? {
        if (Native.POINTER_SIZE != 8) return null
        val text = Memory(2_048)
        val request = Memory(24).apply { clear(); setLong(0, pid.toLong()); setShort(10, text.size().toShort()); setPointer(16, text) }
        val status = Native.load("ntdll", SystemInformation::class.java).NtQuerySystemInformation(SYSTEM_PROCESS_ID_INFORMATION, request, request.size().toInt(), null)
        val length = request.getShort(8).toInt() and 0xffff
        return if (status == 0 && length in 2..text.size().toInt()) String(text.getCharArray(0, length / 2)) else null
    }
}
