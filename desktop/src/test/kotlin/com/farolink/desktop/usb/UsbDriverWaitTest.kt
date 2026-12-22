package com.farolink.desktop.usb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

class UsbDriverWaitTest {
    private val pending = "Accesorio AOA detectado, pero falta WinUSB o su identificador de interfaz en Windows"

    @Test fun `waits only until the limit while the interface is missing`() {
        val wait = UsbDriverWait(limitNanos = 100)
        assertTrue(wait.shouldWait(pending, 1_000))
        assertTrue(wait.shouldWait(pending, 1_099))
        assertFalse(wait.shouldWait(pending, 1_100))
    }

    @Test fun `other errors do not wait and restart the period`() {
        val wait = UsbDriverWait(limitNanos = 100)
        assertTrue(wait.shouldWait(pending, 0))
        assertFalse(wait.shouldWait("Esperando accesorio AOA", 90))
        assertFalse(wait.shouldWait(null, 91))
        assertTrue(wait.shouldWait(pending, 150))
    }

    @Test fun `native code still reports the expected message`() {
        val source = listOf(Path.of("native/usb-host/src/aoa.cpp"), Path.of("../native/usb-host/src/aoa.cpp")).first(Files::exists)
        assertTrue(Files.readString(source).contains(pending))
    }
}
