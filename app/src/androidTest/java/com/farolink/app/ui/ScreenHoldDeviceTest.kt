package com.farolink.app.ui

import android.app.UiAutomation
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

class ScreenHoldDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** Turning the phone during a 60 fps recording rebuilt the screen and ended the file. */
    @Test fun aHeldScreenDoesNotTurn() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        var held by mutableStateOf(true)
        compose.setContent { HoldOrientation(held) }
        compose.waitForIdle()
        val activity = compose.activity
        val before = rotation()
        try {
            automation.setRotation(if (before == Surface.ROTATION_0) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0)
            Thread.sleep(2_000)
            assertFalse("The screen was rebuilt", activity.isDestroyed)
            assertEquals(before, rotation())
            // The same turn goes ahead once released, so the check above cannot pass by accident.
            compose.runOnUiThread { held = false }
            compose.waitForIdle()
            val deadline = SystemClock.elapsedRealtime() + 5_000
            while (rotation() == before && SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
            assertNotEquals("The screen stayed locked", before, rotation())
        } finally {
            automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }

    private fun rotation() = InstrumentationRegistry.getInstrumentation().targetContext
        .getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation
}
