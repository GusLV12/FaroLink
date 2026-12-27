package com.farolink.app

import com.farolink.protocol.VideoProfile
import com.farolink.protocol.VideoSupport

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

/** The qualities of the camera that the PC can receive. A PC before 0.2.38 does not say it, and then all of them may work. */
internal fun sharedProfiles(camera: List<VideoProfile>, pc: VideoSupport?): List<VideoProfile> = if (pc == null) camera else camera.filter { pc.accepts(it) }

/** A quality that worked on the previous camera is no way back when this camera does not offer it. */
internal fun lastWorkingForCamera(lastWorking: VideoProfile, selected: VideoProfile, supported: List<VideoProfile>): VideoProfile =
    if (supported.isEmpty() || lastWorking in supported) lastWorking else selected

/** Leaving the 60 fps route disables recording until the next one is ready; its encoder no longer delivers frames. */
internal fun canRecordWhileChanging(supported: Boolean, encoderRoute: Boolean): Boolean = supported && !encoderRoute
