package com.farolink.desktop.usb

internal data class AssistantDeviceGroups(val visible: List<UsbDevice>, val otherCount: Int)

/** Keep phone candidates and the selected device visible even when other USB devices are collapsed. */
internal fun assistantDeviceGroups(devices: List<UsbDevice>, selected: UsbId?, showOthers: Boolean): AssistantDeviceGroups {
    val phones = devices.filter(CompatibilityProfiles::isPhoneCandidate)
    val others = devices.filterNot(CompatibilityProfiles::isPhoneCandidate)
    val selectedOther = others.filter { it.id == selected }
    val extraDevices = others.filterNot { it.id == selected }
    return AssistantDeviceGroups(phones + selectedOther + if (showOthers) extraDevices else emptyList(), extraDevices.size)
}
