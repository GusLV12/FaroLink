package com.farolink.desktop.usb

import com.farolink.desktop.UvcCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsUvcCamerasTest {
    @Test fun `cameras are parsed without duplicates or blank entries`() {
        assertEquals(listOf(UvcCamera("a", "Webcam HD"), UvcCamera("b", "Webcam HD"), UvcCamera("c", "Webcam sin nombre")),
            WindowsUvcCameras.parse("a\tWebcam HD\nb\tWebcam HD\na\tWebcam HD\nc\t\n\tSin enlace\n\n"))
        assertTrue(WindowsUvcCameras.parse("").isEmpty())
    }
}
