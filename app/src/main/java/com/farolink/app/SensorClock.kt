package com.farolink.app

/**
 * Places camera sensor timestamps, which may use another clock, on the [System.nanoTime] scale. The first result can
 * arrive later than the rest, which would date the following frames in the future; the anchor then moves back.
 */
internal class SensorClock {
    private var sensorAnchor = 0L
    private var clockAnchor = 0L
    private var anchored = false

    fun reset() { anchored = false }

    /** Null for a timestamp older than the first one or more than a day away. */
    fun toNanoTime(sensor: Long, now: Long): Long? {
        if (!anchored) { sensorAnchor = sensor; clockAnchor = now; anchored = true }
        val offset = sensor - sensorAnchor
        if (offset !in 0 until 86_400_000_000_000L) return null
        if (clockAnchor + offset > now) clockAnchor = now - offset
        return clockAnchor + offset
    }
}
