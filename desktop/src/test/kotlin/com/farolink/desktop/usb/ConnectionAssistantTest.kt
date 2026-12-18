package com.farolink.desktop.usb

import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.Executor
import kotlin.concurrent.thread

class ConnectionAssistantTest {
    private val phone = UsbDevice(UsbId(0x22b8, 0x2e81), "Motorola", "Motorola", "WinUSB")
    private val direct = Executor { it.run() }

    @Test fun `two identical phones are never resolved as one`() {
        val assistant = ConnectionAssistant(UsbScanner { listOf(phone, phone) }, FakeAdb(), executor = direct)
        assistant.refresh()
        assertNull(assistant.state().selected)
        assistant.select(phone.id)
        assertTrue(assistant.resolve() is TargetResolution.Missing)
    }

    @Test fun `closing server reports failure if port remains occupied`() {
        val assistant = ConnectionAssistant(UsbScanner { listOf(phone) }, FakeAdb(running = true, closeResult = true), executor = direct)
        assistant.refresh()
        assistant.closeAdb()
        assertTrue(assistant.state().adbRunning)
        assertFalse(assistant.state().busy)
        assertTrue(assistant.state().notice.contains("sigue ocupado"))
    }

    @Test fun `monitor failure does not leave assistant busy`() {
        val adb = object : AdbMonitor {
            override fun serverRunning() = true
            override fun closeServer(): Boolean = throw IllegalStateException("denied")
        }
        val assistant = ConnectionAssistant(UsbScanner { listOf(phone) }, adb, executor = direct)
        assistant.closeAdb()
        assertFalse(assistant.state().busy)
        assertTrue(assistant.state().notice.contains("No se pudo"))
    }

    @Test fun `recovery closes only when adb is running and refreshes devices`() {
        val adb = object : AdbMonitor {
            var running = true
            var closes = 0
            override fun serverRunning() = running
            override fun closeServer(): Boolean { closes++; running = false; return true }
        }
        val assistant = ConnectionAssistant(UsbScanner { listOf(phone) }, adb, executor = direct)
        assistant.recover()
        assertEquals(1, adb.closes)
        assertFalse(assistant.state().adbRunning)
        assertEquals(phone.id, assistant.state().selected)
        assertTrue(assistant.state().notice.contains("ADB cerrado"))
        assistant.recover()
        assertEquals(1, adb.closes)
    }

    @Test fun `recovery reports an occupied port instead of claiming success`() {
        val assistant = ConnectionAssistant(UsbScanner { listOf(phone) }, FakeAdb(running = true, closeResult = false), executor = direct)
        assistant.recover()
        assertFalse(assistant.state().busy)
        assertTrue(assistant.state().adbRunning)
        assertTrue(assistant.state().notice.contains("No se pudo liberar"))
    }

    @Test fun `access failure with adb is presented as a possibility`() {
        assertTrue(ConnectionDiagnosis.adviceFor("LIBUSB_ERROR_ACCESS", true).contains("podría"))
    }

    @Test fun `probe result is discarded when selection changes during probe`() {
        val other = UsbDevice(UsbId(0x04e8, 0x1234), "Samsung", "Samsung", "WinUSB")
        lateinit var assistant: ConnectionAssistant
        assistant = ConnectionAssistant(UsbScanner { listOf(phone, other) }, FakeAdb(), probe = {
            assistant.select(other.id)
            2
        }, executor = direct)
        assistant.refresh()
        assistant.select(phone.id)
        assistant.probeSelected()
        assertEquals(other.id, assistant.state().selected)
        assertEquals(AoaResult.NotChecked, assistant.state().aoa)
        assertFalse(assistant.state().busy)
    }

    @Test fun `returning to original selection does not restore stale probe`() {
        val other = UsbDevice(UsbId(0x04e8, 0x1234), "Samsung", "Samsung", "WinUSB")
        lateinit var assistant: ConnectionAssistant
        assistant = ConnectionAssistant(UsbScanner { listOf(phone, other) }, FakeAdb(), probe = {
            assistant.select(other.id)
            assistant.select(phone.id)
            2
        }, executor = direct)
        assistant.select(phone.id)
        assistant.probeSelected()
        assertEquals(AoaResult.NotChecked, assistant.state().aoa)
    }

    @Test fun `adb protocol closes verified listener`() {
        val server = ServerSocket(0)
        val requests = mutableListOf<String>()
        val worker = thread {
            repeat(2) { i ->
                server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val size = input.readNBytes(4).toString(Charsets.US_ASCII).toInt(16)
                    requests += input.readNBytes(size).toString(Charsets.US_ASCII)
                    if (i == 0) socket.getOutputStream().write("OKAY00040029".toByteArray())
                }
            }
            server.close()
        }
        assertTrue(LocalAdbMonitor(server.localPort).closeServer())
        worker.join(2000)
        assertEquals(listOf("host:version", "host:kill"), requests)
    }

    @Test fun `non adb listener never receives a kill request`() {
        val server = ServerSocket(0)
        val worker = thread {
            server.accept().use { socket ->
                val input = socket.getInputStream()
                val size = input.readNBytes(4).toString(Charsets.US_ASCII).toInt(16)
                input.readNBytes(size)
                socket.getOutputStream().write("NOPE00040000".toByteArray())
            }
        }
        assertFalse(LocalAdbMonitor(server.localPort).closeServer())
        worker.join(2000)
        server.soTimeout = 200
        assertThrows(java.net.SocketTimeoutException::class.java) { server.accept() }
        server.close()
    }

    private class FakeAdb(var running: Boolean = false, val closeResult: Boolean = false) : AdbMonitor {
        override fun serverRunning() = running
        override fun closeServer() = closeResult
    }
}
