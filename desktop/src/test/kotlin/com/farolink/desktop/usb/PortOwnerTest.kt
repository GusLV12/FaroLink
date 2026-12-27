package com.farolink.desktop.usb

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executor

class PortOwnerTest {
    private val processes = mapOf(10 to ProcessEntry("adb.exe", 9), 9 to ProcessEntry("MirrorService.exe", 4), 4 to ProcessEntry("services.exe", 0))

    @Test fun `service that started adb is named`() {
        assertEquals(PortOwner("adb.exe", OwnerScope.SERVICE, "SuperDisplay"),
            WindowsPortOwners.describe(10, processes, mapOf(9 to "SuperDisplay"), 0, 1, null))
    }

    @Test fun `service scope is kept when its parent already ended`() {
        val owner = WindowsPortOwners.describe(10, mapOf(10 to ProcessEntry("adb.exe", 9)), emptyMap(), 0, 1, null)
        assertEquals(PortOwner("adb.exe", OwnerScope.SERVICE), owner)
    }

    @Test fun `service is recognized when windows hides its session`() {
        assertEquals(PortOwner("adb.exe", OwnerScope.SERVICE, "SuperDisplay"),
            WindowsPortOwners.describe(10, processes, mapOf(9 to "SuperDisplay"), null, 1, null))
    }

    @Test fun `sessions are distinguished and never credited to a service`() {
        val services = mapOf(9 to "SuperDisplay")
        assertEquals(PortOwner("adb.exe", OwnerScope.THIS_SESSION), WindowsPortOwners.describe(10, processes, services, 1, 1, null))
        assertEquals(PortOwner("adb.exe", OwnerScope.OTHER_SESSION), WindowsPortOwners.describe(10, processes, services, 2, 1, null))
        assertEquals(PortOwner("adb.exe", OwnerScope.UNKNOWN), WindowsPortOwners.describe(10, processes, emptyMap(), null, 1, null))
        assertNull(WindowsPortOwners.describe(99, processes, services, 1, 1, null))
    }

    @Test fun `parent cycle ends`() {
        val cycle = mapOf(1 to ProcessEntry("adb.exe", 2), 2 to ProcessEntry("other.exe", 1))
        assertEquals(PortOwner("adb.exe", OwnerScope.SERVICE), WindowsPortOwners.describe(1, cycle, emptyMap(), 0, 1, null))
    }

    @Test fun `program comes from known folders without exposing the user`() {
        assertEquals("Android SDK", WindowsPortOwners.programFromPath("C:\\Users\\someone\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe"))
        assertEquals("SuperDisplay", WindowsPortOwners.programFromPath("C:\\Program Files\\SuperDisplay\\adb.exe"))
        assertEquals("SuperDisplay", WindowsPortOwners.programFromPath("\\Device\\HarddiskVolume3\\Program Files\\SuperDisplay\\adb\\adb.exe"))
        assertEquals("ASUS GlideX", WindowsPortOwners.programFromPath("C:\\Program Files\\ASUS\\GlideX\\adb.exe"))
        assertTrue(busyPhone(PortOwner("adb.exe", OwnerScope.SERVICE, "ASUS GlideX")).startsWith("ASUS GlideX abrió ADB"))
        assertTrue(busyPhone(PortOwner("adb.exe", OwnerScope.UNKNOWN)).startsWith("Otro programa"))
        assertTrue(busyPhone(null).contains("WinUSB")); assertTrue(busyPhone(PortOwner("other.exe", OwnerScope.SERVICE, "Other")).contains("WinUSB"))
        assertNull(WindowsPortOwners.programFromPath("C:\\Program Files\\adb.exe"))
        assertNull(WindowsPortOwners.programFromPath("C:\\Users\\someone\\adb.exe"))
    }

    @Test fun `advice explains each origin`() {
        fun advice(scope: OwnerScope, program: String? = null) = ConnectionDiagnosis.ownerAdvice(PortOwner("adb.exe", scope, program))
        assertTrue(advice(OwnerScope.SERVICE, "SuperDisplay").contains("servicio de Windows (SuperDisplay)"))
        assertTrue(advice(OwnerScope.OTHER_SESSION).contains("otro usuario"))
        assertTrue(advice(OwnerScope.THIS_SESSION, "Android SDK").contains("tu sesión (Android SDK)"))
        assertTrue(ConnectionDiagnosis.ownerAdvice(PortOwner("node.exe", OwnerScope.THIS_SESSION)).contains("no parece ser ADB"))
        assertTrue(ConnectionDiagnosis.ownerAdvice(null).contains("podría ser ADB"))
    }

    @Test fun `assistant shows the owner only while the port is busy`() {
        val adb = object : AdbMonitor {
            var running = true
            override fun serverRunning() = running
            override fun closeServer(): Boolean { running = false; return true }
            override fun owner() = PortOwner("adb.exe", OwnerScope.SERVICE, "SuperDisplay")
        }
        val assistant = ConnectionAssistant(UsbScanner { emptyList() }, adb, executor = Executor { it.run() })
        assistant.refresh()
        assertTrue(assistant.report("test").contains("SuperDisplay"))
        assistant.closeAdb()
        assertNull(assistant.state().adbOwner)
        assertFalse(assistant.report("test").contains("SuperDisplay"))
    }

    @Test fun `failed identification keeps the generic warning`() {
        val adb = object : AdbMonitor {
            override fun serverRunning() = true
            override fun closeServer() = false
            override fun owner(): PortOwner? = throw IllegalStateException("denied")
        }
        val assistant = ConnectionAssistant(UsbScanner { emptyList() }, adb, executor = Executor { it.run() })
        assistant.refresh()
        assertFalse(assistant.state().busy)
        assertTrue(assistant.state().checks.any { it.advice.contains("podría ser ADB") })
    }

    @Test fun `windows reports this process as the listener`() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val owner = WindowsPortOwners.find(server.localPort)
            assertEquals("java.exe", owner?.processName)
            assertEquals(OwnerScope.THIS_SESSION, owner?.scope)
            server.localPort
        }
        assertNull(WindowsPortOwners.find(port))
    }
}
