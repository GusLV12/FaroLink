package com.farolink.desktop.usb

/** Retry the normal-to-accessory transition if a phone disconnects during enumeration. */
internal class UsbSwitchRetry(private val intervalNanos: Long = 3_000_000_000L) {
    private var lastAttempt: Long? = null
    fun ready(now: Long): Boolean {
        val last = lastAttempt
        if (last != null && now - last < intervalNanos) return false
        lastAttempt = now
        return true
    }
}
