package com.farolink.desktop.usb

import org.junit.Assert.*
import org.junit.Test

class UsbAccessRetryTest {
    @Test fun retriesTemporaryAccessAndBusyOnlyWithinDeadline() {
        val retry = UsbAccessRetry(100)
        assertTrue(retry.shouldRetry("Acceso USB: LIBUSB_ERROR_ACCESS", 10))
        assertTrue(retry.shouldRetry("LIBUSB_ERROR_BUSY", 109))
        assertFalse(retry.shouldRetry("LIBUSB_ERROR_BUSY", 110))
        assertFalse(retry.shouldRetry("LIBUSB_ERROR_NO_DEVICE", 20))
    }

    @Test fun rejectsReversedClock() {
        val retry = UsbAccessRetry(100)
        assertTrue(retry.shouldRetry("LIBUSB_ERROR_BUSY", 50))
        assertFalse(retry.shouldRetry("LIBUSB_ERROR_BUSY", 49))
    }

    @Test fun recognizesOnlyWinUsbAccessAndSharingFailures() {
        val retry = UsbAccessRetry()
        assertTrue(retry.isRetryable("No se pudo abrir WinUSB AOA: error 32"))
        assertTrue(retry.isRetryable("No se pudo iniciar WinUSB AOA: error 5"))
        assertFalse(retry.isRetryable("No se pudo abrir WinUSB AOA: error 50"))
        assertFalse(retry.isRetryable("No se pudo consultar los endpoints AOA"))
    }
}
