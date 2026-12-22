package com.farolink.desktop.usb

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executor

class AccessoryDriverTest {
    private val ready = AccessoryFunction("WinUsb", 0, false, "winusb.inf", "Microsoft", 1)
    private val accessory = UsbDevice(UsbId(0x18d1, 0x2d00), "Accessory", "Google", "WinUSB")

    @Test fun `each driver state is told apart`() {
        fun expect(state: AccessoryDriverState, vararg functions: AccessoryFunction) = assertEquals(state, AccessoryDriver.classify(functions.toList()))
        expect(AccessoryDriverState.READY, ready)
        expect(AccessoryDriverState.SHARED, ready.copy(inf = "oem68.inf", provider = "Otro programa"))
        expect(AccessoryDriverState.NO_IDENTIFIER, ready.copy(identifiers = 0))
        expect(AccessoryDriverState.NO_DRIVER, ready.copy(service = "", problem = 28, inf = "", provider = "", identifiers = 0))
        expect(AccessoryDriverState.OTHER_DRIVER, ready.copy(service = "vendor"))
        expect(AccessoryDriverState.DEVICE_ERROR, ready.copy(problem = 10))
        expect(AccessoryDriverState.RESTART_PENDING, ready.copy(restartPending = true, problem = 14))
        expect(AccessoryDriverState.AMBIGUOUS, ready, ready)
        expect(AccessoryDriverState.NOT_FOUND)
        assertEquals(AccessoryDriverState.UNREADABLE, AccessoryDriver.classify(null))
    }

    @Test fun `native text is parsed and malformed text is rejected`() {
        assertEquals(listOf(AccessoryFunction("WinUsb", 0, false, "oem68.inf", "Otro programa", 2)), AccessoryDriver.parse("WinUsb\t0\t0\toem68.inf\tOtro programa\t2\n"))
        assertEquals(listOf(AccessoryFunction("", 28, true, "", "", 0)), AccessoryDriver.parse("\t28\t1\t\t\t0\n"))
        assertTrue(AccessoryDriver.parse("").isEmpty())
        assertThrows(IllegalArgumentException::class.java) { AccessoryDriver.parse("WinUsb\t0") }
    }

    @Test fun `a driver from another program is named`() {
        val check = AccessoryDriver.check(listOf(ready.copy(inf = "oem68.inf", provider = "Otro programa")))
        assertEquals(CheckStatus.OK, check.status)
        assertTrue(check.advice.contains("Otro programa, oem68.inf"))
    }

    @Test fun `assistant shows the state of a connected accessory and reports a failed read`() {
        var fail = false
        val assistant = assistant(accessory) { if (fail) throw java.io.IOException("denied") else listOf(ready.copy(identifiers = 0)) }
        assistant.refresh()
        assertEquals(CheckStatus.PROBLEM, driverCheck(assistant).status)
        fail = true
        assistant.recover()
        assertEquals(CheckStatus.WARNING, driverCheck(assistant).status)
        assertFalse(assistant.state().busy)
    }

    @Test fun `a phone in file transfer mode is asked to enable debugging without reading the accessory`() {
        var reads = 0
        val assistant = assistant(UsbDevice(UsbId(0x22b8, 0x2e82), "Motorola", "Motorola", "WUDFWpdMtp")) { reads++; emptyList() }
        assistant.refresh()
        assertEquals(CheckStatus.WARNING, driverCheck(assistant).status)
        assertTrue(driverCheck(assistant).advice.contains("depuración USB"))
        assertEquals(0, reads)
    }

    private fun driverCheck(assistant: ConnectionAssistant) = assistant.state().checks.single { it.title == "Controlador de Windows" }
    private fun assistant(device: UsbDevice, inspector: AccessoryInspector) = ConnectionAssistant(UsbScanner { listOf(device) }, object : AdbMonitor {
        override fun serverRunning() = false
        override fun closeServer() = true
    }, executor = Executor { it.run() }, accessory = inspector)
}
