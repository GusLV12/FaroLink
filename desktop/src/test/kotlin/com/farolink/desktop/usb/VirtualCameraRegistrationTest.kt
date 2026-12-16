package com.farolink.desktop.usb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class VirtualCameraRegistrationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `accepts installed server only when the binary matches`() {
        val local = temp.newFile("development.dll").toPath()
        val installed = temp.newFile("installed.dll").toPath()
        Files.write(local, byteArrayOf(1, 2, 3))
        Files.write(installed, byteArrayOf(1, 2, 3))
        assertTrue(compatibleCameraServer(local, local.toString()))
        assertTrue(compatibleCameraServer(local, installed.toString()))
        Files.write(installed, byteArrayOf(1, 2, 4))
        assertFalse(compatibleCameraServer(local, installed.toString()))
    }

    @Test fun `missing or invalid registrations are rejected`() {
        val local = temp.newFile("development.dll").toPath()
        assertFalse(compatibleCameraServer(local, temp.root.resolve("missing.dll").path))
        assertFalse(compatibleCameraServer(local, "\u0000"))
        assertFalse(compatibleCameraServer(temp.root.toPath().resolve("missing.dll"), local.toString()))
    }
}
