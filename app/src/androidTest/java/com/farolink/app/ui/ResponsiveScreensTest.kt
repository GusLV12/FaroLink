package com.farolink.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.farolink.app.CameraFacing
import com.farolink.protocol.SessionState
import com.farolink.protocol.UvcCompatibility
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ResponsiveScreensTest {
    @get:Rule val compose = createComposeRule()

    @Test fun connectionOptionsRemainReachableInShortViewport() {
        var selected = false
        compose.setContent {
            FaroLinkTheme {
                Box(Modifier.width(600.dp).height(250.dp)) {
                    ConnectionModeScreen(UvcCompatibility.UnsupportedAndroid(11), { selected = true }, {}, {})
                }
            }
        }
        compose.onNodeWithText("Usar modo seguro").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(selected) }
        compose.onNodeWithText("Cancelar").performScrollTo().assertIsDisplayed()
    }

    @Test fun streamingControlsKeepStopVisibleAndAllowCameraSwitch() {
        var switched = false
        var stopped = false
        compose.setContent {
            FaroLinkTheme {
                StreamingControls(SessionState.TRANSMITTING, "Transmitiendo", CameraFacing.BACK,
                    { switched = true }, { stopped = true }, Modifier.width(300.dp).height(240.dp))
            }
        }
        compose.onNodeWithText("Cambiar a cámara frontal").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(switched) }
        compose.onNodeWithText("Detener transmisión").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(stopped) }
    }
}
