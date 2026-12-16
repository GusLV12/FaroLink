package com.farolink.desktop.usb

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantDeviceGroupsTest {
    private val phone = UsbDevice(UsbId(0x22b8, 0x2e81), "Teléfono", "Motorola", "WINUSB")
    private val mouse = UsbDevice(UsbId(0x046d, 0xc077), "Ratón", "Logitech", "HID")
    private val hub = UsbDevice(UsbId(0x1a86, 0x809d), "Hub", "", "USB")

    @Test fun `phone remains visible and other devices are available when expanded`() {
        val devices = listOf(mouse, phone, hub)
        assertEquals(AssistantDeviceGroups(listOf(phone), 2), assistantDeviceGroups(devices, phone.id, false))
        assertEquals(AssistantDeviceGroups(listOf(phone, mouse, hub), 2), assistantDeviceGroups(devices, phone.id, true))
    }

    @Test fun `manually selected non phone remains visible when list collapses`() {
        val devices = listOf(mouse, phone, hub)
        assertEquals(AssistantDeviceGroups(listOf(phone, mouse), 1), assistantDeviceGroups(devices, mouse.id, false))
        assertEquals(AssistantDeviceGroups(listOf(phone, mouse, hub), 1), assistantDeviceGroups(devices, mouse.id, true))
    }
}
