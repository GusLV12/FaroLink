package com.farolink.app.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.farolink.app.CameraFacing
import com.farolink.app.RecordingPhase

/** Turning the screen rebuilds the activity. The 60 fps route saves its own encoder's output, so that would end the file. */
internal fun turningWouldEndRecording(phase: RecordingPhase, facing: CameraFacing, fps: Int): Boolean =
    phase != RecordingPhase.IDLE && facing == CameraFacing.BACK && fps == 60

/** Keeps the screen as it is while [held], and gives it back afterwards. */
@Composable
internal fun HoldOrientation(held: Boolean) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity, held) {
        if (held) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose { if (held) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}
