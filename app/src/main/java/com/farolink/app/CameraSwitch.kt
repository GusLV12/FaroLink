package com.farolink.app

import com.farolink.protocol.VideoProfile

/**
 * CameraX keeps writing the same file across camera changes up to 30 fps. The 60 fps route saves its encoder's
 * own output instead, so entering or leaving it cannot continue one file.
 */
internal fun recordingSurvivesChange(encoderRoute: Boolean, targetFps: Int): Boolean = !encoderRoute && targetFps <= 30

/** Keeps the selected quality when the other camera offers it; otherwise the closest one that is not higher. */
internal fun profileForCamera(selected: VideoProfile, supported: List<VideoProfile>): VideoProfile {
    if (supported.isEmpty() || selected in supported) return selected
    val area = { profile: VideoProfile -> profile.width * profile.height }
    return supported.filter { area(it) <= area(selected) && it.fps <= selected.fps }.maxWithOrNull(compareBy(area).thenBy { it.fps })
        ?: supported.minWith(compareBy(area).thenBy { it.fps })
}
