package com.farolink.app.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import com.farolink.app.RecordingPhase

/**
 * Turning the screen rebuilds the activity and binds the camera again. At 60 fps that ends the file, and at 30 fps CameraX
 * may refuse the new binding and crash while the recording closes. The stream still follows the phone meanwhile.
 */
internal fun turningWouldEndRecording(phase: RecordingPhase): Boolean = phase != RecordingPhase.IDLE

/** Keeps the screen as it is while [held], and gives it back afterwards. */
@Composable
internal fun HoldOrientation(held: Boolean) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity, held) {
        if (held) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose { if (held) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}

/** The phone must not lock itself while its camera is in use: that would end the session. */
@Composable
internal fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** True when the recording really began or ended, not when it was only asked for. */
internal fun recordingTurned(before: RecordingPhase, after: RecordingPhase): Boolean =
    (before == RecordingPhase.RECORDING) != (after == RecordingPhase.RECORDING)

/** A short tap that follows the system setting for touch vibration and needs no permission. */
@Composable
internal fun RecordingTap(phase: RecordingPhase) {
    val view = LocalView.current
    var last by remember { mutableStateOf(phase) }
    LaunchedEffect(phase) {
        if (recordingTurned(last, phase)) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        last = phase
    }
}
